package com.lisheng.exfakeplayer.server;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.EntityTickList;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * 服务端运行时诊断：确认假玩家是否真正参与服务端 tick（entityTickList / ticking range）。
 */
public final class ServerDiagnostics {

    private static final Field ENTITY_TICK_LIST_FIELD = findFieldAny(
            ServerLevel.class, "entityTickList", EntityTickList.class);

    /**
     * 按**字段类型**找唯一字段：正式服里 MC 类被混淆，按名字反射会 NoSuchFieldException，
     * 但类型是确定的。用于「该类型在类里只有一个字段」的情形（entityTickList / craftSlots /
     * resultSlots / destroyPos）。
     *
     * <p>找不到或有多个候选时返回 null，调用方已按「null → 输出 ?」降级，不会抛。
     */
    private static Field findFieldByType(Class<?> owner, Class<?> type) {
        if (owner == null || type == null) {
            return null;
        }
        Field found = null;
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!type.isAssignableFrom(f.getType())) {
                    continue;
                }
                if (found != null) {
                    return null;              // 有歧义，宁可返回 null 也不猜
                }
                found = f;
            }
            if (found != null) {
                break;
            }
        }
        if (found != null) {
            try {
                found.setAccessible(true);
            } catch (Throwable ignored) {
                // 正式服里已由 AT 开放，setAccessible 可能被模块系统拒绝，不影响 get
            }
        }
        return found;
    }

    private static Field findFieldAny(Class<?> owner, String name, Class<?> type) {
        Field byName = findField(owner, name);
        return byName != null ? byName : findFieldByType(owner, type);
    }

    private static final Field GAME_TICKS_FIELD = findGameTicksField();
    private static final Field DESTROYING_FIELD = findGameModeField("isDestroyingBlock");
    private static final Field DESTROY_POS_FIELD = findFieldAny(
            net.minecraft.server.level.ServerPlayerGameMode.class, "destroyPos",
            net.minecraft.core.BlockPos.class);

    private ServerDiagnostics() {
    }

    private static Field findGameTicksField() {
        try {
            Class<?> gameModeClass = Class.forName("net.minecraft.server.level.ServerPlayerGameMode");
            return findField(gameModeClass, "gameTicks");
        } catch (Throwable t) {
            return null;
        }
    }

    private static Field findGameModeField(String name) {
        try {
            Class<?> gameModeClass = Class.forName("net.minecraft.server.level.ServerPlayerGameMode");
            return findField(gameModeClass, name);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 挖掘诊断字符串（反射 ServerPlayerGameMode 内部状态）。
     */
    public static String gameModeDebug(ServerPlayer player) {
        StringBuilder sb = new StringBuilder();
        try {
            Object gameMode = player.gameMode;
            sb.append("gameTicks=").append(GAME_TICKS_FIELD == null ? "?" : GAME_TICKS_FIELD.getInt(gameMode));
            sb.append(" isDestroying=").append(DESTROYING_FIELD == null ? "?" : DESTROYING_FIELD.get(gameMode));
            sb.append(" destroyPos=").append(DESTROY_POS_FIELD == null ? "?" : DESTROY_POS_FIELD.get(gameMode));
        } catch (Throwable t) {
            sb.append("error=").append(t);
        }
        return sb.toString();
    }

    /**
     * 合成菜单诊断：打印 3x3 网格内容、配方匹配结果与结果槽内容。
     */
    public static List<String> recipeCheck(FakePlayerController controller) {
        List<String> lines = new ArrayList<>();
        ServerPlayer player = controller.player();
        lines.add("menu=" + player.containerMenu.getClass().getSimpleName());
        if (!(player.containerMenu instanceof net.minecraft.world.inventory.CraftingMenu menu)) {
            lines.add("not a CraftingMenu");
            return lines;
        }
        try {
            Field craftSlotsField = findFieldAny(net.minecraft.world.inventory.CraftingMenu.class,
                    "craftSlots", net.minecraft.world.inventory.CraftingContainer.class);
            if (craftSlotsField == null) {
                lines.add("craftSlots 字段定位失败（正式服混淆且类型兜底也未命中）");
                return lines;
            }
            net.minecraft.world.inventory.CraftingContainer craft =
                    (net.minecraft.world.inventory.CraftingContainer) craftSlotsField.get(menu);
            for (int i = 0; i < craft.getContainerSize(); i++) {
                if (!craft.getItem(i).isEmpty()) {
                    lines.add("craft[" + i + "]=" + craft.getItem(i));
                }
            }
            java.util.List<net.minecraft.world.item.ItemStack> items = new java.util.ArrayList<>();
            for (int i = 0; i < craft.getContainerSize(); i++) {
                items.add(craft.getItem(i));
            }
            net.minecraft.world.item.crafting.CraftingInput input =
                    net.minecraft.world.item.crafting.CraftingInput.of(3, 3, items);
            java.util.Optional<net.minecraft.world.item.crafting.RecipeHolder<net.minecraft.world.item.crafting.CraftingRecipe>> recipe =
                    player.server.getRecipeManager().getRecipeFor(
                            net.minecraft.world.item.crafting.RecipeType.CRAFTING, input, player.serverLevel());
            lines.add("recipeMatch=" + recipe.map(r -> r.id().toString()).orElse("<none>"));
            Field resultSlotsField = findFieldAny(net.minecraft.world.inventory.CraftingMenu.class,
                    "resultSlots", net.minecraft.world.inventory.ResultContainer.class);
            if (resultSlotsField == null) {
                lines.add("resultSlots 字段定位失败");
                return lines;
            }
            net.minecraft.world.inventory.ResultContainer result =
                    (net.minecraft.world.inventory.ResultContainer) resultSlotsField.get(menu);
            lines.add("resultSlot=" + result.getItem(0));
            lines.add("lootRecipeUsed=" + (result.getRecipeUsed() == null ? "<null>"
                    : result.getRecipeUsed().id().toString()));
        } catch (Throwable t) {
            lines.add("recipeCheck error: " + t);
        }
        return lines;
    }

    private static Field findField(Class<?> owner, String name) {
        if (owner == null) {
            return null;
        }
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (Throwable t) {
            return null;
        }
    }

    public static List<String> describe(FakePlayerController controller) {
        List<String> lines = new ArrayList<>();
        ServerPlayer player = controller.player();
        lines.add("player=" + player.getGameProfile().getName() + " entityId=" + player.getId());
        lines.add("serverTick=" + controller.server().getTickCount());
        lines.add("tickCount=" + player.tickCount);
        lines.add("isRemoved=" + player.isRemoved() + " isAlive=" + player.isAlive()
                + " hasDisconnected=" + player.hasDisconnected());
        lines.add("pos=" + String.format("%.3f,%.3f,%.3f", player.getX(), player.getY(), player.getZ())
                + " onGround=" + player.onGround() + " verticalCollisionBelow=" + player.verticalCollisionBelow);
        ServerLevel level = player.serverLevel();
        ChunkPos chunkPos = player.chunkPosition();
        lines.add("chunk=" + chunkPos + " dimension=" + level.dimension().location());
        try {
            boolean tickingRange = level.getChunkSource().chunkMap.getDistanceManager()
                    .inEntityTickingRange(chunkPos.toLong());
            lines.add("inEntityTickingRange=" + tickingRange);
        } catch (Throwable t) {
            lines.add("inEntityTickingRange=<error " + t + ">");
        }
        try {
            if (ENTITY_TICK_LIST_FIELD != null) {
                EntityTickList tickList = (EntityTickList) ENTITY_TICK_LIST_FIELD.get(level);
                lines.add("entityTickList.contains=" + tickList.contains(player));
            } else {
                lines.add("entityTickList=<unavailable>");
            }
        } catch (Throwable t) {
            lines.add("entityTickList=<error " + t + ">");
        }
        try {
            if (GAME_TICKS_FIELD != null) {
                Object gameMode = player.gameMode;
                lines.add("gameMode.gameTicks=" + GAME_TICKS_FIELD.getInt(gameMode));
            }
        } catch (Throwable t) {
            lines.add("gameMode.gameTicks=<error " + t + ">");
        }
        return lines;
    }
}
