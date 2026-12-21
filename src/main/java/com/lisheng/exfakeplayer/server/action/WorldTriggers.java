package com.lisheng.exfakeplayer.server.action;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 确定性世界触发（参考 Carpet TIS Addition 的 {@code /manipulate}）：
 *
 * <ul>
 *   <li>{@code randomtick <x y z> [times]}：立即执行 N 次方块随机刻（{@code BlockState#randomTick}）；</li>
 *   <li>{@code tiletick <x y z> <blockId|auto> [delay]}：调度一次方块计划刻（{@code Level#scheduleTick}）；</li>
 *   <li>{@code blockevent <x y z> <blockId|auto> <eventId> <eventParam>}：触发一次方块事件（活塞等 {@code triggerEvent}）；</li>
 *   <li>{@code update <x y z> [block|state|light]}：发射方块更新（{@code updateNeighborsAt}）/ 比较器输出更新
 *       （{@code updateNeighbourForOutputSignal}）/ 光照检查（{@code LightEngine#checkBlock}）；</li>
 *   <li>{@code removeentity <selector>}：直接移除匹配的非玩家实体（不产生掉落/死亡流程）。</li>
 * </ul>
 *
 * 命令 {@code /efp trigger ...}、脚本语句 {@code trigger ...} 与动作 {@code bot trigger ...} 共用该入口。
 */
public final class WorldTriggers {

    private WorldTriggers() {
    }

    public static ActionResult handle(ServerLevel level, List<String> args) {
        if (args.isEmpty()) {
            return ActionResult.failed("usage: trigger randomtick <x y z> [times] | tiletick <x y z> <blockId|auto> [delay]"
                    + " | blockevent <x y z> <blockId|auto> <eventId> <eventParam> | update <x y z> [block|state|light]"
                    + " | removeentity <selector>");
        }
        String sub = args.get(0).toLowerCase(Locale.ROOT);
        try {
            switch (sub) {
                case "randomtick":
                    return randomTick(level, args);
                case "tiletick":
                    return scheduleTick(level, args);
                case "blockevent":
                    return blockEvent(level, args);
                case "update":
                    return emitUpdate(level, args);
                case "removeentity":
                    return removeEntity(level, args);
                default:
                    return ActionResult.failed("unknown trigger: " + sub
                            + " (use randomtick|tiletick|blockevent|update|removeentity)");
            }
        } catch (NumberFormatException e) {
            return ActionResult.failed("invalid number in trigger " + sub + ": " + e.getMessage());
        }
    }

    private static ActionResult randomTick(ServerLevel level, List<String> args) {
        if (args.size() < 4) {
            return ActionResult.failed("usage: trigger randomtick <x y z> [times]");
        }
        BlockPos pos = parsePos(args, 1);
        int times = args.size() > 4 ? Integer.parseInt(args.get(4)) : 1;
        if (times <= 0) {
            return ActionResult.failed("times must be > 0");
        }
        BlockState state = level.getBlockState(pos);
        for (int i = 0; i < times; i++) {
            // 每次随机刻都重新读取当前方块状态：randomTick 依赖传入 state（例如作物年龄）
            state = level.getBlockState(pos);
            state.randomTick(level, pos, level.getRandom());
        }
        return ActionResult.success("random-ticked " + blockId(state) + " at " + pos.toShortString() + " x" + times);
    }

    private static ActionResult scheduleTick(ServerLevel level, List<String> args) {
        if (args.size() < 5) {
            return ActionResult.failed("usage: trigger tiletick <x y z> <blockId|auto> [delay]");
        }
        BlockPos pos = parsePos(args, 1);
        Block block = resolveBlock(level, pos, args.get(4));
        if (block == null) {
            return ActionResult.failed("unknown block: " + args.get(4));
        }
        int delay = args.size() > 5 ? Integer.parseInt(args.get(5)) : 1;
        if (delay < 0) {
            return ActionResult.failed("delay must be >= 0");
        }
        level.scheduleTick(pos, block, delay);
        return ActionResult.success("scheduled tick for " + BuiltInRegistries.BLOCK.getKey(block)
                + " at " + pos.toShortString() + " delay=" + delay + "t");
    }

    private static ActionResult blockEvent(ServerLevel level, List<String> args) {
        if (args.size() < 7) {
            return ActionResult.failed("usage: trigger blockevent <x y z> <blockId|auto> <eventId> <eventParam>");
        }
        BlockPos pos = parsePos(args, 1);
        Block block = resolveBlock(level, pos, args.get(4));
        if (block == null) {
            return ActionResult.failed("unknown block: " + args.get(4));
        }
        int eventId = Integer.parseInt(args.get(5));
        int eventParam = Integer.parseInt(args.get(6));
        level.blockEvent(pos, block, eventId, eventParam);
        return ActionResult.success("queued block event " + eventId + "/" + eventParam + " for "
                + BuiltInRegistries.BLOCK.getKey(block) + " at " + pos.toShortString());
    }

    private static ActionResult emitUpdate(ServerLevel level, List<String> args) {
        if (args.size() < 4) {
            return ActionResult.failed("usage: trigger update <x y z> [block|state|light]");
        }
        BlockPos pos = parsePos(args, 1);
        String kind = args.size() > 4 ? args.get(4).toLowerCase(Locale.ROOT) : "block";
        BlockState state = level.getBlockState(pos);
        switch (kind) {
            case "block" -> level.updateNeighborsAt(pos, state.getBlock());
            case "state" -> level.updateNeighbourForOutputSignal(pos, state.getBlock());
            case "light" -> level.getChunkSource().getLightEngine().checkBlock(pos);
            default -> {
                return ActionResult.failed("unknown update kind: " + kind + " (use block|state|light)");
            }
        }
        return ActionResult.success("emitted " + kind + " update at " + pos.toShortString());
    }

    private static ActionResult removeEntity(ServerLevel level, List<String> args) {
        if (args.size() < 2) {
            return ActionResult.failed("usage: trigger removeentity <selector>");
        }
        String selectorText = String.join(" ", args.subList(1, args.size()));
        EntitySelector selector;
        try {
            StringReader reader = new StringReader(selectorText);
            selector = new EntitySelectorParser(reader, true).parse();
            if (reader.canRead()) {
                return ActionResult.failed("trailing characters after selector: '" + reader.getRemaining() + "'");
            }
        } catch (CommandSyntaxException e) {
            return ActionResult.failed("invalid selector '" + selectorText + "': " + e.getMessage());
        }
        CommandSourceStack source = level.getServer().createCommandSourceStack().withLevel(level);
        int removed = 0;
        int skippedPlayers = 0;
        List<Entity> targets;
        try {
            targets = new ArrayList<>(selector.findEntities(source));
        } catch (CommandSyntaxException e) {
            return ActionResult.failed("selector '" + selectorText + "' failed: " + e.getMessage());
        }
        for (Entity entity : targets) {
            if (entity instanceof Player) {
                skippedPlayers++;
                continue;
            }
            if (entity.isRemoved()) {
                continue;
            }
            entity.discard();
            removed++;
        }
        return ActionResult.success("removed " + removed + " entities (" + selectorText + ")"
                + (skippedPlayers > 0 ? ", skipped " + skippedPlayers + " player(s)" : ""));
    }

    // ------------------------------------------------------------------

    private static BlockPos parsePos(List<String> args, int offset) {
        return new BlockPos(Integer.parseInt(args.get(offset)), Integer.parseInt(args.get(offset + 1)),
                Integer.parseInt(args.get(offset + 2)));
    }

    @Nullable
    private static Block resolveBlock(ServerLevel level, BlockPos pos, String spec) {
        if (spec.equalsIgnoreCase("auto")) {
            Block current = level.getBlockState(pos).getBlock();
            return current == Blocks.AIR ? null : current;
        }
        ResourceLocation id = ResourceLocation.tryParse(spec.contains(":") ? spec : "minecraft:" + spec);
        if (id == null) {
            return null;
        }
        if (!BuiltInRegistries.BLOCK.containsKey(id)) {
            return null;
        }
        return BuiltInRegistries.BLOCK.get(id);
    }

    private static String blockId(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }
}
