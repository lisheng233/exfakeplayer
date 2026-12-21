package com.lisheng.exfakeplayer.server.action;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.ShortTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundEditBookPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromEntityPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundRenameItemPacket;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.network.protocol.game.ServerboundSetBeaconPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 服务端动作集合：全部通过真实 Serverbound 数据包/服务端原版路径执行。
 */
public final class PlayerActions {

    @FunctionalInterface
    public interface Completion {
        void onComplete(ActionResult result);
    }

    public static final double REACH_BLOCK = 4.5D;
    public static final double REACH_ENTITY = 3.0D;

    private final FakePlayerController controller;
    private final GuiActions gui;
    private final VehicleActions vehicle;
    private final FixtureActions fixtures;
    private final Navigation navigation;
    private int sequenceCounter = 1;
    private boolean using;
    private BlockPos activeMinePos;
    private ActionScheduler.Task activeMineTask;
    @Nullable
    private Completion activeMineCallback;

    public PlayerActions(FakePlayerController controller) {
        this.controller = controller;
        this.gui = new GuiActions(controller, this);
        this.vehicle = new VehicleActions(controller);
        this.fixtures = new FixtureActions(controller, this);
        this.navigation = new Navigation(controller);
    }

    public GuiActions gui() {
        return gui;
    }

    public VehicleActions vehicle() {
        return vehicle;
    }

    public FixtureActions fixtures() {
        return fixtures;
    }

    public Navigation navigation() {
        return navigation;
    }

    /** 每 tick 在 keys.tickPre 之后驱动寻路导航（导航直接写 zza/jumping/yaw）。 */
    public void tickNavigation() {
        this.navigation.tick();
    }

    /**
     * lookat entity &lt;selector&gt; [eyes|feet|closest]：注视实体（Carpet PVP 的 look upon 语义）。
     * eyes = 实体眼睛位置；feet = 脚部位置；closest = 实体碰撞箱上离玩家眼睛最近的点。
     */
    public ActionResult lookAtEntity(String selectorText, String mode) {
        ServerPlayer player = player();
        Entity target;
        try {
            StringReader reader = new StringReader(selectorText);
            EntitySelector selector = new EntitySelectorParser(reader, true).parse();
            if (reader.canRead()) {
                return ActionResult.failed("trailing characters after selector: '" + reader.getRemaining() + "'");
            }
            // 假玩家默认权限等级 0，而 @e 选择器要求等级 2：临时提权后再解析
            CommandSourceStack source = player.createCommandSourceStack().withPermission(net.minecraft.server.permissions.LevelBasedPermissionSet.GAMEMASTER);
            List<Entity> found = new ArrayList<>(selector.findEntities(source));
            if (found.isEmpty()) {
                return ActionResult.failed("entity selector '" + selectorText + "' found no entity");
            }
            found.sort(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(player)));
            target = found.get(0);
        } catch (CommandSyntaxException e) {
            return ActionResult.failed("entity selector '" + selectorText + "' failed: " + e.getMessage());
        }
        String m = mode.toLowerCase(Locale.ROOT);
        Vec3 point;
        switch (m) {
            case "eyes", "eye" -> point = target.getEyePosition(1.0F);
            case "feet", "foot" -> point = target.position();
            case "closest", "center" -> {
                AABB box = target.getBoundingBox();
                Vec3 eye = player.getEyePosition(1.0F);
                point = new Vec3(Mth.clamp(eye.x, box.minX, box.maxX), Mth.clamp(eye.y, box.minY, box.maxY),
                        Mth.clamp(eye.z, box.minZ, box.maxZ));
            }
            default -> {
                return ActionResult.failed("lookat entity mode must be eyes|feet|closest, got: " + mode);
            }
        }
        ActionResult looked = this.lookAt(point);
        return ActionResult.success("look at " + target.getName().getString() + " (" + m + "): " + looked.message());
    }

    private ServerPlayer player() {
        return this.controller.player();
    }

    private int nextSequence() {
        return this.sequenceCounter++;
    }

    // ------------------------------------------------------------------
    // 视角 / 位置
    // ------------------------------------------------------------------

    public ActionResult look(float yaw, float pitch) {
        ServerPlayer player = player();
        float clampedPitch = Math.max(-90.0F, Math.min(90.0F, pitch));
        player.setYRot(yaw);
        player.setXRot(clampedPitch);
        player.setYHeadRot(yaw);
        player.setYBodyRot(yaw);
        player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Rot(yaw, clampedPitch, player.onGround(), player.horizontalCollision));
        this.controller.client().pump();
        return ActionResult.success(String.format("look yaw=%.1f pitch=%.1f", yaw, clampedPitch));
    }

    public ActionResult lookAt(Vec3 target) {
        ServerPlayer player = player();
        Vec3 eye = player.getEyePosition(1.0F);
        Vec3 delta = target.subtract(eye);
        double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        float yaw = (float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0F);
        float pitch = (float) (-Math.toDegrees(Math.atan2(delta.y, horizontal)));
        ActionResult result = this.look(yaw, pitch);
        return ActionResult.success(String.format("look at %.2f %.2f %.2f (yaw=%.1f pitch=%.1f)",
                target.x, target.y, target.z, yaw, Math.max(-90, Math.min(90, pitch))));
    }

    public ActionResult lookAt(BlockPos pos) {
        return this.lookAt(Vec3.atCenterOf(pos));
    }

    public ActionResult teleport(double x, double y, double z) {
        ServerPlayer player = player();
        player.connection.teleport(x, y, z, player.getYRot(), player.getXRot());
        this.controller.client().pump();
        player.level().getChunkSource().move(player);
        return ActionResult.success(String.format("teleported to %.2f %.2f %.2f", x, y, z));
    }

    // ------------------------------------------------------------------
    // 基础动作
    // ------------------------------------------------------------------

    public ActionResult swing() {
        ServerPlayer player = player();
        player.connection.handlePunch(ServerboundPunchPacket.INSTANCE);
        this.controller.client().pump();
        return ActionResult.success("swing arm");
    }

    public ActionResult selectSlot(int slot) {
        if (slot < 0 || slot > 8) {
            return ActionResult.failed("hotbar slot must be 0-8");
        }
        ServerPlayer player = player();
        player.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket(slot));
        this.controller.client().pump();
        return ActionResult.success("selected hotbar slot " + slot);
    }

    public ActionResult drop(boolean all) {
        return this.drop("mainhand", all);
    }

    /**
     * 丢弃物品：
     * <ul>
     *   <li>{@code mainhand}：当前选中快捷栏槽位，走真实 {@code ServerboundPlayerActionPacket}（Q / Ctrl+Q）；</li>
     *   <li>{@code offhand}：副手槽（背包下标 40）；</li>
     *   <li>{@code slot:N} / 数字 N（0-40）：指定背包下标（0-8 快捷栏、9-35 主背包、36-39 盔甲、40 副手）。</li>
     * </ul>
     * 非主手槽位直接修改背包并调用 {@code Player#drop}（仍会触发 Forge 的 PlayerDropItemEvent）。
     */
    public ActionResult drop(String target, boolean all) {
        ServerPlayer player = player();
        String normalized = target.toLowerCase(Locale.ROOT);
        if (normalized.equals("mainhand") || normalized.equals("hand") || normalized.equals("selected")) {
            ServerboundPlayerActionPacket.Action action = all
                    ? ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS
                    : ServerboundPlayerActionPacket.Action.DROP_ITEM;
            player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, BlockPos.ZERO, Direction.DOWN, this.nextSequence()));
            this.controller.client().pump();
            return ActionResult.success(all ? "dropped entire stack" : "dropped one item");
        }
        int invSlot;
        if (normalized.equals("offhand")) {
            invSlot = 40;
        } else {
            String number = normalized.startsWith("slot:") ? normalized.substring(5) : normalized;
            try {
                invSlot = Integer.parseInt(number);
            } catch (NumberFormatException e) {
                return ActionResult.failed("usage: drop [mainhand|offhand|slot:<0-40>|all]");
            }
        }
        if (invSlot < 0 || invSlot >= player.getInventory().getContainerSize()) {
            return ActionResult.failed("inventory slot must be 0-40 (0-8 hotbar, 9-35 main, 36-39 armor, 40 offhand)");
        }
        ItemStack stack = player.getInventory().getItem(invSlot);
        if (stack.isEmpty()) {
            return ActionResult.failed("inventory slot " + invSlot + " is empty");
        }
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        int count = all ? stack.getCount() : 1;
        ItemStack dropped;
        if (all) {
            dropped = stack.copy();
            player.getInventory().setItem(invSlot, ItemStack.EMPTY);
        } else {
            dropped = stack.split(1);
        }
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();
        // 26.3 的 Player 不再提供 drop(ItemStack, boolean)：直接生成带拾取延迟的掉落物并朝视线方向抛出
        net.minecraft.world.entity.item.ItemEntity dropEntity = new net.minecraft.world.entity.item.ItemEntity(
                player.level(), player.getX(), player.getEyeY() - 0.3D, player.getZ(), dropped.copy());
        dropEntity.setPickUpDelay(40);
        dropEntity.setThrower(player);
        float pitchRad = player.getXRot() * ((float) Math.PI / 180.0F);
        float yawRad = player.getYRot() * ((float) Math.PI / 180.0F);
        double speed = 0.3D;
        dropEntity.setDeltaMovement(
                -Math.sin(yawRad) * Math.cos(pitchRad) * speed,
                -Math.sin(pitchRad) * speed + 0.1D,
                Math.cos(yawRad) * Math.cos(pitchRad) * speed);
        player.level().addFreshEntity(dropEntity);
        this.controller.client().pump();
        return ActionResult.success("dropped " + count + "x " + itemId + " from inventory slot " + invSlot,
                Map.of("slot", invSlot, "item", itemId, "count", count));
    }

    /**
     * 叫醒正在睡觉的假玩家（发送真实的 {@code STOP_SLEEPING} 玩家命令包）。
     */
    public ActionResult wakeUp() {
        ServerPlayer player = player();
        if (!player.isSleeping()) {
            return ActionResult.failed("player is not sleeping");
        }
        player.connection.handlePlayerCommand(new ServerboundPlayerCommandPacket(
                player, ServerboundPlayerCommandPacket.Action.STOP_SLEEPING));
        this.controller.client().pump();
        return ActionResult.success("woke up");
    }

    public ActionResult swapOffhand() {
        ServerPlayer player = player();
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN, this.nextSequence()));
        this.controller.client().pump();
        return ActionResult.success("swapped main hand with off hand");
    }

    // ------------------------------------------------------------------
    // 攻击 / 使用 / 交互
    // ------------------------------------------------------------------

    public ActionResult attackRaycast() {
        ServerPlayer player = player();
        EntityHitResult entityHit = Raycasts.pickEntity(player, REACH_ENTITY);
        if (entityHit != null) {
            return this.attack(entityHit.getEntity());
        }
        BlockHitResult blockHit = Raycasts.pickBlock(player, REACH_BLOCK, false);
        if (blockHit.getType() == HitResult.Type.BLOCK) {
            return this.mine(blockHit.getBlockPos(), null);
        }
        return this.swing();
    }

    public ActionResult attack(@Nullable Entity target) {
        ServerPlayer player = player();
        if (target == null) {
            target = Raycasts.pickEntity(player, REACH_ENTITY) == null
                    ? null : Raycasts.pickEntity(player, REACH_ENTITY).getEntity();
        }
        if (target == null) {
            return ActionResult.failed("no entity in reach");
        }
        if (target == player) {
            return ActionResult.failed("cannot attack self");
        }
        if (!player.isWithinEntityInteractionRange(target, REACH_ENTITY)) {
            return ActionResult.failed("entity out of reach");
        }
        player.connection.handleAttack(new ServerboundAttackPacket(target.getId()));
        this.controller.client().pump();
        return ActionResult.success("attacked " + target.getName().getString(),
                Map.of("entity", target.getStringUUID(), "health", target instanceof net.minecraft.world.entity.LivingEntity le ? le.getHealth() : 0.0F));
    }

    public ActionResult interact(@Nullable Entity target) {
        ServerPlayer player = player();
        if (target == null) {
            EntityHitResult hit = Raycasts.pickEntity(player, REACH_ENTITY);
            if (hit == null) {
                return ActionResult.failed("no entity in reach");
            }
            target = hit.getEntity();
        }
        if (!player.isWithinEntityInteractionRange(target, REACH_ENTITY)) {
            return ActionResult.failed("entity out of reach");
        }
        player.connection.handleInteract(new ServerboundInteractPacket(
                target.getId(), InteractionHand.MAIN_HAND,
                new Vec3(0.0D, target.getBbHeight() * 0.5D, 0.0D), player.isShiftKeyDown()));
        this.controller.client().pump();
        return ActionResult.success("interacted with " + target.getName().getString());
    }

    /**
     * 带精确命中点的实体交互（interactAt）：用于马/羊驼装备、盔甲架、船等需要点位的交互。
     * worldPoint 为世界坐标；为空时取实体包围盒中心。
     */
    public ActionResult interactAt(@Nullable Entity target, @Nullable Vec3 worldPoint) {
        ServerPlayer player = player();
        if (target == null) {
            EntityHitResult hit = Raycasts.pickEntity(player, REACH_ENTITY);
            if (hit == null) {
                return ActionResult.failed("no entity in reach");
            }
            target = hit.getEntity();
        }
        if (!player.isWithinEntityInteractionRange(target, REACH_ENTITY)) {
            return ActionResult.failed("entity out of reach");
        }
        Vec3 point = worldPoint != null ? worldPoint
                : target.position().add(0.0D, target.getBbHeight() * 0.5D, 0.0D);
        player.connection.handleInteract(new ServerboundInteractPacket(
                target.getId(), InteractionHand.MAIN_HAND,
                point.subtract(target.position()), player.isShiftKeyDown()));
        this.controller.client().pump();
        return ActionResult.success(String.format("interacted at %.2f,%.2f,%.2f with %s",
                point.x, point.y, point.z, target.getName().getString()));
    }

    /**
     * 准星交互（右键）：实体 > 方块 > 空气使用物品。
     */
    public ActionResult useRaycast() {
        ServerPlayer player = player();
        EntityHitResult entityHit = Raycasts.pickEntity(player, REACH_ENTITY);
        if (entityHit != null) {
            return this.interact(entityHit.getEntity());
        }
        BlockHitResult blockHit = Raycasts.pickBlock(player, REACH_BLOCK, false);
        if (blockHit.getType() == HitResult.Type.BLOCK) {
            return this.useOn(blockHit);
        }
        return this.useItemOnce();
    }

    public ActionResult useOn(BlockHitResult hit) {
        ServerPlayer player = player();
        InteractionHand hand = this.chooseHand();
        player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(hand, hit, this.nextSequence()));
        this.controller.client().pump();
        return ActionResult.success(String.format("used item on block %s face=%s hand=%s",
                hit.getBlockPos().toShortString(), hit.getDirection(), hand));
    }

    public ActionResult useOn(BlockPos pos, @Nullable Direction face) {
        ServerPlayer player = player();
        Direction direction = face == null ? this.preferredFace(pos) : face;
        Vec3 center = Vec3.atCenterOf(pos);
        Vec3 hitVec = center.add(Vec3.atLowerCornerOf(direction.getStep()).scale(0.5D));
        BlockHitResult hit = new BlockHitResult(hitVec, direction, pos, false);
        return this.useOn(hit);
    }

    public ActionResult useItemOnce() {
        ServerPlayer player = player();
        if (player.getMainHandItem().isEmpty() && !player.getOffhandItem().isEmpty()) {
            player.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.OFF_HAND, this.nextSequence(), player.getYRot(), player.getXRot()));
        } else {
            player.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, this.nextSequence(), player.getYRot(), player.getXRot()));
        }
        this.controller.client().pump();
        return ActionResult.success("used item in air");
    }

    public void beginUse() {
        if (this.using) {
            return;
        }
        this.using = true;
        this.useItemOnce();
    }

    public void endUse() {
        if (!this.using) {
            return;
        }
        this.using = false;
        ServerPlayer player = player();
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN, this.nextSequence()));
        this.controller.client().pump();
    }

    public ActionResult useHold(int ticks, @Nullable Completion callback) {
        if (this.using) {
            return ActionResult.failed("already using an item");
        }
        this.beginUse();
        this.controller.scheduler().delay(Math.max(1, ticks), () -> {
            this.endUse();
            ActionResult result = ActionResult.success("used item for " + ticks + " ticks");
            if (callback != null) {
                callback.onComplete(result);
            }
        });
        return ActionResult.started("holding use key for " + ticks + " ticks");
    }

    private InteractionHand chooseHand() {
        ServerPlayer player = player();
        if (player.getMainHandItem().isEmpty() && !player.getOffhandItem().isEmpty()) {
            return InteractionHand.OFF_HAND;
        }
        return InteractionHand.MAIN_HAND;
    }

    /**
     * 选择离玩家视线最近的方块面：方向 = 方块中心 -> 眼睛。
     * （旧实现用反方向，会点到底面，服务端对部分容器的底面点击会拒绝。）
     */
    private Direction preferredFace(BlockPos pos) {
        ServerPlayer player = player();
        Vec3 eye = player.getEyePosition(1.0F);
        Vec3 center = Vec3.atCenterOf(pos);
        Vec3 delta = eye.subtract(center);
        return Direction.getApproximateNearest(delta.x, delta.y, delta.z);
    }

    // ------------------------------------------------------------------
    // 完整破坏方块流程
    // ------------------------------------------------------------------

    public ActionResult mine(@Nullable BlockPos requested, @Nullable Completion callback) {
        ServerPlayer player = player();
        BlockPos pos;
        Direction direction;
        if (requested == null) {
            BlockHitResult hit = Raycasts.pickBlock(player, REACH_BLOCK, false);
            if (hit.getType() != HitResult.Type.BLOCK) {
                return ActionResult.failed("no block in reach");
            }
            pos = hit.getBlockPos();
            direction = hit.getDirection();
        } else {
            pos = requested;
            direction = this.preferredFace(pos);
        }
        return this.mineBlock(pos, direction, callback);
    }

    private ActionResult mineBlock(BlockPos pos, Direction direction, @Nullable Completion callback) {
        ServerPlayer player = player();
        if (!player.isWithinBlockInteractionRange(pos, 1.5D)) {
            return ActionResult.failed("block out of reach: " + pos.toShortString());
        }
        BlockState state = player.level().getBlockState(pos);
        if (state.isAir()) {
            return ActionResult.failed("block at " + pos.toShortString() + " is air");
        }
        float progress = state.getDestroyProgress(player, player.level(), pos);
        if (progress <= 0.0F && !player.isCreative()) {
            return ActionResult.failed("block " + pos.toShortString() + " cannot be destroyed with the current tool");
        }
        // 中断上一次未完成的挖掘
        this.abortActiveMine("interrupted by new mine");

        this.activeMinePos = pos.immutable();
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, direction, this.nextSequence()));
        this.controller.client().pump();

        if (player.level().getBlockState(pos).isAir()) {
            this.finishMine(pos, callback, ActionResult.success("destroyed " + pos.toShortString() + " instantly"));
            return ActionResult.success("destroyed " + pos.toShortString() + " instantly");
        }

        int expectedTicks = progress > 0 ? (int) Math.ceil(1.0D / progress) : 20;
        int maxTicks = expectedTicks * 2 + 100;
        int[] waited = {0};
        ActionScheduler.Task[] holder = new ActionScheduler.Task[1];
        holder[0] = this.controller.scheduler().everyTick(i -> {
            waited[0]++;
            ServerPlayer current = this.player();
            if (!current.isAlive() || current.hasDisconnected()) {
                holder[0].cancel();
                this.finishMine(pos, callback, ActionResult.failed("player died while mining"));
                return;
            }
            BlockState currentState = current.level().getBlockState(pos);
            if (currentState.isAir()) {
                holder[0].cancel();
                current.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, pos, direction, this.nextSequence()));
                this.controller.client().pump();
                this.finishMine(pos, callback, ActionResult.success(
                        "destroyed " + pos.toShortString() + " in " + waited[0] + " ticks"));
                return;
            }
            // 与真实客户端一致：本地累积挖掘进度，进度满时发送 STOP_DESTROY_BLOCK，
            // 服务端在 handleBlockBreakAction 的 STOP 分支中完成破坏。
            float progressPerTick = currentState.getDestroyProgress(current, current.level(), pos);
            float accumulated = progressPerTick * (waited[0] + 2);
            if (accumulated >= 1.0F) {
                holder[0].cancel();
                current.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, pos, direction, this.nextSequence()));
                this.controller.client().pump();
                this.controller.scheduler().delay(8, () -> {
                    boolean broken = current.level().getBlockState(pos).isAir();
                    this.finishMine(pos, callback, broken
                            ? ActionResult.success("destroyed " + pos.toShortString() + " in ~" + (waited[0] + 8) + " ticks")
                            : ActionResult.failed("server rejected destruction of " + pos.toShortString()
                                    + " (state=" + current.level().getBlockState(pos) + ")"));
                });
                return;
            }
            if (waited[0] > maxTicks) {
                holder[0].cancel();
                current.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, pos, direction, this.nextSequence()));
                this.controller.client().pump();
                this.finishMine(pos, callback, ActionResult.failed("mining timed out after " + waited[0] + " ticks"));
            }
        }, null);
        this.activeMineTask = holder[0];
        this.activeMineCallback = callback;
        return ActionResult.started("mining " + pos.toShortString() + " (~" + expectedTicks + "t)");
    }

    private void finishMine(BlockPos pos, @Nullable Completion callback, ActionResult result) {
        if (pos.equals(this.activeMinePos)) {
            this.activeMinePos = null;
            this.activeMineTask = null;
            this.activeMineCallback = null;
        }
        if (callback != null) {
            callback.onComplete(result);
        }
    }

    public void abortActiveMine(String reason) {
        if (this.activeMineTask != null) {
            this.activeMineTask.cancel();
            this.activeMineTask = null;
        }
        if (this.activeMinePos != null) {
            ServerPlayer player = player();
            player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, this.activeMinePos, this.preferredFace(this.activeMinePos),
                    this.nextSequence()));
            this.controller.client().pump();
            Completion cb = this.activeMineCallback;
            this.activeMineCallback = null;
            this.activeMinePos = null;
            if (cb != null) {
                cb.onComplete(ActionResult.cancelled("mining aborted: " + reason));
            }
        }
    }

    // ------------------------------------------------------------------
    // 死亡 / 重生
    // ------------------------------------------------------------------

    public ActionResult kill() {
        ServerPlayer player = player();
        if (!player.isAlive()) {
            return ActionResult.failed("player is already dead");
        }
        player.hurt(player.damageSources().genericKill(), Float.MAX_VALUE);
        if (player.isAlive()) {
            player.die(player.damageSources().genericKill());
        }
        this.controller.client().pump();
        boolean dead = !player.isAlive();
        return dead
                ? ActionResult.success("player killed")
                : ActionResult.failed("player could not be killed (a mod may cancel damage)");
    }

    public ActionResult respawn() {
        ServerPlayer player = player();
        if (player.isAlive()) {
            return ActionResult.failed("player is still alive, respawn button has no effect");
        }
        player.connection.handleClientCommand(new ServerboundClientCommandPacket(
                ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
        this.controller.rebind();
        this.controller.client().pump();
        ServerPlayer respawned = this.controller.player();
        return ActionResult.success("respawned", Map.of(
                "health", respawned.getHealth(),
                "dimension", respawned.level().dimension().identifier().toString(),
                "pos", respawned.blockPosition().toShortString()));
    }

    // ------------------------------------------------------------------
    // 通用测试动作：确定性输入与状态准备（P0-2）
    // ------------------------------------------------------------------

    /**
     * useair [times]：直接发送 ServerboundUseItemPacket，不做方块/实体射线，
     * 保证一定走"在空气中右键"路径（技能测试常用）。
     */
    public ActionResult useAir(int times) {
        if (times <= 0) {
            return ActionResult.failed("times must be >= 1");
        }
        for (int i = 0; i < times; i++) {
            this.useItemOnce();
        }
        return ActionResult.success("used item in air x" + times);
    }

    /**
     * sneak &lt;on|off|toggle&gt;：显式控制潜行，走真实 PRESS/RELEASE_SHIFT_KEY 数据包。
     */
    public ActionResult sneak(String mode) {
        ServerPlayer player = player();
        boolean current = player.isShiftKeyDown();
        boolean target;
        switch (mode.toLowerCase(Locale.ROOT)) {
            case "on", "true" -> target = true;
            case "off", "false" -> target = false;
            case "toggle" -> target = !current;
            default -> {
                return ActionResult.failed("usage: sneak <on|off|toggle>");
            }
        }
        if (target == current) {
            return ActionResult.success("already " + (target ? "sneaking" : "standing"));
        }
        player.connection.handlePlayerInput(new ServerboundPlayerInputPacket(new Input(
                false, false, false, false, false, target, player.isSprinting())));
        player.setShiftKeyDown(target);
        this.controller.client().pump();
        return ActionResult.success(target ? "sneaking" : "standing");
    }

    /**
     * pdset &lt;key&gt; &lt;value&gt;：写入玩家持久化 NBT（Fabric Data Attachment）。
     * 按字面量自动选择类型：true/false → bool，整数 → int（超界为 long），小数 → double，其余 → string。
     */
    public ActionResult setPersistent(String key, String rawValue) {
        ServerPlayer player = player();
        CompoundTag data = com.lisheng.exfakeplayer.server.PersistentData.of(player);
        String type;
        if (rawValue.equalsIgnoreCase("true") || rawValue.equalsIgnoreCase("false")) {
            data.putBoolean(key, Boolean.parseBoolean(rawValue));
            type = "bool";
        } else {
            Long asLong = parseLongOrNull(rawValue);
            if (asLong != null) {
                if (asLong >= Integer.MIN_VALUE && asLong <= Integer.MAX_VALUE) {
                    data.putInt(key, (int) (long) asLong);
                    type = "int";
                } else {
                    data.putLong(key, asLong);
                    type = "long";
                }
            } else {
                Double asDouble = parseDoubleOrNull(rawValue);
                if (asDouble != null) {
                    data.putDouble(key, asDouble);
                    type = "double";
                } else {
                    data.putString(key, rawValue);
                    type = "string";
                }
            }
        }
        this.controller.client().pump();
        return ActionResult.success("persistent " + key + " = " + rawValue + " (" + type + ")",
                Map.of("key", key, "type", type, "value", rawValue));
    }

    /**
     * pdget &lt;key&gt;：读取玩家持久化 NBT（带类型）。
     */
    public ActionResult getPersistent(String key) {
        Tag tag = com.lisheng.exfakeplayer.server.PersistentData.of(player()).get(key);
        if (tag == null) {
            return ActionResult.failed("persistentData key not found: " + key);
        }
        String type = switch (tag.getId()) {
            case Tag.TAG_BYTE -> "bool/byte";
            case Tag.TAG_SHORT -> "short";
            case Tag.TAG_INT -> "int";
            case Tag.TAG_LONG -> "long";
            case Tag.TAG_FLOAT -> "float";
            case Tag.TAG_DOUBLE -> "double";
            case Tag.TAG_STRING -> "string";
            default -> "tag(" + tag.getId() + ")";
        };
        String text;
        if (tag instanceof ByteTag value) {
            text = Byte.toString(value.byteValue());
        } else if (tag instanceof ShortTag value) {
            text = Short.toString(value.shortValue());
        } else if (tag instanceof IntTag value) {
            text = Integer.toString(value.intValue());
        } else if (tag instanceof LongTag value) {
            text = Long.toString(value.longValue());
        } else if (tag instanceof FloatTag value) {
            text = Float.toString(value.floatValue());
        } else if (tag instanceof DoubleTag value) {
            text = Double.toString(value.doubleValue());
        } else if (tag instanceof StringTag value) {
            text = value.value();
        } else {
            text = tag.toString();
        }
        return ActionResult.success("persistent " + key + " = " + text + " (" + type + ")",
                Map.of("key", key, "type", type, "value", text));
    }

    /**
     * blockdata merge &lt;pos&gt; &lt;snbt&gt;：等价于 /data merge block，
     * 用于直接准备方块实体状态（写入的键必须是该方块实体实际会保存/读取的 NBT 键）。
     */
    public ActionResult blockDataMerge(BlockPos pos, String snbt) {
        ServerPlayer player = player();
        var level = player.level();
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity == null) {
            return ActionResult.failed("no block entity at " + pos.toShortString());
        }
        CompoundTag patch;
        try {
            patch = TagParser.parseCompoundFully(snbt);
        } catch (Exception e) {
            return ActionResult.failed("invalid SNBT: " + e.getMessage());
        }
        CompoundTag full = blockEntity.saveWithFullMetadata(level.registryAccess());
        mergeTags(full, patch);
        try {
            blockEntity.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
                    net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), full));
        } catch (Throwable t) {
            return ActionResult.failed("block entity load failed: " + t);
        }
        blockEntity.setChanged();
        BlockState state = level.getBlockState(pos);
        level.sendBlockUpdated(pos, state, state, 3);
        this.controller.client().pump();
        return ActionResult.success("merged block data at " + pos.toShortString()
                + " keys=" + patch.keySet(), Map.of("keys", patch.keySet()));
    }

    private static void mergeTags(CompoundTag target, CompoundTag patch) {
        for (String key : patch.keySet()) {
            Tag value = patch.get(key);
            if (value == null) {
                continue;
            }
            Tag existing = target.get(key);
            if (value instanceof CompoundTag patchChild && existing instanceof CompoundTag existingChild) {
                mergeTags(existingChild, patchChild);
            } else {
                target.put(key, value.copy());
            }
        }
    }

    /**
     * containerset &lt;pos&gt; &lt;slot&gt; &lt;item&gt; [count] [snbt]：
     * 直接写入容器/方块实体槽位（item 为 empty/air 时清空）。
     */
    public ActionResult containerSet(BlockPos pos, int slot, String itemId, int count, @Nullable String snbt) {
        ServerPlayer player = player();
        var level = player.level();
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity == null) {
            return ActionResult.failed("no block entity at " + pos.toShortString());
        }
        if (!(blockEntity instanceof Container container)) {
            return ActionResult.failed("block entity at " + pos.toShortString()
                    + " is not a container (" + blockEntity.getClass().getSimpleName() + ")");
        }
        if (slot < 0 || slot >= container.getContainerSize()) {
            return ActionResult.failed("container slot " + slot + " out of range (0-"
                    + (container.getContainerSize() - 1) + ")");
        }
        ItemStack stack;
        if (itemId.equalsIgnoreCase("empty") || itemId.equalsIgnoreCase("air")
                || itemId.equals("minecraft:air")) {
            stack = ItemStack.EMPTY;
        } else {
            try {
                stack = parseItemStack(itemId, Math.max(1, count), snbt);
            } catch (IllegalArgumentException e) {
                return ActionResult.failed(e.getMessage());
            }
        }
        container.setItem(slot, stack);
        container.setChanged();
        BlockState state = level.getBlockState(pos);
        level.sendBlockUpdated(pos, state, state, 3);
        this.controller.client().pump();
        return ActionResult.success("container " + pos.toShortString() + " slot " + slot
                + " = " + describeStack(stack), Map.of("slot", slot));
    }

    /**
     * cooldown clear [itemId|all]：清空物品冷却，便于连续测试 skill1/skill2。
     */
    public ActionResult clearCooldown(@Nullable String itemSpec) {
        ServerPlayer player = player();
        Map<?, ?> map = cooldownMap(player.getCooldowns());
        if (map == null) {
            return ActionResult.failed("could not access ItemCooldowns map (reflection failed)");
        }
        String spec = itemSpec == null || itemSpec.isBlank() ? "all" : itemSpec;
        if (spec.equalsIgnoreCase("all")) {
            int size = map.size();
            map.clear();
            return ActionResult.success("cleared " + size + " active cooldown(s)");
        }
        Identifier id;
        try {
            id = Identifier.tryParse(spec);
            if (id == null) {
                return ActionResult.failed("invalid item id: " + spec);
            }
        } catch (Exception e) {
            return ActionResult.failed("invalid item id: " + spec);
        }
        Item item = BuiltInRegistries.ITEM.getValue(id);
        if (item == null || !BuiltInRegistries.ITEM.containsKey(id)) {
            return ActionResult.failed("unknown item: " + spec);
        }
        Identifier group = player.getCooldowns().getCooldownGroup(new ItemStack(item));
        boolean removed = map.keySet().removeIf(key -> group.equals(key));
        return ActionResult.success("cooldown " + id + (removed ? " cleared" : " was not active"));
    }

    private static Map<?, ?> cooldownMap(ItemCooldowns cooldowns) {
        for (Field field : ItemCooldowns.class.getDeclaredFields()) {
            if (!Map.class.isAssignableFrom(field.getType())) {
                continue;
            }
            try {
                field.setAccessible(true);
                if (field.get(cooldowns) instanceof Map<?, ?> map) {
                    return map;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Long parseLongOrNull(String text) {
        try {
            return Long.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double parseDoubleOrNull(String text) {
        try {
            return Double.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * reconnect：断开当前连接后用同一 UUID / 位置 / 游戏模式重新登录。
     * 用于验证重连后的背包（playerdata）、容器与能力值同步。
     */
    public ActionResult reconnect() {
        ServerPlayer player = player();
        String name = this.controller.name();
        var uuid = this.controller.uuid();
        var level = player.level();
        Vec3 pos = player.position();
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        GameType mode = player.gameMode.getGameModeForPlayer();
        ActionResult removed = this.controller.manager().remove(name);
        if (!removed.isOk()) {
            return removed;
        }
        ActionResult spawned = this.controller.manager().spawn(name, level, pos, yaw, pitch, uuid);
        if (spawned.isFailed()) {
            return spawned;
        }
        FakePlayerController fresh = this.controller.manager().get(name);
        if (fresh != null && mode != null) {
            fresh.actions().setGameMode(mode.getName());
        }
        return ActionResult.success("reconnected fake player " + name,
                Map.of("uuid", uuid.toString(),
                        "pos", String.format("%.2f,%.2f,%.2f", pos.x, pos.y, pos.z)));
    }

    public ActionResult closeContainer() {
        ServerPlayer player = player();
        int containerId = player.containerMenu.containerId;
        player.connection.handleContainerClose(new ServerboundContainerClosePacket(containerId));
        this.controller.client().pump();
        this.controller.client().clearScreen();
        return ActionResult.success("closed container " + containerId);
    }

    // ------------------------------------------------------------------
    // 原版 GUI 文本/按钮类操作
    // ------------------------------------------------------------------

    /**
     * 容器菜单按钮（附魔台等级、织布机图案、切石机选项、信标确认等）。
     */
    public ActionResult menuButton(int buttonId) {
        ServerPlayer player = player();
        player.connection.handleContainerButtonClick(
                new ServerboundContainerButtonClickPacket(player.containerMenu.containerId, buttonId));
        this.controller.client().pump();
        return ActionResult.success("clicked menu button " + buttonId
                + " on " + player.containerMenu.getClass().getSimpleName());
    }

    /**
     * 铁砧重命名 / 铁砧界面文本输入。
     */
    public ActionResult renameItem(String name) {
        ServerPlayer player = player();
        player.connection.handleRenameItem(new ServerboundRenameItemPacket(name));
        this.controller.client().pump();
        return ActionResult.success("sent rename: " + name);
    }

    /**
     * 书与笔编辑（slot 为快捷栏 0-8 下标）。
     */
    public ActionResult editBook(int hotbarSlot, java.util.List<String> pages, @Nullable String title) {
        ServerPlayer player = player();
        if (hotbarSlot < 0 || hotbarSlot > 8) {
            return ActionResult.failed("book slot must be hotbar 0-8");
        }
        player.connection.handleEditBook(new ServerboundEditBookPacket(
                hotbarSlot, pages, title == null ? java.util.Optional.empty() : java.util.Optional.of(title)));
        this.controller.client().pump();
        return ActionResult.success("edited book in slot " + hotbarSlot + " (" + pages.size() + " pages)");
    }

    /**
     * 告示牌编辑（需玩家靠近该告示牌）。
     */
    public ActionResult editSign(BlockPos pos, boolean front, java.util.List<String> lines) {
        ServerPlayer player = player();
        String[] array = {"", "", "", ""};
        for (int i = 0; i < Math.min(4, lines.size()); i++) {
            array[i] = lines.get(i);
        }
        player.connection.handleSignUpdate(new ServerboundSignUpdatePacket(pos,
                java.util.List.of(array[0], array[1], array[2], array[3]),
                front ? SignTextSlot.FRONT : SignTextSlot.BACK));
        this.controller.client().pump();
        return ActionResult.success("sent sign text to " + pos.toShortString() + (front ? " (front)" : " (back)"));
    }

    /**
     * 信标效果选择（需信标菜单打开）。
     */
    public ActionResult setBeacon(@Nullable String primaryEffectId, @Nullable String secondaryEffectId) {
        ServerPlayer player = player();
        java.util.Optional<net.minecraft.core.Holder<MobEffect>> primary = resolveEffect(primaryEffectId);
        java.util.Optional<net.minecraft.core.Holder<MobEffect>> secondary = resolveEffect(secondaryEffectId);
        player.connection.handleSetBeaconPacket(new ServerboundSetBeaconPacket(primary, secondary));
        this.controller.client().pump();
        return ActionResult.success("sent beacon effects: " + primary.map(e -> primaryEffectId).orElse("none")
                + "/" + secondary.map(e -> secondaryEffectId).orElse("none"));
    }

    private static java.util.Optional<net.minecraft.core.Holder<MobEffect>> resolveEffect(@Nullable String id) {
        if (id == null || id.isBlank() || id.equalsIgnoreCase("none")) {
            return java.util.Optional.empty();
        }
        try {
            net.minecraft.resources.Identifier location = net.minecraft.resources.Identifier.tryParse(id);
            if (location != null && BuiltInRegistries.MOB_EFFECT.containsKey(location)) {
                MobEffect effect = BuiltInRegistries.MOB_EFFECT.getValue(location);
                if (effect != null) {
                    return java.util.Optional.of(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect));
                }
            }
        } catch (Throwable ignored) {
        }
        return java.util.Optional.empty();
    }

    /**
     * 村民交易选择（需商贩菜单打开）。
     */
    public ActionResult selectTrade(int index) {
        ServerPlayer player = player();
        player.connection.handleSelectTrade(new ServerboundSelectTradePacket(index));
        this.controller.client().pump();
        return ActionResult.success("selected trade " + index);
    }

    /**
     * 中键选取方块（创造物品栏 / pick item）。
     */
    public ActionResult pickItem(int inventorySlot) {
        // 26.3：客户端中键选取不再携带背包槽位，而是按准星目标发给服务端
        // （ServerboundPickItemFromBlockPacket / ServerboundPickItemFromEntityPacket）。
        ServerPlayer player = player();
        EntityHitResult entityHit = Raycasts.pickEntity(player, REACH_ENTITY);
        if (entityHit != null) {
            Entity target = entityHit.getEntity();
            player.connection.handlePickItemFromEntity(new ServerboundPickItemFromEntityPacket(target.getId(), true));
            this.controller.client().pump();
            return ActionResult.success("picked item from entity " + target.getName().getString());
        }
        BlockHitResult blockHit = Raycasts.pickBlock(player, REACH_BLOCK, false);
        if (blockHit.getType() == HitResult.Type.BLOCK) {
            player.connection.handlePickItemFromBlock(new ServerboundPickItemFromBlockPacket(blockHit.getBlockPos(), true));
            this.controller.client().pump();
            return ActionResult.success("picked item from block " + blockHit.getBlockPos().toShortString());
        }
        return ActionResult.failed("no block or entity in crosshair to pick (slot argument " + inventorySlot + " is ignored in 26.3)");
    }

    // ------------------------------------------------------------------
    // 聊天 / 命令
    // ------------------------------------------------------------------

    public ActionResult chat(String text) {
        ServerPlayer player = player();
        try {
            // 与真实客户端聊天路径一致：broadcastChatMessage 会触发 Fabric ServerMessageEvents.CHAT_MESSAGE（可被监听/取消）
            PlayerChatMessage message = PlayerChatMessage.unsigned(player.getUUID(), text);
            this.controller.server().getPlayerList().broadcastChatMessage(
                    message, player.createCommandSourceStack(), ChatType.bind(ChatType.CHAT, player));
            this.controller.client().pump();
            return ActionResult.success("chat sent: " + text);
        } catch (Throwable t) {
            this.controller.server().getPlayerList().broadcastSystemMessage(
                    Component.literal("<" + player.getGameProfile().name() + "> " + text).withStyle(ChatFormatting.WHITE), false);
            return ActionResult.success("chat broadcast (fallback): " + text);
        }
    }

    public ActionResult command(String command) {
        ServerPlayer player = player();
        String normalized = command.startsWith("/") ? command.substring(1) : command;
        int before = this.controller.client().chatLog().size();
        StringBuilder feedback = new StringBuilder();
        boolean[] success = {true};
        try {
            CommandSourceStack source = player.createCommandSourceStack();
            source = source.withCallback((ok, result) -> success[0] &= ok);
            this.controller.server().getCommands().performPrefixedCommand(source, normalized);
        } catch (Throwable t) {
            return ActionResult.failed("command error: " + t.getMessage());
        }
        this.controller.client().pump();
        var log = this.controller.client().chatLog();
        for (int i = before; i < log.size(); i++) {
            if (i > before) {
                feedback.append('\n');
            }
            feedback.append(log.get(i).text());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("success", success[0]);
        data.put("output", feedback.toString());
        return success[0]
                ? ActionResult.success("command executed: " + normalized, data)
                : ActionResult.failed("command failed: " + normalized + (feedback.length() > 0 ? " -> " + feedback : ""));
    }

    // ------------------------------------------------------------------
    // 游戏模式 / 创造模式物品栏
    // ------------------------------------------------------------------

    /**
     * 切换游戏模式（走 ServerPlayerGameMode#changeGameModeForPlayer 真实路径）。
     */
    public ActionResult setGameMode(String mode) {
        GameType type = GameType.byName(mode, null);
        if (type == null) {
            return ActionResult.failed("unknown gamemode: " + mode + " (survival/creative/adventure/spectator)");
        }
        ServerPlayer player = player();
        boolean changed = player.gameMode.changeGameModeForPlayer(type);
        this.controller.client().pump();
        return ActionResult.success("gamemode " + (changed ? "changed to " : "already ") + type.getName(),
                Map.of("gameMode", type.getName()));
    }

    /**
     * 创造物品栏设置槽位（真实 ServerboundSetCreativeModeSlotPacket）。
     * slot 为 InventoryMenu 槽位：1-4 合成格、5-8 盔甲、9-35 背包、36-44 快捷栏、45 副手。
     * itemId 为 air 或 count &lt;= 0 时清空该槽位；snbt 支持完整物品 NBT。
     */
    public ActionResult creativeSetSlot(int slot, String itemId, int count, @Nullable String snbt) {
        ServerPlayer player = player();
        if (!player.gameMode.isCreative()) {
            return ActionResult.failed("creative mode required (run: gamemode creative)");
        }
        if (slot < 1 || slot > 45) {
            return ActionResult.failed("creative slot must be 1-45 (0 is the crafting result slot)");
        }
        ItemStack stack;
        try {
            stack = parseItemStack(itemId, count, snbt);
        } catch (IllegalArgumentException e) {
            return ActionResult.failed(e.getMessage());
        }
        player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(slot, stack));
        this.controller.client().pump();
        return ActionResult.success("creative slot " + slot + " = " + describeStack(stack),
                Map.of("slot", slot));
    }

    /**
     * 创造模式给物品（自动放入已有同物品堆叠或空槽，无需 OP）。
     */
    public ActionResult creativeGive(String itemId, int count, @Nullable String snbt) {
        ServerPlayer player = player();
        if (!player.gameMode.isCreative()) {
            return ActionResult.failed("creative mode required (run: gamemode creative)");
        }
        if (count <= 0) {
            return ActionResult.failed("count must be > 0");
        }
        ItemStack proto;
        try {
            proto = parseItemStack(itemId, Math.min(count, 64), snbt);
        } catch (IllegalArgumentException e) {
            return ActionResult.failed(e.getMessage());
        }
        if (proto.isEmpty()) {
            return ActionResult.failed("cannot give air; use creativeset with air to clear a slot");
        }
        AbstractContainerMenu menu = player.inventoryMenu;
        int remaining = count;
        List<Integer> usedSlots = new ArrayList<>();

        // 1) 合并到已有同物品堆叠（9-44：背包 + 快捷栏）
        for (int slot = 9; slot <= 44 && remaining > 0; slot++) {
            ItemStack existing = menu.getSlot(slot).getItem();
            if (existing.isEmpty() || !ItemStack.isSameItemSameComponents(existing, proto)) {
                continue;
            }
            int max = Math.min(64, Math.max(1, existing.getMaxStackSize()));
            int space = max - existing.getCount();
            if (space <= 0) {
                continue;
            }
            int put = Math.min(space, remaining);
            ItemStack copy = proto.copy();
            copy.setCount(existing.getCount() + put);
            player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(slot, copy));
            remaining -= put;
            usedSlots.add(slot);
        }
        // 2) 空槽：优先快捷栏 36-44，其次背包 9-35
        for (int pass = 0; pass < 2 && remaining > 0; pass++) {
            int from = pass == 0 ? 36 : 9;
            int to = pass == 0 ? 44 : 35;
            for (int slot = from; slot <= to && remaining > 0; slot++) {
                if (!menu.getSlot(slot).getItem().isEmpty()) {
                    continue;
                }
                int max = Math.min(64, Math.max(1, proto.getMaxStackSize()));
                int put = Math.min(max, remaining);
                ItemStack copy = proto.copy();
                copy.setCount(put);
                player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(slot, copy));
                remaining -= put;
                usedSlots.add(slot);
            }
        }
        this.controller.client().pump();
        int placed = count - remaining;
        if (placed == 0) {
            return ActionResult.failed("inventory full: could not give " + itemId);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("slots", usedSlots);
        data.put("placed", placed);
        data.put("remaining", remaining);
        if (remaining > 0) {
            return ActionResult.failed("inventory full: placed " + placed + "/" + count + "x " + itemId
                    + " into " + usedSlots, data);
        }
        return ActionResult.success("gave " + placed + "x " + itemId + " into slots " + usedSlots, data);
    }

    private ItemStack parseItemStack(String itemId, int count, @Nullable String snbt) {
        Identifier id;
        try {
            id = Identifier.tryParse(itemId);
            if (id == null) {
                throw new IllegalArgumentException("invalid item id: " + itemId);
            }
        } catch (Throwable t) {
            throw new IllegalArgumentException("invalid item id: " + itemId);
        }
        if (!BuiltInRegistries.ITEM.containsKey(id)) {
            throw new IllegalArgumentException("unknown item: " + itemId);
        }
        Item item = BuiltInRegistries.ITEM.getValue(id);
        if (item == null || item == Items.AIR || count <= 0) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = new ItemStack(item);
        int max = Math.min(64, Math.max(1, stack.getMaxStackSize()));
        stack.setCount(Math.min(count, max));
        if (snbt != null && !snbt.isBlank()) {
            try {
                CompoundTag tag = TagParser.parseCompoundFully(snbt);
                CompoundTag custom = tag.copy();
                net.minecraft.network.chat.Component customName = null;
                // 兼容 1.20 风格的 display:{Name:'{"text":...}'}，映射为 26.3 的 custom_name 组件
                if (tag.contains("display") && tag.get("display") instanceof CompoundTag display) {
                    if (display.contains("Name") && display.get("Name") instanceof StringTag nameTag) {
                        String json = nameTag.value();
                        try {
                            var parsed = net.minecraft.network.chat.ComponentSerialization.CODEC.parse(
                                    com.mojang.serialization.JsonOps.INSTANCE,
                                    com.google.gson.JsonParser.parseString(json));
                            customName = parsed.result().orElse(null);
                        } catch (Throwable ignored) {
                            customName = null;
                        }
                        if (customName == null) {
                            customName = net.minecraft.network.chat.Component.literal(json);
                        }
                    }
                    custom.remove("display");
                }
                if (customName != null) {
                    stack.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, customName);
                }
                if (!custom.isEmpty()) {
                    stack.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                            net.minecraft.world.item.component.CustomData.of(custom));
                }
            } catch (Exception e) {
                throw new IllegalArgumentException("invalid SNBT: " + e.getMessage());
            }
        }
        return stack;
    }

    private static String describeStack(ItemStack stack) {
        if (stack.isEmpty()) {
            return "empty";
        }
        return stack.getCount() + "x " + BuiltInRegistries.ITEM.getKey(stack.getItem());
    }

    public ActionResult op(boolean op) {
        var nameAndId = this.player().nameAndId();
        if (op) {
            this.controller.server().getPlayerList().op(nameAndId);
        } else {
            this.controller.server().getPlayerList().deop(nameAndId);
        }
        return ActionResult.success("operator=" + op);
    }

    public boolean isUsing() {
        return this.using;
    }

    @Nullable
    public BlockPos activeMinePos() {
        return this.activeMinePos;
    }

    public Map<String, Object> snapshot() {
        ServerPlayer player = player();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", player.getGameProfile().name());
        map.put("uuid", player.getStringUUID());
        map.put("dimension", player.level().dimension().identifier().toString());
        map.put("pos", String.format("%.2f,%.2f,%.2f", player.getX(), player.getY(), player.getZ()));
        map.put("blockPos", player.blockPosition().toShortString());
        map.put("yaw", player.getYRot());
        map.put("pitch", player.getXRot());
        map.put("health", player.getHealth());
        map.put("maxHealth", player.getMaxHealth());
        map.put("food", player.getFoodData().getFoodLevel());
        map.put("gameMode", player.gameMode.getGameModeForPlayer().getName());
        map.put("onGround", player.onGround());
        map.put("sneaking", player.isShiftKeyDown());
        map.put("sprinting", player.isSprinting());
        map.put("alive", player.isAlive());
        map.put("selectedSlot", player.getInventory().getSelectedSlot());
        map.put("mainHand", player.getMainHandItem().getItem().builtInRegistryHolder().key().identifier().toString());
        map.put("menu", player.containerMenu.getClass().getSimpleName());
        map.put("using", this.using);
        map.put("activeMine", this.activeMinePos == null ? null : this.activeMinePos.toShortString());
        Entity rootVehicle = player.getRootVehicle();
        map.put("vehicle", rootVehicle == player ? "none"
                : BuiltInRegistries.ENTITY_TYPE.getKey(rootVehicle.getType()) + " " + rootVehicle.getStringUUID());
        return map;
    }
}
