package com.lisheng.exfakeplayer.server.action;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.api.FakeKey;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 动作分发：将 "动作名 + 字符串参数" 翻译为具体 API 调用。
 * 命令与脚本共用该入口，保证两边行为一致。
 */
public final class ActionDispatcher {

    private ActionDispatcher() {
    }

    public static ActionResult execute(FakePlayerController controller, String action, List<String> args,
                                       @Nullable PlayerActions.Completion completion) {
        try {
            ActionResult result = dispatch(controller, action, args, completion);
            controller.record(action + " " + String.join(" ", args), result);
            return result;
        } catch (Throwable t) {
            ActionResult failed = ActionResult.failed("action '" + action + "' error: " + t);
            controller.record(action + " " + String.join(" ", args), failed);
            return failed;
        }
    }

    private static ActionResult dispatch(FakePlayerController controller, String action, List<String> args,
                                         @Nullable PlayerActions.Completion completion) {
        PlayerActions actions = controller.actions();
        String normalized = action.toLowerCase();
        switch (normalized) {
            case "key": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: key <tap|press|hold|down|up> <key> [times] [interval]"
                            + " | key <key> once|continuous|interval <ticks>");
                }
                // ActionPack 风格写法：key <key> once|continuous|interval [ticks]（如 key attack continuous / key use interval 5）
                FakeKey firstKey = FakeKey.byName(args.get(0));
                String second = args.get(1).toLowerCase();
                if (firstKey != null && (second.equals("once") || second.equals("continuous") || second.equals("interval"))) {
                    switch (second) {
                        case "once":
                            return controller.keys().once(firstKey);
                        case "continuous":
                            return controller.keys().continuous(firstKey);
                        default: {
                            int interval = args.size() > 2 ? Integer.parseInt(args.get(2)) : 5;
                            return controller.keys().interval(firstKey, interval);
                        }
                    }
                }
                String mode = args.get(0).toLowerCase();
                FakeKey key = FakeKey.byName(args.get(1));
                if (key == null) {
                    return ActionResult.failed("unknown key: " + args.get(1));
                }
                switch (mode) {
                    case "tap":
                        return controller.keys().tap(key);
                    case "press": {
                        int times = args.size() > 2 ? Integer.parseInt(args.get(2)) : 1;
                        int interval = args.size() > 3 ? Integer.parseInt(args.get(3)) : 5;
                        ActionResult started = controller.keys().press(key, times, interval);
                        if (started.isStarted() && completion != null) {
                            int total = (times - 1) * Math.max(1, interval) + 2;
                            controller.scheduler().delay(total, () -> completion.onComplete(
                                    ActionResult.success("pressed " + key.id() + " x" + times)));
                        }
                        return started;
                    }
                    case "hold": {
                        int ticks = args.size() > 2 ? Integer.parseInt(args.get(2)) : 20;
                        ActionResult started = controller.keys().hold(key, ticks);
                        if (started.isStarted() && completion != null) {
                            controller.scheduler().delay(ticks + 1, () -> completion.onComplete(
                                    ActionResult.success("held " + key.id() + " for " + ticks + "t")));
                        }
                        return started;
                    }
                    case "down":
                        return controller.keys().down(key);
                    case "up":
                        return controller.keys().up(key);
                    default:
                        return ActionResult.failed("unknown key mode: " + mode
                                + " (use tap|press|hold|down|up <key>, or <key> once|continuous|interval <ticks>)");
                }
            }
            case "stop": {
                ActionResult stopped = controller.keys().stopAll();
                if (controller.actions().navigation().cancel("stop")) {
                    return ActionResult.success(stopped.message() + ", navigation");
                }
                return stopped;
            }
            case "trigger": {
                return WorldTriggers.handle(controller.player().serverLevel(), args);
            }
            case "raycast": {
                require(args, 6, "raycast <x1 y1 z1> <x2 y2 z2> [collider|outline|visual] [none|source_only|any|water]");
                Vec3 from = new Vec3(Double.parseDouble(args.get(0)), Double.parseDouble(args.get(1)),
                        Double.parseDouble(args.get(2)));
                Vec3 to = new Vec3(Double.parseDouble(args.get(3)), Double.parseDouble(args.get(4)),
                        Double.parseDouble(args.get(5)));
                ClipContext.Block shape = ClipContext.Block.COLLIDER;
                if (args.size() > 6) {
                    switch (args.get(6).toLowerCase()) {
                        case "collider" -> shape = ClipContext.Block.COLLIDER;
                        case "outline" -> shape = ClipContext.Block.OUTLINE;
                        case "visual" -> shape = ClipContext.Block.VISUAL;
                        default -> {
                            return ActionResult.failed("unknown raycast shape: " + args.get(6)
                                    + " (use collider|outline|visual)");
                        }
                    }
                }
                ClipContext.Fluid fluid = ClipContext.Fluid.NONE;
                if (args.size() > 7) {
                    switch (args.get(7).toLowerCase()) {
                        case "none" -> fluid = ClipContext.Fluid.NONE;
                        case "source_only" -> fluid = ClipContext.Fluid.SOURCE_ONLY;
                        case "any" -> fluid = ClipContext.Fluid.ANY;
                        case "water" -> fluid = ClipContext.Fluid.WATER;
                        default -> {
                            return ActionResult.failed("unknown raycast fluid: " + args.get(7)
                                    + " (use none|source_only|any|water)");
                        }
                    }
                }
                ServerPlayer player = controller.player();
                BlockHitResult hit = player.serverLevel().clip(new ClipContext(from, to, shape, fluid, player));
                if (hit.getType() == HitResult.Type.BLOCK) {
                    var state = player.serverLevel().getBlockState(hit.getBlockPos());
                    String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("type", "block");
                    data.put("block", blockId);
                    data.put("pos", hit.getBlockPos().toShortString());
                    data.put("face", hit.getDirection().getName());
                    return ActionResult.success("hit block " + blockId + " at " + hit.getBlockPos().toShortString()
                            + " face=" + hit.getDirection().getName(), data);
                }
                return ActionResult.success("miss", Map.of("type", "miss"));
            }
            case "jump": {
                return controller.keys().tap(com.lisheng.exfakeplayer.api.FakeKey.JUMP);
            }
            case "wakeup": {
                return actions.wakeUp();
            }
            case "packets": {
                String sub = args.isEmpty() ? "status" : args.get(0).toLowerCase();
                if (sub.equals("clear")) {
                    controller.client().clearPacketLog();
                    return ActionResult.success("cleared packet log");
                }
                if (sub.equals("status")) {
                    var client = controller.client();
                    return ActionResult.success("packets=" + client.receivedPackets()
                            + " types=" + client.packetTypeCounts().size()
                            + " notes=" + client.packetNotes().size());
                }
                return ActionResult.failed("usage: packets clear | packets status");
            }
            case "look": {
                require(args, 2, "look <yaw> <pitch>");
                return actions.look(Float.parseFloat(args.get(0)), Float.parseFloat(args.get(1)));
            }
            case "lookat": {
                if (args.size() >= 2 && args.get(0).equalsIgnoreCase("entity")) {
                    return actions.lookAtEntity(args.get(1), args.size() > 2 ? args.get(2) : "eyes");
                }
                require(args, 3, "lookat <x> <y> <z> | lookat entity <selector> [eyes|feet|closest]");
                return actions.lookAt(new net.minecraft.world.phys.Vec3(
                        Double.parseDouble(args.get(0)), Double.parseDouble(args.get(1)), Double.parseDouble(args.get(2))));
            }
            case "move":
            case "teleport": {
                require(args, 3, "move <x> <y> <z>");
                return actions.teleport(Double.parseDouble(args.get(0)),
                        Double.parseDouble(args.get(1)), Double.parseDouble(args.get(2)));
            }
            case "goto": {
                require(args, 3, "goto <x> <y> <z> [tol <d>] [timeout <ticks>]");
                double x = Double.parseDouble(args.get(0));
                double y = Double.parseDouble(args.get(1));
                double z = Double.parseDouble(args.get(2));
                double tol = 0.8D;
                int timeout = 600;
                for (int i = 3; i < args.size(); i++) {
                    String token = args.get(i).toLowerCase();
                    if (token.equals("tol") && i + 1 < args.size()) {
                        tol = Double.parseDouble(args.get(++i));
                    } else if (token.equals("timeout") && i + 1 < args.size()) {
                        timeout = Integer.parseInt(args.get(++i));
                    } else {
                        try {
                            tol = Double.parseDouble(token);
                        } catch (NumberFormatException e) {
                            return ActionResult.failed("unknown goto option: " + args.get(i) + " (use tol <d> | timeout <ticks>)");
                        }
                    }
                }
                if (!(tol > 0.0D)) {
                    return ActionResult.failed("tol must be > 0");
                }
                return actions.navigation().startGoto(new Vec3(x, y, z), tol, timeout, completion);
            }
            case "follow": {
                require(args, 1, "follow <selector> [distance] [timeout <ticks>]");
                double distance = 2.0D;
                int timeout = 600;
                for (int i = 1; i < args.size(); i++) {
                    String token = args.get(i).toLowerCase();
                    if (token.equals("timeout") && i + 1 < args.size()) {
                        timeout = Integer.parseInt(args.get(++i));
                    } else {
                        try {
                            distance = Double.parseDouble(token);
                        } catch (NumberFormatException e) {
                            return ActionResult.failed("unknown follow option: " + args.get(i) + " (use [distance] [timeout <ticks>])");
                        }
                    }
                }
                return actions.navigation().startFollow(args.get(0), distance, timeout, completion);
            }
            case "collect": {
                require(args, 1, "collect <itemId|nearest> [radius] [timeout <ticks>]");
                double radius = 8.0D;
                int timeout = 600;
                for (int i = 1; i < args.size(); i++) {
                    String token = args.get(i).toLowerCase();
                    if (token.equals("timeout") && i + 1 < args.size()) {
                        timeout = Integer.parseInt(args.get(++i));
                    } else {
                        try {
                            radius = Double.parseDouble(token);
                        } catch (NumberFormatException e) {
                            return ActionResult.failed("unknown collect option: " + args.get(i) + " (use [radius] [timeout <ticks>])");
                        }
                    }
                }
                return actions.navigation().startCollect(args.get(0), radius, timeout, completion);
            }
            case "mine": {
                BlockPos pos = args.size() >= 3 ? parsePos(args, 0) : null;
                return actions.mine(pos, completion);
            }
            case "place":
            case "useon": {
                require(args, 3, "useon <x> <y> <z> [face]");
                BlockPos pos = parsePos(args, 0);
                Direction face = args.size() > 3 ? parseDirection(args.get(3)) : null;
                return actions.useOn(pos, face);
            }
            case "use": {
                if (args.isEmpty()) {
                    return actions.useRaycast();
                }
                int ticks = Integer.parseInt(args.get(0));
                return actions.useHold(ticks, completion);
            }
            case "attack": {
                Entity target = args.isEmpty() ? null : findEntity(controller.player(), args.get(0), 16);
                if (!args.isEmpty() && target == null) {
                    return ActionResult.failed("entity not found: " + args.get(0));
                }
                return actions.attack(target);
            }
            case "interact": {
                Entity target = args.isEmpty() ? null : findEntity(controller.player(), args.get(0), 16);
                if (!args.isEmpty() && target == null) {
                    return ActionResult.failed("entity not found: " + args.get(0));
                }
                return actions.interact(target);
            }
            case "interactat": {
                // interactat [entity|nearest] [rx ry rz]（相对实体位置；默认实体中心）
                Entity target = args.isEmpty() ? null : findEntity(controller.player(), args.get(0), 16);
                if (!args.isEmpty() && target == null) {
                    return ActionResult.failed("entity not found: " + args.get(0));
                }
                net.minecraft.world.phys.Vec3 point = null;
                if (args.size() >= 4) {
                    Entity resolved = target != null ? target : null;
                    if (resolved == null) {
                        return ActionResult.failed("usage: interactat <entity|nearest> <rx> <ry> <rz>");
                    }
                    point = resolved.position().add(
                            Double.parseDouble(args.get(1)),
                            Double.parseDouble(args.get(2)),
                            Double.parseDouble(args.get(3)));
                }
                return actions.interactAt(target, point);
            }
            case "slot": {
                require(args, 1, "slot <0-8>");
                return actions.selectSlot(Integer.parseInt(args.get(0)));
            }
            case "drop": {
                // drop | drop all | drop mainhand [all] | drop offhand [all] | drop slot:<0-40> [all]
                boolean all = false;
                String target = "mainhand";
                for (String arg : args) {
                    String lower = arg.toLowerCase();
                    if (lower.equals("all")) {
                        all = true;
                    } else if (lower.equals("one")) {
                        all = false;
                    } else if (lower.equals("mainhand") || lower.equals("hand") || lower.equals("selected")) {
                        target = "mainhand";
                    } else if (lower.equals("offhand") || lower.equals("slot:offhand")) {
                        target = "offhand";
                    } else if (lower.startsWith("slot:") || lower.chars().allMatch(Character::isDigit)) {
                        target = lower;
                    } else {
                        return ActionResult.failed("usage: drop [mainhand|offhand|slot:<0-40>] [all]");
                    }
                }
                return actions.drop(target, all);
            }
            case "swap":
            case "swapoffhand":
                return actions.swapOffhand();
            case "swing":
                return actions.swing();
            case "chat":
            case "say": {
                if (args.isEmpty()) {
                    return ActionResult.failed("usage: chat <message>");
                }
                return actions.chat(String.join(" ", args));
            }
            case "cmd":
            case "command": {
                if (args.isEmpty()) {
                    return ActionResult.failed("usage: cmd <command>");
                }
                return actions.command(String.join(" ", args));
            }
            case "openmenu":
            case "openinv": {
                String kind = args.isEmpty() ? "inventory" : args.get(0).toLowerCase();
                if (kind.startsWith("inv")) {
                    return actions.gui().openInventory();
                }
                if (kind.startsWith("craft")) {
                    return actions.gui().openCrafting();
                }
                return ActionResult.failed("unknown menu: " + kind);
            }
            case "openblock": {
                require(args, 3, "openblock <x> <y> <z>");
                return actions.gui().openBlock(parsePos(args, 0));
            }
            case "recipe": {
                require(args, 1, "recipe <recipeId> [shift]");
                boolean shift = args.size() > 1 && Boolean.parseBoolean(args.get(1));
                return actions.gui().recipe(args.get(0), shift);
            }
            case "click": {
                require(args, 1, "click <slot|find:item|-999> [mode]");
                String mode = args.size() > 1 ? args.get(1) : "left";
                return actions.gui().click(args.get(0), mode);
            }
            case "drag": {
                require(args, 1, "drag <slots e.g. 1,2,3 or 1-9> [left|right|middle]");
                String mode = args.size() > 1 ? args.get(1) : "left";
                return actions.gui().drag(args.get(0), mode);
            }
            case "find": {
                require(args, 1, "find <itemId>");
                return actions.gui().find(args.get(0));
            }
            case "close":
                return actions.gui().close();
            case "button": {
                require(args, 1, "button <buttonId>");
                return actions.menuButton(Integer.parseInt(args.get(0)));
            }
            case "pdset": {
                require(args, 2, "pdset <key> <int|long|double|string|bool>");
                return actions.setPersistent(args.get(0),
                        String.join(" ", args.subList(1, args.size())));
            }
            case "pdget": {
                require(args, 1, "pdget <key>");
                return actions.getPersistent(args.get(0));
            }
            case "useair": {
                int times = args.isEmpty() ? 1 : Integer.parseInt(args.get(0));
                return actions.useAir(times);
            }
            case "sneak": {
                require(args, 1, "sneak <on|off|toggle>");
                return actions.sneak(args.get(0));
            }
            case "blockdata": {
                require(args, 5, "blockdata merge <x> <y> <z> <snbt>");
                if (!args.get(0).equalsIgnoreCase("merge")) {
                    return ActionResult.failed("usage: blockdata merge <x> <y> <z> <snbt>");
                }
                BlockPos blockPos = new BlockPos(Integer.parseInt(args.get(1)),
                        Integer.parseInt(args.get(2)), Integer.parseInt(args.get(3)));
                return actions.blockDataMerge(blockPos, String.join(" ", args.subList(4, args.size())));
            }
            case "containerset": {
                if (args.size() < 3) {
                    return ActionResult.failed("usage: containerset <x> <y> <z> <slot> <item> [count] [snbt]"
                            + " | containerset <x,y,z> <slot> <item> [count] [snbt]");
                }
                BlockPos containerPos;
                int index;
                if (args.get(0).contains(",")) {
                    String[] parts = args.get(0).split(",");
                    if (parts.length != 3) {
                        return ActionResult.failed("invalid position '" + args.get(0) + "' (use x,y,z)");
                    }
                    containerPos = new BlockPos(Integer.parseInt(parts[0].trim()),
                            Integer.parseInt(parts[1].trim()), Integer.parseInt(parts[2].trim()));
                    index = 1;
                } else {
                    if (args.size() < 5) {
                        return ActionResult.failed("usage: containerset <x> <y> <z> <slot> <item> [count] [snbt]");
                    }
                    containerPos = new BlockPos(Integer.parseInt(args.get(0)),
                            Integer.parseInt(args.get(1)), Integer.parseInt(args.get(2)));
                    index = 3;
                }
                int containerSlot = Integer.parseInt(args.get(index));
                String itemId = args.get(index + 1);
                int count = 1;
                String snbt = null;
                int cursor = index + 2;
                if (cursor < args.size()) {
                    try {
                        count = Integer.parseInt(args.get(cursor));
                        cursor++;
                    } catch (NumberFormatException ignored) {
                    }
                    if (cursor < args.size()) {
                        snbt = String.join(" ", args.subList(cursor, args.size()));
                    }
                }
                return actions.containerSet(containerPos, containerSlot, itemId, count, snbt);
            }
            case "cooldown": {
                require(args, 1, "cooldown clear [itemId|all]");
                if (!args.get(0).equalsIgnoreCase("clear")) {
                    return ActionResult.failed("usage: cooldown clear [itemId|all]");
                }
                return actions.clearCooldown(args.size() > 1 ? args.get(1) : null);
            }
            case "random": {
                require(args, 2, "random seed <long> | random next <double>");
                var level = controller.player().serverLevel();
                if (args.get(0).equalsIgnoreCase("seed")) {
                    return RandomControl.seed(level, Long.parseLong(args.get(1)));
                }
                if (args.get(0).equalsIgnoreCase("next")) {
                    return RandomControl.nextDouble(level, Double.parseDouble(args.get(1)));
                }
                return ActionResult.failed("usage: random seed <long> | random next <double>");
            }
            case "net": {
                require(args, 1, "net delay <ticks> [jitter] | net reorder <on|off> | net clear | net status");
                switch (args.get(0).toLowerCase()) {
                    case "delay": {
                        require(args, 2, "net delay <ticks> [jitter]");
                        int delay = Integer.parseInt(args.get(1));
                        int jitter = args.size() > 2 ? Integer.parseInt(args.get(2)) : 0;
                        controller.client().setNetworkFault(delay, jitter);
                        return ActionResult.success("net delay=" + Math.max(0, delay)
                                + " jitter=" + Math.max(0, jitter));
                    }
                    case "reorder": {
                        require(args, 2, "net reorder <on|off>");
                        boolean on = args.get(1).equalsIgnoreCase("on")
                                || args.get(1).equalsIgnoreCase("true");
                        controller.client().setReorderPackets(on);
                        return ActionResult.success("net reorder=" + on);
                    }
                    case "clear": {
                        controller.client().clearNetworkFault();
                        return ActionResult.success("net fault cleared");
                    }
                    case "status":
                        return ActionResult.success("net delay=" + controller.client().packetDelayTicks()
                                + " jitter=" + controller.client().packetJitterTicks()
                                + " reorder=" + controller.client().reorderPackets()
                                + " pending=" + controller.client().pendingPackets());
                    default:
                        return ActionResult.failed("usage: net delay <ticks> [jitter]"
                                + " | net reorder <on|off> | net clear | net status");
                }
            }
            case "disconnect": {
                return controller.manager().remove(controller.name());
            }
            case "reconnect": {
                return actions.reconnect();
            }
            case "fixture": {
                require(args, 1, "fixture platform <radius> | fixture arena [radius] | fixture player | fixture playerdata");
                switch (args.get(0).toLowerCase()) {
                    case "platform": {
                        require(args, 2, "fixture platform <radius>");
                        return actions.fixtures().platform(Integer.parseInt(args.get(1)));
                    }
                    case "arena": {
                        int radius = args.size() > 1 ? Integer.parseInt(args.get(1)) : 8;
                        return actions.fixtures().arena(radius);
                    }
                    case "player":
                        return actions.fixtures().resetPlayer();
                    case "playerdata":
                        return actions.fixtures().resetPlayerData();
                    case "save": {
                        require(args, 8, "fixture save <name> <x1> <y1> <z1> <x2> <y2> <z2>");
                        return actions.fixtures().saveRegion(args.get(1), parsePos(args, 2), parsePos(args, 5));
                    }
                    case "paste": {
                        require(args, 2, "fixture paste <name> [at <x> <y> <z>]");
                        BlockPos at = null;
                        int offset = args.size() > 2 && args.get(2).equalsIgnoreCase("at") ? 3 : 2;
                        if (args.size() > offset) {
                            if (args.size() < offset + 3) {
                                return ActionResult.failed("usage: fixture paste <name> [at <x> <y> <z>]");
                            }
                            at = parsePos(args, offset);
                        }
                        return actions.fixtures().pasteRegion(args.get(1), at);
                    }
                    case "box": {
                        require(args, 7, "fixture box <x1> <y1> <z1> <x2> <y2> <z2> [blockId]");
                        return actions.fixtures().box(parsePos(args, 1), parsePos(args, 4),
                                args.size() > 7 ? args.get(7) : null);
                    }
                    case "clearitems": {
                        int radius = args.size() > 1 ? Integer.parseInt(args.get(1)) : 16;
                        return actions.fixtures().clearItems(radius);
                    }
                    case "playerstate": {
                        require(args, 3, "fixture playerstate save|restore <name>");
                        if (args.get(1).equalsIgnoreCase("save")) {
                            return actions.fixtures().savePlayerState(args.get(2));
                        }
                        if (args.get(1).equalsIgnoreCase("restore")) {
                            return actions.fixtures().restorePlayerState(args.get(2));
                        }
                        return ActionResult.failed("usage: fixture playerstate save|restore <name>");
                    }
                    default: {
                        var pluginFixture = com.lisheng.exfakeplayer.server.plugin.PluginManager
                                .fixture(args.get(0));
                        if (pluginFixture != null) {
                            return pluginFixture.apply(
                                    com.lisheng.exfakeplayer.server.plugin.PluginManager.contextFor(controller),
                                    args.subList(1, args.size()));
                        }
                        return ActionResult.failed("unknown fixture: " + args.get(0)
                                + " (use platform|arena|player|playerdata, or a registered plugin fixture)");
                    }
                }
            }
            case "cleanup": {
                require(args, 2, "cleanup entities tag:<tag> | cleanup blocks <x1> <y1> <z1> <x2> <y2> <z2>");
                if (args.get(0).equalsIgnoreCase("entities")) {
                    return actions.fixtures().cleanupEntities(args.get(1));
                }
                if (args.get(0).equalsIgnoreCase("blocks")) {
                    require(args, 7, "cleanup blocks <x1> <y1> <z1> <x2> <y2> <z2>");
                    BlockPos from = new BlockPos(Integer.parseInt(args.get(1)),
                            Integer.parseInt(args.get(2)), Integer.parseInt(args.get(3)));
                    BlockPos to = new BlockPos(Integer.parseInt(args.get(4)),
                            Integer.parseInt(args.get(5)), Integer.parseInt(args.get(6)));
                    return actions.fixtures().cleanupBlocks(from, to);
                }
                return ActionResult.failed("usage: cleanup entities tag:<tag> | cleanup blocks <x1> <y1> <z1> <x2> <y2> <z2>");
            }
            case "rename": {
                if (args.isEmpty()) {
                    return ActionResult.failed("usage: rename <text...>");
                }
                return actions.renameItem(String.join(" ", args));
            }
            case "editbook": {
                require(args, 2, "editbook <hotbarSlot> <page1> [page2...] (use | to separate pages in one line)");
                int slot = Integer.parseInt(args.get(0));
                List<String> pages = new ArrayList<>();
                for (int i = 1; i < args.size(); i++) {
                    String page = args.get(i);
                    if (page.contains("|")) {
                        for (String part : page.split("\\|", -1)) {
                            pages.add(part);
                        }
                    } else {
                        pages.add(page);
                    }
                }
                return actions.editBook(slot, pages, null);
            }
            case "sign": {
                require(args, 5, "sign <x> <y> <z> <front|back> <line1> [line2] [line3] [line4]");
                BlockPos pos = parsePos(args, 0);
                boolean front = !args.get(3).equalsIgnoreCase("back");
                List<String> lines = new ArrayList<>(args.subList(4, args.size()));
                return actions.editSign(pos, front, lines);
            }
            case "beacon": {
                String primary = args.size() > 0 ? args.get(0) : null;
                String secondary = args.size() > 1 ? args.get(1) : null;
                return actions.setBeacon(primary, secondary);
            }
            case "trade": {
                require(args, 1, "trade <index>");
                return actions.selectTrade(Integer.parseInt(args.get(0)));
            }
            case "pickitem": {
                require(args, 1, "pickitem <inventorySlot>");
                return actions.pickItem(Integer.parseInt(args.get(0)));
            }
            case "gamemode": {
                require(args, 1, "gamemode <survival|creative|adventure|spectator>");
                return actions.setGameMode(args.get(0));
            }
            case "creativegive": {
                require(args, 1, "creativegive <itemId> [count] [snbt...]");
                String item = args.get(0);
                int count = 1;
                int snbtIndex = 1;
                if (args.size() > 1) {
                    try {
                        count = Integer.parseInt(args.get(1));
                        snbtIndex = 2;
                    } catch (NumberFormatException ignored) {
                        // 第二个参数视为 SNBT 开头
                    }
                }
                String snbt = args.size() > snbtIndex
                        ? String.join(" ", args.subList(snbtIndex, args.size())) : null;
                return actions.creativeGive(item, count, snbt);
            }
            case "creativeset": {
                require(args, 2, "creativeset <slot 1-45> <itemId> [count] [snbt...]");
                int slot = Integer.parseInt(args.get(0));
                String item = args.get(1);
                int count = 1;
                int snbtIndex = 2;
                if (args.size() > 2) {
                    try {
                        count = Integer.parseInt(args.get(2));
                        snbtIndex = 3;
                    } catch (NumberFormatException ignored) {
                    }
                }
                String snbt = args.size() > snbtIndex
                        ? String.join(" ", args.subList(snbtIndex, args.size())) : null;
                return actions.creativeSetSlot(slot, item, count, snbt);
            }
            case "ride": {
                Entity target = args.isEmpty() ? null : findEntity(controller.player(), args.get(0), 16);
                if (!args.isEmpty() && target == null) {
                    return ActionResult.failed("entity not found: " + args.get(0));
                }
                return actions.vehicle().ride(target, completion);
            }
            case "dismount": {
                return actions.vehicle().dismount(completion);
            }
            case "vehiclemove": {
                require(args, 3, "vehiclemove <x> <y> <z>");
                return actions.vehicle().moveVehicleTo(Double.parseDouble(args.get(0)),
                        Double.parseDouble(args.get(1)), Double.parseDouble(args.get(2)));
            }
            case "paddle": {
                require(args, 2, "paddle <left> <right>");
                return actions.vehicle().paddle(Boolean.parseBoolean(args.get(0)),
                        Boolean.parseBoolean(args.get(1)));
            }
            case "render": {
                // render [target] [views|obj] [size] [front,left,...]
                String target = controller.name();
                String type = "views";
                int size = 512;
                List<String> rest = new ArrayList<>(args);
                if (!rest.isEmpty()) {
                    String first = rest.get(0);
                    boolean isType = first.equalsIgnoreCase("views") || first.equalsIgnoreCase("obj");
                    boolean isSize;
                    try {
                        Integer.parseInt(first);
                        isSize = true;
                    } catch (NumberFormatException e) {
                        isSize = false;
                    }
                    boolean looksLikeViews = first.contains(",");
                    if (!isType && !isSize && !looksLikeViews) {
                        target = rest.remove(0);
                    }
                }
                if (!rest.isEmpty()) {
                    String next = rest.get(0);
                    if (next.equalsIgnoreCase("views") || next.equalsIgnoreCase("obj")) {
                        type = rest.remove(0);
                    }
                }
                if (!rest.isEmpty()) {
                    try {
                        size = Integer.parseInt(rest.get(0));
                        rest.remove(0);
                    } catch (NumberFormatException ignored) {
                    }
                }
                String views = String.join(",", rest);
                java.util.function.Consumer<ActionResult> callback =
                        completion == null ? null : completion::onComplete;
                return com.lisheng.exfakeplayer.server.RenderRequests.request(
                        controller.server(), target, type, size, views, callback);
            }
            case "kill":
                return actions.kill();
            case "respawn":
                return actions.respawn();
            case "dump": {
                String kind = args.isEmpty() ? "full" : args.get(0);
                return controller.dump().dump(kind);
            }
            case "assert": {
                if (args.isEmpty()) {
                    return ActionResult.failed("usage: assert alive|dead|held <item>|inv <item> [count]|slot <i> <item>|menu <name>|health <op> <value>|pos <x> <y> <z> [tol]|block <x> <y> <z> <id>|cap <name>");
                }
                return com.lisheng.exfakeplayer.server.script.ScriptRunner.evalPlayerAssertStatic(controller, args);
            }
            case "op": {
                boolean enabled = args.isEmpty() || Boolean.parseBoolean(args.get(0));
                return actions.op(enabled);
            }
            default: {
                var pluginAction = com.lisheng.exfakeplayer.server.plugin.PluginManager.action(normalized);
                if (pluginAction != null) {
                    return pluginAction.execute(
                            com.lisheng.exfakeplayer.server.plugin.PluginManager.contextFor(controller),
                            args);
                }
                return ActionResult.failed("unknown action: " + action);
            }
        }
    }

    public static BlockPos parsePos(List<String> args, int offset) {
        return new BlockPos(Integer.parseInt(args.get(offset)), Integer.parseInt(args.get(offset + 1)),
                Integer.parseInt(args.get(offset + 2)));
    }

    @Nullable
    public static Direction parseDirection(String name) {
        for (Direction direction : Direction.values()) {
            if (direction.getName().equalsIgnoreCase(name) || direction.name().equalsIgnoreCase(name)) {
                return direction;
            }
        }
        return name.equalsIgnoreCase("up") ? Direction.UP
                : name.equalsIgnoreCase("down") ? Direction.DOWN
                : name.equalsIgnoreCase("north") ? Direction.NORTH
                : name.equalsIgnoreCase("south") ? Direction.SOUTH
                : name.equalsIgnoreCase("east") ? Direction.EAST
                : name.equalsIgnoreCase("west") ? Direction.WEST : null;
    }

    @Nullable
    public static Entity findEntity(ServerPlayer player, String token, double radius) {
        AABB area = player.getBoundingBox().inflate(radius);
        List<Entity> candidates = player.level().getEntities(player, area);
        List<Entity> matched = new ArrayList<>();
        String lower = token.toLowerCase();
        for (Entity entity : candidates) {
            if (entity == player) {
                continue;
            }
            if (lower.equals("nearest")) {
                if (entity instanceof LivingEntity) {
                    matched.add(entity);
                }
                continue;
            }
            String uuid = entity.getStringUUID();
            String name = entity.getName().getString();
            String type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            if (lower.equalsIgnoreCase(uuid) || lower.equalsIgnoreCase(name) || lower.equalsIgnoreCase(type)) {
                matched.add(entity);
            }
        }
        return matched.stream()
                .min(Comparator.comparingDouble(entity -> entity.distanceToSqr(player)))
                .orElse(null);
    }

    private static void require(List<String> args, int count, String usage) {
        if (args.size() < count) {
            throw new IllegalArgumentException("usage: " + usage);
        }
    }
}
