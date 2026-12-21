package com.lisheng.exfakeplayer.server.event;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import com.lisheng.exfakeplayer.ExFakePlayerMod;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.AdvancementEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.CanPlayerSleepEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.TradeWithVillagerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

/**
 * NeoForge 事件监听 → 写入 {@link EventLog}（通过 {@link EventBusSubscriber} 自动注册到游戏事件总线）。
 */
@EventBusSubscriber(modid = ExFakePlayerMod.MOD_ID)
public final class ServerEventLogger {

    private ServerEventLogger() {
    }

    private static String playerName(Player player) {
        return player.getGameProfile().getName();
    }

    private static String typeId(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
    }

    private static String entityName(Entity entity) {
        if (entity instanceof Player player) {
            return playerName(player);
        }
        return typeId(entity);
    }

    private static String blockId(net.minecraft.world.level.block.state.BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    private static String itemId(ItemStack stack) {
        if (stack.isEmpty()) {
            return "minecraft:air";
        }
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static String pos(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    private static boolean isServerEntity(Entity entity) {
        return entity != null && entity.level() != null && !entity.level().isClientSide();
    }

    private static String dim(ResourceKey<Level> key) {
        return key.location().toString();
    }

    // ------------------------------------------------------------------
    // 玩家生命周期
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        String name = playerName(player);
        EventLog.record("join", name + " joined", EventLog.data("player", name));
    }

    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        String name = playerName(player);
        EventLog.record("leave", name + " left", EventLog.data("player", name));
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        String name = playerName(player);
        EventLog.record("respawn", name + " respawned", EventLog.data("player", name));
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        String name = playerName(player);
        String from = dim(event.getFrom());
        String to = dim(event.getTo());
        EventLog.record("dimension", name + " -> " + to + " (from " + from + ")",
                EventLog.data("player", name, "from", from, "to", to));
    }

    // ------------------------------------------------------------------
    // 伤害 / 死亡
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onLivingHurt(LivingDamageEvent.Post event) {
        LivingEntity entity = event.getEntity();
        if (!isServerEntity(entity)) {
            return;
        }
        float amount = event.getNewDamage();
        if (amount <= 0.0F) {
            return;
        }
        String source = event.getSource().getMsgId();
        Entity direct = event.getSource().getDirectEntity();
        Entity attacker = event.getSource().getEntity();
        String who = entityName(entity);
        StringBuilder summary = new StringBuilder(who).append(" hurt ").append(amount).append(" by ").append(source);
        if (attacker != null && attacker != entity) {
            summary.append(" (").append(entityName(attacker)).append(")");
        } else if (direct != null && direct != entity) {
            summary.append(" (").append(typeId(direct)).append(")");
        }
        EventLog.record("hurt", summary.toString(), EventLog.data(
                "entity", who, "amount", amount, "source", source,
                "attacker", attacker == null ? "" : entityName(attacker)));
    }

    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (!isServerEntity(entity)) {
            return;
        }
        String source = event.getSource().getMsgId();
        Entity attacker = event.getSource().getEntity();
        String who = entityName(entity);
        String summary = who + " died by " + source
                + (attacker != null && attacker != entity ? " (" + entityName(attacker) + ")" : "");
        EventLog.record("death", summary, EventLog.data(
                "entity", who, "source", source,
                "attacker", attacker == null ? "" : entityName(attacker)));
    }

    // ------------------------------------------------------------------
    // 方块 / 交互 / 物品
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        Player player = event.getPlayer();
        String name = playerName(player);
        BlockPos pos = event.getPos();
        String block = blockId(event.getState());
        EventLog.record("block_break", name + " broke " + block + " at " + pos(pos),
                EventLog.data("player", name, "block", block, "pos", pos(pos)));
    }

    @SubscribeEvent
    public static void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        Entity entity = event.getEntity();
        if (entity == null || !isServerEntity(entity)) {
            return;
        }
        String who = entityName(entity);
        BlockPos pos = event.getPos();
        String block = blockId(event.getPlacedBlock());
        EventLog.record("block_place", who + " placed " + block + " at " + pos(pos),
                EventLog.data("entity", who, "block", block, "pos", pos(pos)));
    }

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        if (player.level().isClientSide) {
            return;
        }
        String name = playerName(player);
        BlockPos pos = event.getPos();
        String block = blockId(player.level().getBlockState(pos));
        String item = itemId(event.getItemStack());
        EventLog.record("use_block", name + " used " + item + " on " + block + " at " + pos(pos)
                        + " face=" + event.getFace(),
                EventLog.data("player", name, "block", block, "item", item, "pos", pos(pos),
                        "face", String.valueOf(event.getFace()), "hand", String.valueOf(event.getHand())));
    }

    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        Player player = event.getEntity();
        if (player.level().isClientSide) {
            return;
        }
        String name = playerName(player);
        String item = itemId(event.getItemStack());
        EventLog.record("use_item", name + " used " + item,
                EventLog.data("player", name, "item", item, "hand", String.valueOf(event.getHand())));
    }

    @SubscribeEvent
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        Player player = event.getEntity();
        if (player.level().isClientSide) {
            return;
        }
        String name = playerName(player);
        String target = typeId(event.getTarget());
        EventLog.record("interact_entity", name + " interacted with " + target,
                EventLog.data("player", name, "target", target, "hand", String.valueOf(event.getHand())));
    }

    @SubscribeEvent
    public static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        Player player = event.getEntity();
        if (player.level().isClientSide) {
            return;
        }
        String name = playerName(player);
        String target = typeId(event.getTarget());
        EventLog.record("interact_entity_at", name + " interacted with " + target,
                EventLog.data("player", name, "target", target, "hand", String.valueOf(event.getHand())));
    }

    @SubscribeEvent
    public static void onAttackEntity(AttackEntityEvent event) {
        Player player = event.getEntity();
        if (player.level().isClientSide) {
            return;
        }
        String name = playerName(player);
        String target = typeId(event.getTarget());
        EventLog.record("attack_entity", name + " attacked " + target,
                EventLog.data("player", name, "target", target));
    }

    @SubscribeEvent
    public static void onItemPickup(ItemEntityPickupEvent.Post event) {
        Player player = event.getPlayer();
        if (player.level().isClientSide) {
            return;
        }
        String name = playerName(player);
        ItemStack stack = event.getOriginalStack();
        String item = itemId(stack);
        int count = stack.getCount();
        EventLog.record("pickup", name + " picked up " + count + "x " + item,
                EventLog.data("player", name, "item", item, "count", count));
    }

    @SubscribeEvent
    public static void onContainerOpen(PlayerContainerEvent.Open event) {
        if (event.getEntity().level().isClientSide) {
            return;
        }
        String name = playerName(event.getEntity());
        String menu = event.getContainer().getClass().getSimpleName();
        EventLog.record("container_open", name + " opened " + menu,
                EventLog.data("player", name, "menu", menu));
    }

    @SubscribeEvent
    public static void onContainerClose(PlayerContainerEvent.Close event) {
        if (event.getEntity().level().isClientSide) {
            return;
        }
        String name = playerName(event.getEntity());
        String menu = event.getContainer().getClass().getSimpleName();
        EventLog.record("container_close", name + " closed " + menu,
                EventLog.data("player", name, "menu", menu));
    }

    // ------------------------------------------------------------------
    // 聊天 / 进度 / 村民交易 / 睡觉
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onChat(ServerChatEvent event) {
        String name = playerName(event.getPlayer());
        String text = event.getRawText();
        EventLog.record("chat", name + " said: " + text,
                EventLog.data("player", name, "message", text));
    }

    @SubscribeEvent
    public static void onAdvancement(AdvancementEvent.AdvancementEarnEvent event) {
        if (event.getEntity().level().isClientSide) {
            return;
        }
        String name = playerName(event.getEntity());
        String id = event.getAdvancement().id().toString();
        EventLog.record("advancement", name + " earned " + id,
                EventLog.data("player", name, "advancement", id));
    }

    @SubscribeEvent
    public static void onTrade(TradeWithVillagerEvent event) {
        if (event.getEntity().level().isClientSide) {
            return;
        }
        String name = playerName(event.getEntity());
        String villager = typeId(event.getAbstractVillager());
        ItemStack result = event.getMerchantOffer().getResult();
        EventLog.record("trade", name + " traded with " + villager + " for " + result.getCount() + "x " + itemId(result),
                EventLog.data("player", name, "villager", villager, "result", itemId(result),
                        "count", result.getCount()));
    }

    @SubscribeEvent
    public static void onSleep(CanPlayerSleepEvent event) {
        if (event.getEntity().level().isClientSide || event.getProblem() != null) {
            return;
        }
        String name = playerName(event.getEntity());
        BlockPos pos = event.getPos();
        EventLog.record("sleep", name + " slept at " + pos(pos),
                EventLog.data("player", name, "pos", pos(pos)));
    }
}
