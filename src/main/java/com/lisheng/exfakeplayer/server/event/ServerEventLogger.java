package com.lisheng.exfakeplayer.server.event;

import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.EntityHitResult;

/**
 * Fabric 事件监听 → 写入 {@link EventLog}。
 *
 * <p>Fabric API 直接提供的回调在这里用 lambda 注册；Fabric 没有对应事件的部分
 * （进度奖励、物品拾取、容器开关、方块放置、村民交易）由 {@code com.lisheng.exfakeplayer.mixin}
 * 里的轻量 Mixin 钩子调用本类的静态记录方法。</p>
 */
public final class ServerEventLogger {

    private ServerEventLogger() {
    }

    private static String playerName(Player player) {
        return player.getGameProfile().name();
    }

    private static String typeId(Entity entity) {
        return String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));
    }

    private static String entityName(Entity entity) {
        if (entity instanceof Player player) {
            return playerName(player);
        }
        return typeId(entity);
    }

    private static String blockId(BlockState state) {
        return String.valueOf(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    private static String itemId(ItemStack stack) {
        if (stack.isEmpty()) {
            return "minecraft:air";
        }
        return String.valueOf(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    private static String pos(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    private static boolean isServerEntity(Entity entity) {
        return entity != null && entity.level() != null && !entity.level().isClientSide();
    }

    private static String dim(ResourceKey<Level> key) {
        return key.identifier().toString();
    }

    public static void register() {
        // 玩家生命周期
        ServerPlayerEvents.JOIN.register(player -> {
            String name = playerName(player);
            EventLog.record("join", name + " joined", EventLog.data("player", name));
        });
        ServerPlayerEvents.LEAVE.register(player -> {
            String name = playerName(player);
            EventLog.record("leave", name + " left", EventLog.data("player", name));
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            String name = playerName(newPlayer);
            EventLog.record("respawn", name + " respawned", EventLog.data("player", name));
        });
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> {
            String name = playerName(player);
            String from = dim(origin.dimension());
            String to = dim(destination.dimension());
            EventLog.record("dimension", name + " -> " + to + " (from " + from + ")",
                    EventLog.data("player", name, "from", from, "to", to));
        });

        // 伤害 / 死亡
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damageTaken, blocked) -> {
            if (!isServerEntity(entity) || damageTaken <= 0.0F) {
                return;
            }
            String src = source.getMsgId();
            Entity direct = source.getDirectEntity();
            Entity attacker = source.getEntity();
            String who = entityName(entity);
            StringBuilder summary = new StringBuilder(who).append(" hurt ").append(damageTaken)
                    .append(" by ").append(src);
            if (attacker != null && attacker != entity) {
                summary.append(" (").append(entityName(attacker)).append(")");
            } else if (direct != null && direct != entity) {
                summary.append(" (").append(typeId(direct)).append(")");
            }
            EventLog.record("hurt", summary.toString(), EventLog.data(
                    "entity", who, "amount", damageTaken, "source", src,
                    "attacker", attacker == null ? "" : entityName(attacker)));
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!isServerEntity(entity)) {
                return;
            }
            String src = source.getMsgId();
            Entity attacker = source.getEntity();
            String who = entityName(entity);
            String summary = who + " died by " + src
                    + (attacker != null && attacker != entity ? " (" + entityName(attacker) + ")" : "");
            EventLog.record("death", summary, EventLog.data(
                    "entity", who, "source", src,
                    "attacker", attacker == null ? "" : entityName(attacker)));
        });

        // 方块 / 交互
        PlayerBlockBreakEvents.AFTER.register((level, player, blockPos, state, blockEntity) -> {
            if (level.isClientSide()) {
                return;
            }
            String name = playerName(player);
            String block = blockId(state);
            EventLog.record("block_break", name + " broke " + block + " at " + pos(blockPos),
                    EventLog.data("player", name, "block", block, "pos", pos(blockPos)));
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!level.isClientSide()) {
                String name = playerName(player);
                BlockPos blockPos = hit.getBlockPos();
                String block = blockId(level.getBlockState(blockPos));
                String item = itemId(player.getItemInHand(hand));
                EventLog.record("use_block", name + " used " + item + " on " + block + " at " + pos(blockPos)
                                + " face=" + hit.getDirection(),
                        EventLog.data("player", name, "block", block, "item", item, "pos", pos(blockPos),
                                "face", String.valueOf(hit.getDirection()), "hand", String.valueOf(hand)));
            }
            return InteractionResult.PASS;
        });
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (!level.isClientSide()) {
                String name = playerName(player);
                String item = itemId(player.getItemInHand(hand));
                EventLog.record("use_item", name + " used " + item,
                        EventLog.data("player", name, "item", item, "hand", String.valueOf(hand)));
            }
            return InteractionResult.PASS;
        });
        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (!level.isClientSide()) {
                String name = playerName(player);
                String target = typeId(entity);
                if (hitResult != null) {
                    EventLog.record("interact_entity_at", name + " interacted with " + target,
                            EventLog.data("player", name, "target", target, "hand", String.valueOf(hand)));
                } else {
                    EventLog.record("interact_entity", name + " interacted with " + target,
                            EventLog.data("player", name, "target", target, "hand", String.valueOf(hand)));
                }
            }
            return InteractionResult.PASS;
        });
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (!level.isClientSide()) {
                String name = playerName(player);
                String target = typeId(entity);
                EventLog.record("attack_entity", name + " attacked " + target,
                        EventLog.data("player", name, "target", target));
            }
            return InteractionResult.PASS;
        });

        // 聊天 / 睡觉
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
            String name = playerName(sender);
            String text = message.signedContent();
            EventLog.record("chat", name + " said: " + text,
                    EventLog.data("player", name, "message", text));
        });
        EntitySleepEvents.START_SLEEPING.register((entity, sleepPos) -> {
            if (entity instanceof ServerPlayer player) {
                String name = playerName(player);
                EventLog.record("sleep", name + " slept at " + pos(sleepPos),
                        EventLog.data("player", name, "pos", pos(sleepPos)));
            }
        });
    }

    // ------------------------------------------------------------------
    // 由 Mixin 钩子调用（Fabric API 没有对应事件的部分）
    // ------------------------------------------------------------------

    public static void recordAdvancement(ServerPlayer player, AdvancementHolder holder) {
        if (player == null || holder == null) {
            return;
        }
        String name = playerName(player);
        String id = holder.id().toString();
        EventLog.record("advancement", name + " earned " + id,
                EventLog.data("player", name, "advancement", id));
    }

    public static void recordPickup(Player player, ItemStack stack, int count) {
        if (player == null || stack == null || count <= 0) {
            return;
        }
        String name = playerName(player);
        String item = itemId(stack);
        EventLog.record("pickup", name + " picked up " + count + "x " + item,
                EventLog.data("player", name, "item", item, "count", count));
    }

    public static void recordContainerOpen(Player player, AbstractContainerMenu menu) {
        if (player == null || menu == null) {
            return;
        }
        String name = playerName(player);
        String menuName = menu.getClass().getSimpleName();
        EventLog.record("container_open", name + " opened " + menuName,
                EventLog.data("player", name, "menu", menuName));
    }

    public static void recordContainerClose(Player player, AbstractContainerMenu menu) {
        if (player == null || menu == null) {
            return;
        }
        String name = playerName(player);
        String menuName = menu.getClass().getSimpleName();
        EventLog.record("container_close", name + " closed " + menuName,
                EventLog.data("player", name, "menu", menuName));
    }

    public static void recordBlockPlace(Player player, BlockState state, BlockPos blockPos) {
        if (player == null || state == null || blockPos == null) {
            return;
        }
        String name = playerName(player);
        String block = blockId(state);
        EventLog.record("block_place", name + " placed " + block + " at " + pos(blockPos),
                EventLog.data("entity", name, "block", block, "pos", pos(blockPos)));
    }

    public static void recordTrade(Player player, Entity villager, ItemStack result) {
        if (player == null || result == null || result.isEmpty()) {
            return;
        }
        String name = playerName(player);
        String villagerId = villager == null ? "minecraft:villager" : typeId(villager);
        EventLog.record("trade", name + " traded with " + villagerId + " for "
                        + result.getCount() + "x " + itemId(result),
                EventLog.data("player", name, "villager", villagerId, "result", itemId(result),
                        "count", result.getCount()));
    }
}
