package com.lisheng.exfakeplayer.server.script;

import com.google.gson.JsonObject;
import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.lisheng.exfakeplayer.server.FakePlayerManager;
import com.lisheng.exfakeplayer.server.action.ActionDispatcher;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 单个脚本的运行实例。每 tick 推进一步；需要多 tick 的动作通过调度器回调恢复。
 *
 * 支持变量（set/calc/capture）、${var} 替换（含 ${tick} 与 ${rand:min:max}）、
 * 循环变量（loop N as i）、条件等待（waituntil ...）。
 */
public final class ScriptRunner {

    public enum State {
        RUNNING,
        COMPLETED,
        FAILED,
        STOPPED,
        TIMEOUT
    }

    private final ScriptManager manager;
    private final String runId;
    private final String scriptName;
    private final List<ScriptParser.ScriptOp> ops;
    @Nullable
    private final CommandSourceStack initiator;
    private final boolean failFast;
    private final int maxTicks;
    private final long startTick;
    private final List<String> logLines = new ArrayList<>();
    private final Path logFile;
    private final Map<String, String> variables = new HashMap<>();
    private int pc;
    private int waitTicks;
    private boolean pending;
    private State state = State.RUNNING;
    private int successCount;
    private int failureCount;
    private String finishReason;
    private long endTick;
    @Nullable
    private List<String> waitUntilArgs;
    private int waitUntilDeadline;
    private int waitUntilLine;
    private String lastWaitMessage = "";

    ScriptRunner(ScriptManager manager, String runId, String scriptName, List<ScriptParser.ScriptOp> ops,
                 @Nullable CommandSourceStack initiator, boolean failFast, int maxTicks) {
        this.manager = manager;
        this.runId = runId;
        this.scriptName = scriptName;
        this.ops = ops;
        this.initiator = initiator;
        this.failFast = failFast;
        this.maxTicks = maxTicks;
        this.startTick = manager.server().getTickCount();
        this.logFile = Path.of(manager.resultsDirectory().toString(), runId + ".log");
    }

    public String runId() {
        return runId;
    }

    public String scriptName() {
        return scriptName;
    }

    public State state() {
        return state;
    }

    public boolean isRunning() {
        return state == State.RUNNING;
    }

    public int successCount() {
        return successCount;
    }

    public int failureCount() {
        return failureCount;
    }

    public String finishReason() {
        return finishReason;
    }

    public Path logFile() {
        return logFile;
    }

    public List<String> logLines() {
        return logLines;
    }

    Map<String, String> variables() {
        return variables;
    }

    void tick() {
        if (this.state != State.RUNNING || this.pending) {
            return;
        }
        MinecraftServer server = this.manager.server();
        if (server.getTickCount() - this.startTick > this.maxTicks) {
            this.finish(State.TIMEOUT, "script timed out after " + this.maxTicks + " ticks");
            return;
        }
        if (this.waitUntilArgs != null) {
            if (server.getTickCount() > this.waitUntilDeadline) {
                this.recordFailure("waitUntil timed out at line " + this.waitUntilLine
                        + ": " + String.join(" ", this.waitUntilArgs)
                        + (this.lastWaitMessage.isEmpty() ? "" : " (last: " + this.lastWaitMessage + ")"));
                this.finish(State.FAILED, "waitUntil timed out at line " + this.waitUntilLine);
                return;
            }
            ActionResult condition = this.evaluateWaitUntil(this.waitUntilArgs);
            if (!condition.isSuccess()) {
                this.lastWaitMessage = condition.message();
                return;
            }
            this.logLine("waitUntil satisfied (line " + this.waitUntilLine + "): " + condition.message());
            this.waitUntilArgs = null;
        }
        int executed = 0;
        while (this.state == State.RUNNING && !this.pending && this.waitUntilArgs == null && executed < 200) {
            if (this.waitTicks > 0) {
                this.waitTicks--;
                return;
            }
            if (this.pc >= this.ops.size()) {
                this.finish(State.COMPLETED, "script completed");
                return;
            }
            ScriptParser.ScriptOp op = this.ops.get(this.pc++);
            executed++;
            try {
                this.execute(op);
            } catch (Throwable t) {
                this.recordFailure("line " + op.line() + ": " + t.getMessage());
                if (this.failFast) {
                    this.finish(State.FAILED, "line " + op.line() + " threw " + t.getMessage());
                    return;
                }
            }
        }
    }

    private void execute(ScriptParser.ScriptOp op) {
        List<String> args = this.substituteArgs(op.args());
        switch (op.type()) {
            case WAIT: {
                int ticks = Integer.parseInt(args.get(0));
                this.waitTicks = Math.max(1, ticks);
                this.logLine("wait " + ticks);
                return;
            }
            case SAY: {
                String text = String.join(" ", args);
                this.manager.server().getPlayerList().broadcastSystemMessage(
                        Component.literal("[script:" + this.scriptName + "] " + text).withStyle(ChatFormatting.AQUA), false);
                this.logLine("say " + text);
                return;
            }
            case LOG: {
                String text = String.join(" ", args);
                this.logLine("log " + text);
                ExFakePlayerMod.LOGGER.info("[script:{}] {}", this.scriptName, text);
                return;
            }
            case STOP: {
                this.finish(State.STOPPED, "stopped by script");
                return;
            }
            case SERVER_CMD: {
                String command = String.join(" ", args);
                try {
                    int result = this.manager.server().getCommands().performPrefixedCommand(
                            this.manager.server().createCommandSourceStack(), command);
                    this.logLine("server cmd '" + command + "' -> " + result);
                } catch (Throwable t) {
                    this.recordFailure("line " + op.line() + ": server command failed: " + t);
                }
                return;
            }
            case SPAWN: {
                this.handleSpawn(op, args);
                return;
            }
            case DESPAWN: {
                String name = args.get(0);
                FakePlayerController existing = FakePlayerManager.get(this.manager.server()).get(name);
                if (existing == null) {
                    this.logLine("despawn " + name + ": not present");
                    return;
                }
                this.handleResult(op, "despawn " + name,
                        FakePlayerManager.get(this.manager.server()).remove(name));
                return;
            }
            case SET: {
                String name = args.get(0);
                String value = String.join(" ", args.subList(1, args.size()));
                this.variables.put(name, value);
                this.logLine("set " + name + " = " + value);
                return;
            }
            case CALC: {
                String name = args.get(0);
                String expression = String.join(" ", args.subList(1, args.size()));
                double value = ExpressionParser.evaluate(expression);
                String formatted = formatNumber(value);
                this.variables.put(name, formatted);
                this.logLine("calc " + name + " = " + formatted + "  (" + expression + ")");
                return;
            }
            case CAPTURE: {
                this.handleResult(op, "capture " + args.get(0), this.capture(args));
                return;
            }
            case WAIT_UNTIL: {
                this.startWaitUntil(op, args);
                return;
            }
            case ASSERT_SERVER: {
                ActionResult result = this.evalServerAssert(args);
                this.handleResult(op, "assert " + String.join(" ", args), result);
                return;
            }
            case PLAYER: {
                this.handlePlayerOp(op, args);
                return;
            }
            default:
                this.recordFailure("unknown op " + op.type());
        }
    }

    // ------------------------------------------------------------------
    // 变量与替换
    // ------------------------------------------------------------------

    private List<String> substituteArgs(List<String> args) {
        boolean needs = false;
        for (String arg : args) {
            if (arg.contains("${")) {
                needs = true;
                break;
            }
        }
        if (!needs) {
            return args;
        }
        List<String> out = new ArrayList<>(args.size());
        for (String arg : args) {
            out.add(this.substitute(arg));
        }
        return out;
    }

    private String substitute(String text) {
        int first = text.indexOf("${");
        if (first < 0) {
            return text;
        }
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            int start = text.indexOf("${", i);
            if (start < 0) {
                sb.append(text, i, text.length());
                break;
            }
            sb.append(text, i, start);
            int end = text.indexOf('}', start + 2);
            if (end < 0) {
                throw new IllegalArgumentException("unclosed ${ in '" + text + "'");
            }
            sb.append(this.resolveVariable(text.substring(start + 2, end)));
            i = end + 1;
        }
        return sb.toString();
    }

    private String resolveVariable(String expr) {
        if (expr.equals("tick")) {
            return Long.toString(this.manager.server().getTickCount());
        }
        if (expr.startsWith("rand:")) {
            String[] parts = expr.substring(5).split(":", 2);
            if (parts.length == 2) {
                try {
                    int min = Integer.parseInt(parts[0]);
                    int max = Integer.parseInt(parts[1]);
                    if (max >= min) {
                        return Integer.toString(java.util.concurrent.ThreadLocalRandom.current().nextInt(min, max + 1));
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            throw new IllegalArgumentException("invalid random expression: ${" + expr + "} (use ${rand:min:max})");
        }
        String value = this.variables.get(expr);
        if (value == null) {
            throw new IllegalArgumentException("undefined variable: ${" + expr + "}");
        }
        return value;
    }

    private static String formatNumber(double value) {
        if (Math.abs(value - Math.rint(value)) < 1e-9D) {
            return Long.toString((long) Math.rint(value));
        }
        return String.format(Locale.ROOT, "%.3f", value);
    }

    // ------------------------------------------------------------------
    // 条件等待
    // ------------------------------------------------------------------

    private void startWaitUntil(ScriptParser.ScriptOp op, List<String> args) {
        int timeout = 600;
        List<String> condition = args;
        for (int i = 0; i < args.size(); i++) {
            if (args.get(i).equalsIgnoreCase("timeout") && i + 1 < args.size()) {
                timeout = Integer.parseInt(args.get(i + 1));
                condition = new ArrayList<>(args.subList(0, i));
                break;
            }
        }
        if (condition.isEmpty()) {
            throw new IllegalArgumentException("waituntil: missing condition");
        }
        this.waitUntilArgs = new ArrayList<>(condition);
        this.waitUntilLine = op.line();
        this.waitUntilDeadline = this.manager.server().getTickCount() + Math.max(1, timeout);
        this.lastWaitMessage = "";
        this.logLine("waitUntil start (line " + op.line() + "): " + String.join(" ", condition)
                + " timeout=" + timeout + "t");
    }

    private ActionResult evaluateWaitUntil(List<String> args) {
        if (args.get(0).equalsIgnoreCase("block")) {
            return this.evalServerAssert(args);
        }
        String playerName = args.get(0);
        FakePlayerController controller = FakePlayerManager.get(this.manager.server()).get(playerName);
        if (controller == null) {
            return ActionResult.failed("no fake player '" + playerName + "'");
        }
        if (args.size() < 2) {
            return ActionResult.failed("missing waituntil condition for " + playerName);
        }
        return evalPlayerAssertStatic(controller, args.subList(1, args.size()));
    }

    // ------------------------------------------------------------------
    // spawn / 玩家动作
    // ------------------------------------------------------------------

    private void handleSpawn(ScriptParser.ScriptOp op, List<String> args) {
        String name = args.get(0);
        Vec3 pos;
        ServerLevel level;
        float yaw = 0;
        float pitch = 0;
        if (args.size() >= 5) {
            pos = new Vec3(Double.parseDouble(args.get(2)), Double.parseDouble(args.get(3)),
                    Double.parseDouble(args.get(4)));
            level = this.initiator != null ? this.initiator.getLevel() : this.manager.server().overworld();
            if (args.size() >= 6) {
                yaw = Float.parseFloat(args.get(5));
            }
        } else if (this.initiator != null) {
            pos = this.initiator.getPosition();
            level = this.initiator.getLevel();
            yaw = this.initiator.getRotation().y;
            pitch = this.initiator.getRotation().x;
        } else {
            pos = Vec3.atBottomCenterOf(this.manager.server().overworld().getSharedSpawnPos());
            level = this.manager.server().overworld();
        }
        ActionResult result = FakePlayerManager.get(this.manager.server()).spawn(name, level, pos, yaw, pitch, null);
        this.handleResult(op, "spawn " + name, result);
    }

    private void handlePlayerOp(ScriptParser.ScriptOp op, List<String> args) {
        String playerName = args.get(0);
        String action = args.get(1);
        List<String> actionArgs = args.size() > 2 ? args.subList(2, args.size()) : List.of();
        FakePlayerController controller = FakePlayerManager.get(this.manager.server()).get(playerName);
        if (controller == null) {
            this.recordFailure("line " + op.line() + ": no fake player '" + playerName + "'");
            if (this.failFast) {
                this.finish(State.FAILED, "missing player " + playerName);
            }
            return;
        }
        if (action.equalsIgnoreCase("assert")) {
            ActionResult result = this.evalPlayerAssert(controller, actionArgs);
            this.handleResult(op, playerName + " assert " + String.join(" ", actionArgs), result);
            return;
        }
        this.pending = true;
        boolean[] completedSync = {false};
        ActionResult result = ActionDispatcher.execute(controller, action, actionArgs, completed -> {
            completedSync[0] = true;
            this.pending = false;
            this.handleResult(op, playerName + " " + action + " " + String.join(" ", actionArgs), completed);
        });
        if (completedSync[0]) {
            // 回调已经同步执行并记录结果，避免重复
            return;
        }
        if (result.isStarted()) {
            this.logLine("line " + op.line() + ": " + playerName + " " + action + " started");
            return;
        }
        this.pending = false;
        this.handleResult(op, playerName + " " + action + " " + String.join(" ", actionArgs), result);
    }

    private void handleResult(ScriptParser.ScriptOp op, String description, ActionResult result) {
        if (result.isFailed()) {
            this.recordFailure("line " + op.line() + " [" + description + "] FAILED: " + result.message());
            if (this.failFast) {
                this.finish(State.FAILED, "line " + op.line() + " failed: " + result.message());
            }
        } else if (result.status() == ActionResult.Status.CANCELLED) {
            this.logLine("line " + op.line() + " [" + description + "] CANCELLED: " + result.message());
            this.finish(State.STOPPED, "cancelled at line " + op.line());
        } else {
            this.successCount++;
            this.logLine("line " + op.line() + " [" + description + "] OK: " + result.message());
        }
    }

    private void recordFailure(String message) {
        this.failureCount++;
        this.logLine("ERROR: " + message);
        ExFakePlayerMod.LOGGER.warn("[script:{}] {}", this.scriptName, message);
    }

    // ------------------------------------------------------------------
    // 断言
    // ------------------------------------------------------------------

    private ActionResult evalServerAssert(List<String> args) {
        if (args.isEmpty()) {
            return ActionResult.failed("usage: assert block <x> <y> <z> <blockId> | assert var <name> <expected>");
        }
        ServerLevel level = this.initiator != null ? this.initiator.getLevel() : this.manager.server().overworld();
        switch (args.get(0).toLowerCase(Locale.ROOT)) {
            case "block": {
                if (args.size() < 5) {
                    return ActionResult.failed("usage: assert block <x> <y> <z> <blockId>");
                }
                BlockPos pos = new BlockPos(Integer.parseInt(args.get(1)), Integer.parseInt(args.get(2)),
                        Integer.parseInt(args.get(3)));
                String expected = args.get(4);
                String actual = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
                return expected.equals(actual)
                        ? ActionResult.success("block at " + pos.toShortString() + " is " + expected)
                        : ActionResult.failed("expected " + expected + " at " + pos.toShortString() + " but found " + actual);
            }
            case "var": {
                if (args.size() < 3) {
                    return ActionResult.failed("usage: assert var <name> <expected> | assert var <name> <op> <value>");
                }
                String actual = this.variables.get(args.get(1));
                if (actual == null) {
                    return ActionResult.failed("variable '" + args.get(1) + "' is not defined");
                }
                if (args.size() >= 4) {
                    double expected = Double.parseDouble(args.get(3));
                    double actualNum;
                    try {
                        actualNum = Double.parseDouble(actual);
                    } catch (NumberFormatException e) {
                        return ActionResult.failed("variable '" + args.get(1) + "' is not numeric: " + actual);
                    }
                    String op = args.get(2);
                    boolean ok = switch (op) {
                        case ">", "above" -> actualNum > expected;
                        case ">=" -> actualNum >= expected;
                        case "<", "below" -> actualNum < expected;
                        case "<=" -> actualNum <= expected;
                        case "=", "==" -> Math.abs(actualNum - expected) < 1e-6D;
                        default -> false;
                    };
                    return ok ? ActionResult.success("var " + args.get(1) + " is " + actual + " (" + op + " " + expected + ")")
                            : ActionResult.failed("var " + args.get(1) + " is " + actual + ", expected " + op + " " + expected);
                }
                String expected = args.get(2);
                boolean equal = actual.equals(expected);
                if (!equal) {
                    try {
                        equal = Math.abs(Double.parseDouble(actual) - Double.parseDouble(expected)) < 1e-6D;
                    } catch (NumberFormatException ignored) {
                    }
                }
                return equal ? ActionResult.success("var " + args.get(1) + " = " + actual)
                        : ActionResult.failed("var " + args.get(1) + " is '" + actual + "' instead of '" + expected + "'");
            }
            default:
                return ActionResult.failed("unknown server assert: " + args.get(0));
        }
    }

    private ActionResult evalPlayerAssert(FakePlayerController controller, List<String> args) {
        return evalPlayerAssertStatic(controller, args);
    }

    public static ActionResult evalPlayerAssertStatic(FakePlayerController controller, List<String> args) {
        if (args.isEmpty()) {
            return ActionResult.failed("usage: assert alive|dead|held <item>|inv <item> [count]|slot <i> <item>|menu <name>|health <op> <value>|pos <x> <y> <z> [tol]|block <x y z> <id>|cap <name>|riding [type]|notriding");
        }
        ServerPlayer player = controller.player();
        switch (args.get(0).toLowerCase(Locale.ROOT)) {
            case "alive":
                return player.isAlive() ? ActionResult.success("player is alive") : ActionResult.failed("player is dead");
            case "dead":
                return !player.isAlive() ? ActionResult.success("player is dead") : ActionResult.failed("player is alive");
            case "riding": {
                if (player.getRootVehicle() == player) {
                    return ActionResult.failed("not riding any vehicle");
                }
                String type = BuiltInRegistries.ENTITY_TYPE.getKey(player.getRootVehicle().getType()).toString();
                if (args.size() > 1 && !type.contains(args.get(1))) {
                    return ActionResult.failed("riding " + type + " instead of " + args.get(1));
                }
                return ActionResult.success("riding " + type);
            }
            case "notriding": {
                if (player.getRootVehicle() != player) {
                    String type = BuiltInRegistries.ENTITY_TYPE.getKey(player.getRootVehicle().getType()).toString();
                    return ActionResult.failed("riding " + type);
                }
                return ActionResult.success("not riding");
            }
            case "chat": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert chat <text...>");
                }
                String needle = String.join(" ", args.subList(1, args.size()));
                var log = controller.client().chatLog();
                int from = Math.max(0, log.size() - 50);
                for (int i = log.size() - 1; i >= from; i--) {
                    String text = log.get(i).text();
                    if (text.contains(needle)) {
                        return ActionResult.success("chat contains: " + needle + "  (line: " + text + ")");
                    }
                }
                StringBuilder recent = new StringBuilder();
                for (int i = Math.max(0, log.size() - 3); i < log.size(); i++) {
                    recent.append('[').append(log.get(i).text()).append("] ");
                }
                return ActionResult.failed("chat does not contain '" + needle + "' (recent: " + recent + ")");
            }
            case "menuslot": {
                if (args.size() < 3) {
                    return ActionResult.failed("usage: assert menuslot <index> <itemId>");
                }
                int index = Integer.parseInt(args.get(1));
                var menu = player.containerMenu;
                if (index < 0 || index >= menu.slots.size()) {
                    return ActionResult.failed("menu slot " + index + " out of range (0-" + (menu.slots.size() - 1) + ")");
                }
                ItemStack stack = menu.slots.get(index).getItem();
                String id = stack.isEmpty() ? "minecraft:air"
                        : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                return id.equals(args.get(2))
                        ? ActionResult.success("menu slot " + index + " is " + id)
                        : ActionResult.failed("menu slot " + index + " is " + id + " instead of " + args.get(2));
            }
            case "cursor": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert cursor <empty|itemId>");
                }
                ItemStack carried = player.containerMenu.getCarried();
                String id = carried.isEmpty() ? "empty"
                        : BuiltInRegistries.ITEM.getKey(carried.getItem()).toString();
                return id.equals(args.get(1))
                        ? ActionResult.success("cursor is " + id)
                        : ActionResult.failed("cursor is " + id + " instead of " + args.get(1));
            }
            case "held": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert held <itemId>");
                }
                String id = BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()).toString();
                return id.equals(args.get(1))
                        ? ActionResult.success("holding " + id)
                        : ActionResult.failed("holding " + id + " instead of " + args.get(1));
            }
            case "inv": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert inv <itemId> [minCount]");
                }
                int min = args.size() > 2 ? Integer.parseInt(args.get(2)) : 1;
                int total = 0;
                for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                    ItemStack stack = player.getInventory().getItem(i);
                    if (!stack.isEmpty()
                            && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(args.get(1))) {
                        total += stack.getCount();
                    }
                }
                return total >= min
                        ? ActionResult.success("inventory contains " + total + "x " + args.get(1))
                        : ActionResult.failed("inventory contains " + total + "x " + args.get(1) + ", expected >= " + min);
            }
            case "slot": {
                if (args.size() < 3) {
                    return ActionResult.failed("usage: assert slot <index> <itemId>");
                }
                int slot = Integer.parseInt(args.get(1));
                ItemStack stack = player.getInventory().getItem(slot);
                String id = stack.isEmpty() ? "minecraft:air"
                        : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                return id.equals(args.get(2))
                        ? ActionResult.success("slot " + slot + " is " + id)
                        : ActionResult.failed("slot " + slot + " is " + id + " instead of " + args.get(2));
            }
            case "menu": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert menu <name>");
                }
                String menu = player.containerMenu.getClass().getSimpleName();
                return menu.toLowerCase(Locale.ROOT).contains(args.get(1).toLowerCase(Locale.ROOT))
                        ? ActionResult.success("menu is " + menu)
                        : ActionResult.failed("menu is " + menu + " instead of " + args.get(1));
            }
            case "block": {
                if (args.size() < 5) {
                    return ActionResult.failed("usage: assert block <x> <y> <z> <blockId>");
                }
                BlockPos pos = new BlockPos(Integer.parseInt(args.get(1)), Integer.parseInt(args.get(2)),
                        Integer.parseInt(args.get(3)));
                String expected = args.get(4);
                String actual = BuiltInRegistries.BLOCK.getKey(player.serverLevel().getBlockState(pos).getBlock()).toString();
                return expected.equals(actual)
                        ? ActionResult.success("block at " + pos.toShortString() + " is " + expected)
                        : ActionResult.failed("expected " + expected + " at " + pos.toShortString() + " but found " + actual);
            }
            case "health": {
                if (args.size() < 3) {
                    return ActionResult.failed("usage: assert health <op> <value>");
                }
                float value = Float.parseFloat(args.get(2));
                float health = player.getHealth();
                boolean ok = switch (args.get(1)) {
                    case ">", "above" -> health > value;
                    case ">=" -> health >= value;
                    case "<", "below" -> health < value;
                    case "<=" -> health <= value;
                    case "=", "==" -> Math.abs(health - value) < 0.001F;
                    default -> false;
                };
                return ok ? ActionResult.success("health is " + health)
                        : ActionResult.failed("health is " + health + ", expected " + args.get(1) + " " + value);
            }
            case "pos": {
                if (args.size() < 4) {
                    return ActionResult.failed("usage: assert pos <x> <y> <z> [tolerance]");
                }
                double tx = Double.parseDouble(args.get(1));
                double ty = Double.parseDouble(args.get(2));
                double tz = Double.parseDouble(args.get(3));
                double tol = args.size() > 4 ? Double.parseDouble(args.get(4)) : 0.5D;
                double dist = Math.sqrt(player.distanceToSqr(tx, ty, tz));
                return dist <= tol ? ActionResult.success("at target position (dist=" + dist + ")")
                        : ActionResult.failed("distance to target is " + dist + " (tolerance " + tol + ")");
            }
            case "cap": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert cap <capabilityNameContains>");
                }
                var caps = controller.dump().dumpCapabilities(player);
                var present = caps.getAsJsonObject("present");
                for (String key : present.keySet()) {
                    if (key.toLowerCase(Locale.ROOT).contains(args.get(1).toLowerCase(Locale.ROOT))) {
                        return ActionResult.success("capability present: " + key);
                    }
                }
                return ActionResult.failed("no capability matching '" + args.get(1) + "'");
            }
            default:
                return ActionResult.failed("unknown assert: " + args.get(0));
        }
    }

    // ------------------------------------------------------------------
    // capture
    // ------------------------------------------------------------------

    private ActionResult capture(List<String> args) {
        String varName = args.get(0);
        String playerName = args.get(1);
        String field = args.get(2);
        FakePlayerController controller = FakePlayerManager.get(this.manager.server()).get(playerName);
        if (controller == null) {
            return ActionResult.failed("no fake player '" + playerName + "'");
        }
        ServerPlayer player = controller.player();
        String lower = field.toLowerCase(Locale.ROOT);
        String value;
        switch (lower) {
            case "x" -> value = formatNumber(player.getX());
            case "y" -> value = formatNumber(player.getY());
            case "z" -> value = formatNumber(player.getZ());
            case "yaw" -> value = formatNumber(player.getYRot());
            case "pitch" -> value = formatNumber(player.getXRot());
            case "health" -> value = formatNumber(player.getHealth());
            case "food" -> value = Integer.toString(player.getFoodData().getFoodLevel());
            case "xp" -> value = Integer.toString(player.experienceLevel);
            case "selectedslot" -> value = Integer.toString(player.getInventory().selected);
            case "vehicle" -> {
                var root = player.getRootVehicle();
                value = root == player ? "none"
                        : BuiltInRegistries.ENTITY_TYPE.getKey(root.getType()).toString();
            }
            default -> {
                if (lower.startsWith("cap:")) {
                    value = this.captureCapability(player, field.substring(4));
                } else if (lower.startsWith("pd:")) {
                    value = this.capturePersistentData(player, field.substring(3));
                } else if (lower.startsWith("slot:")) {
                    value = Integer.toString(findInventorySlot(player, field.substring(5)));
                } else if (lower.startsWith("count:")) {
                    value = Integer.toString(countInventoryItem(player, field.substring(6)));
                } else if (lower.startsWith("state:")) {
                    Object stateValue = controller.actions().snapshot().get(field.substring(6));
                    if (stateValue == null) {
                        return ActionResult.failed("unknown state key: " + field.substring(6));
                    }
                    value = String.valueOf(stateValue);
                } else {
                    return ActionResult.failed("unknown capture field: " + field);
                }
            }
        }
        this.variables.put(varName, value);
        this.logLine("capture " + varName + " = " + value + "  (" + playerName + "." + field + ")");
        return ActionResult.success("captured " + varName + " = " + value);
    }

    /**
     * capture cap:&lt;capabilityNameContains&gt;.&lt;field&gt;
     * 按名称包含查找玩家 capability 实现并读取 getter/字段。
     */
    private String captureCapability(ServerPlayer player, String spec) {
        int dot = Math.max(spec.lastIndexOf('.'), spec.lastIndexOf(':'));
        if (dot <= 0 || dot >= spec.length() - 1) {
            throw new IllegalArgumentException("usage: cap:<capabilityNameContains>.<field>");
        }
        String nameContains = spec.substring(0, dot);
        String fieldName = spec.substring(dot + 1);
        Object impl = com.lisheng.exfakeplayer.server.dump.CapabilityAccess.findImplementation(player, nameContains);
        if (impl == null) {
            throw new IllegalArgumentException("capability not found on player: " + nameContains
                    + " (registered: " + com.lisheng.exfakeplayer.server.dump.CapabilityAccess.names() + ")");
        }
        return com.lisheng.exfakeplayer.server.dump.CapabilityAccess.readValue(impl, fieldName);
    }

    /**
     * capture pd:&lt;key&gt;：读取玩家 persistentData（ForgeData）。
     */
    private String capturePersistentData(ServerPlayer player, String key) {
        net.minecraft.nbt.CompoundTag data = player.getPersistentData();
        net.minecraft.nbt.Tag tag = data.get(key);
        if (tag == null) {
            throw new IllegalArgumentException("persistentData key not found: " + key);
        }
        return switch (tag.getId()) {
            case net.minecraft.nbt.Tag.TAG_BYTE ->
                    Byte.toString(((net.minecraft.nbt.ByteTag) tag).getAsByte());
            case net.minecraft.nbt.Tag.TAG_SHORT ->
                    Short.toString(((net.minecraft.nbt.ShortTag) tag).getAsShort());
            case net.minecraft.nbt.Tag.TAG_INT ->
                    Integer.toString(((net.minecraft.nbt.IntTag) tag).getAsInt());
            case net.minecraft.nbt.Tag.TAG_LONG ->
                    Long.toString(((net.minecraft.nbt.LongTag) tag).getAsLong());
            case net.minecraft.nbt.Tag.TAG_FLOAT ->
                    formatNumber(((net.minecraft.nbt.FloatTag) tag).getAsFloat());
            case net.minecraft.nbt.Tag.TAG_DOUBLE ->
                    formatNumber(((net.minecraft.nbt.DoubleTag) tag).getAsDouble());
            case net.minecraft.nbt.Tag.TAG_STRING ->
                    ((net.minecraft.nbt.StringTag) tag).getAsString();
            default -> tag.toString();
        };
    }

    private static int findInventorySlot(ServerPlayer player, String itemId) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(itemId)) {
                return i;
            }
        }
        return -1;
    }

    private static int countInventoryItem(ServerPlayer player, String itemId) {
        int total = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(itemId)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    // ------------------------------------------------------------------
    // 表达式求值（+ - * / %、括号、一元正负）
    // ------------------------------------------------------------------

    private static final class ExpressionParser {
        private final String text;
        private int pos;

        private ExpressionParser(String text) {
            this.text = text;
        }

        static double evaluate(String text) {
            ExpressionParser parser = new ExpressionParser(text);
            double value = parser.parseExpression();
            parser.skipWhitespace();
            if (parser.pos < parser.text.length()) {
                throw new IllegalArgumentException("unexpected '"
                        + parser.text.charAt(parser.pos) + "' in expression: " + text);
            }
            return value;
        }

        private double parseExpression() {
            double value = this.parseTerm();
            while (true) {
                this.skipWhitespace();
                if (this.peek('+')) {
                    this.pos++;
                    value += this.parseTerm();
                } else if (this.peek('-')) {
                    this.pos++;
                    value -= this.parseTerm();
                } else {
                    return value;
                }
            }
        }

        private double parseTerm() {
            double value = this.parseFactor();
            while (true) {
                this.skipWhitespace();
                if (this.peek('*')) {
                    this.pos++;
                    value *= this.parseFactor();
                } else if (this.peek('/')) {
                    this.pos++;
                    value /= this.parseFactor();
                } else if (this.peek('%')) {
                    this.pos++;
                    value %= this.parseFactor();
                } else {
                    return value;
                }
            }
        }

        private double parseFactor() {
            this.skipWhitespace();
            if (this.peek('+')) {
                this.pos++;
                return this.parseFactor();
            }
            if (this.peek('-')) {
                this.pos++;
                return -this.parseFactor();
            }
            return this.parsePrimary();
        }

        private double parsePrimary() {
            this.skipWhitespace();
            if (this.peek('(')) {
                this.pos++;
                double value = this.parseExpression();
                this.skipWhitespace();
                if (!this.peek(')')) {
                    throw new IllegalArgumentException("missing ')' in expression: " + this.text);
                }
                this.pos++;
                return value;
            }
            int start = this.pos;
            while (this.pos < this.text.length()
                    && (Character.isDigit(this.text.charAt(this.pos)) || this.text.charAt(this.pos) == '.')) {
                this.pos++;
            }
            if (start == this.pos) {
                String rest = this.pos < this.text.length() ? this.text.substring(this.pos) : "<end>";
                throw new IllegalArgumentException("expected number at '" + rest + "' in expression: " + this.text);
            }
            return Double.parseDouble(this.text.substring(start, this.pos));
        }

        private boolean peek(char c) {
            return this.pos < this.text.length() && this.text.charAt(this.pos) == c;
        }

        private void skipWhitespace() {
            while (this.pos < this.text.length() && Character.isWhitespace(this.text.charAt(this.pos))) {
                this.pos++;
            }
        }
    }

    // ------------------------------------------------------------------
    // 结束/输出
    // ------------------------------------------------------------------

    public void requestStop() {
        if (this.state == State.RUNNING) {
            this.finish(State.STOPPED, "stopped by operator");
        }
    }

    private void finish(State finalState, String reason) {
        if (this.state != State.RUNNING) {
            return;
        }
        this.state = finalState;
        this.finishReason = reason;
        this.endTick = this.manager.server().getTickCount();
        this.logLine("STATE: " + finalState + " (" + reason + ") successes=" + this.successCount
                + " failures=" + this.failureCount);
        try {
            this.manager.writeLog(this.logFile, this.logLines);
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.error("Could not write script log", t);
        }
        if (this.initiator != null) {
            ChatFormatting color = switch (finalState) {
                case COMPLETED -> ChatFormatting.GREEN;
                case STOPPED -> ChatFormatting.YELLOW;
                default -> ChatFormatting.RED;
            };
            this.initiator.sendSystemMessage(Component.literal("[script] " + this.scriptName + " " + finalState
                    + ": " + reason + " (ok=" + this.successCount + ", fail=" + this.failureCount + ")")
                    .withStyle(color));
        }
        ExFakePlayerMod.LOGGER.info("[script:{}] {} - {} (ok={}, fail={})",
                this.scriptName, finalState, reason, this.successCount, this.failureCount);
        this.manager.onFinished(this);
    }

    private void logLine(String line) {
        this.logLines.add(line);
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("runId", runId);
        json.addProperty("script", scriptName);
        json.addProperty("state", state.name());
        json.addProperty("pc", pc);
        json.addProperty("totalOps", ops.size());
        json.addProperty("successes", successCount);
        json.addProperty("failures", failureCount);
        json.addProperty("reason", finishReason);
        json.addProperty("startTick", startTick);
        json.addProperty("endTick", endTick);
        json.addProperty("log", logFile.toString());
        return json;
    }
}
