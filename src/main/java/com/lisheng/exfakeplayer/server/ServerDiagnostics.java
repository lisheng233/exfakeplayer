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

    private static final Field ENTITY_TICK_LIST_FIELD = findField(ServerLevel.class, "entityTickList");
    private static final Field GAME_TICKS_FIELD = findGameTicksField();
    private static final Field DESTROYING_FIELD = findGameModeField("isDestroyingBlock");
    private static final Field DESTROY_POS_FIELD = findGameModeField("destroyPos");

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
            Field craftSlotsField = net.minecraft.world.inventory.CraftingMenu.class.getDeclaredField("craftSlots");
            craftSlotsField.setAccessible(true);
            net.minecraft.world.inventory.CraftingContainer craft =
                    (net.minecraft.world.inventory.CraftingContainer) craftSlotsField.get(menu);
            for (int i = 0; i < craft.getContainerSize(); i++) {
                if (!craft.getItem(i).isEmpty()) {
                    lines.add("craft[" + i + "]=" + craft.getItem(i));
                }
            }
            java.util.Optional<net.minecraft.world.item.crafting.CraftingRecipe> recipe =
                    player.server.getRecipeManager().getRecipeFor(
                            net.minecraft.world.item.crafting.RecipeType.CRAFTING, craft, player.serverLevel());
            lines.add("recipeMatch=" + recipe.map(r -> r.getId().toString()).orElse("<none>"));
            Field resultSlotsField = net.minecraft.world.inventory.CraftingMenu.class.getDeclaredField("resultSlots");
            resultSlotsField.setAccessible(true);
            net.minecraft.world.inventory.ResultContainer result =
                    (net.minecraft.world.inventory.ResultContainer) resultSlotsField.get(menu);
            lines.add("resultSlot=" + result.getItem(0));
            lines.add("lootRecipeUsed=" + (result.getRecipeUsed() == null ? "<null>"
                    : result.getRecipeUsed().getId().toString()));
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
