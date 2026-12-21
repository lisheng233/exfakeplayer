package com.lisheng.exfakeplayer.server.script;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.lisheng.exfakeplayer.server.FakePlayerManager;
import com.lisheng.exfakeplayer.server.action.ActionDispatcher;
import com.lisheng.exfakeplayer.server.action.SpawnOptions;
import com.lisheng.exfakeplayer.server.action.WorldTriggers;
import com.lisheng.exfakeplayer.server.event.EventLog;
import com.lisheng.exfakeplayer.server.tick.TickControl;
import com.lisheng.exfakeplayer.util.ExFileUtils;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.InventoryCarrier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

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
        SKIPPED,
        TIMEOUT
    }

    private final ScriptManager manager;
    private final String runId;
    private final String scriptName;
    private final List<ScriptParser.ScriptOp> ops;
    private final Map<String, List<ScriptParser.ScriptOp>> branches;
    @Nullable
    private final CommandSourceStack initiator;
    private final boolean failFast;
    private final int maxTicks;
    private final long startTick;
    private final List<String> logLines = new ArrayList<>();
    private final Path logFile;
    private final Path jsonFile;
    private final Path xmlFile;
    private final List<CaseRecord> cases = new ArrayList<>();
    private final Map<String, String> variables = new HashMap<>();
    private final Map<String, String> forkedRuns = new HashMap<>();
    private int pc;
    private int waitTicks;
    private boolean pending;
    private State state = State.RUNNING;
    private int successCount;
    private int failureCount;
    private String finishReason;
    private long endTick;
    private long opStartedTick;
    @Nullable
    private List<String> waitUntilArgs;
    private int waitUntilDeadline;
    private int waitUntilLine;
    private int waitUntilStartedTick;
    private String lastWaitMessage = "";
    // fork / join 等待状态
    @Nullable
    private String joinRunId;
    private String joinLabel = "";
    private int joinLine;
    private long joinDeadline;
    private int joinStartedTick;
    // wait N fast：等待结束时恢复之前的 sprint 状态
    private boolean fastWaitActive;
    private boolean fastWaitPrevSprint;
    // 循环回跳计数（防止 while 死循环）
    private int backwardJumps;

    /**
     * 单个"用例"记录：每个断言/动作/capture 一条，供 JSON/JUnit 输出与 CI 定位。
     */
    private record CaseRecord(int index, int line, String type, String name, String status,
                              String message, long startTick, long endTick,
                              @Nullable Map<String, Object> data) {
    }

    ScriptRunner(ScriptManager manager, String runId, String scriptName, ScriptParser.ParsedScript parsed,
                 @Nullable CommandSourceStack initiator, boolean failFast, int maxTicks,
                 Map<String, String> initialVariables) {
        this.manager = manager;
        this.runId = runId;
        this.scriptName = scriptName;
        this.ops = new ArrayList<>(parsed.ops());
        this.branches = parsed.branches();
        this.initiator = initiator;
        this.failFast = failFast;
        this.maxTicks = maxTicks;
        this.variables.putAll(initialVariables);
        this.startTick = manager.server().getTickCount();
        Path results = manager.resultsDirectory();
        this.logFile = results.resolve(runId + ".log");
        this.jsonFile = results.resolve(runId + ".json");
        this.xmlFile = results.resolve(runId + ".xml");
        this.opStartedTick = this.startTick;
        // 立即写入 RUNNING 状态，避免 CI 因上一次同名 runId 的旧结果误判
        this.persistJson();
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

    @Nullable
    CommandSourceStack initiator() {
        return initiator;
    }

    boolean failFast() {
        return failFast;
    }

    int maxTicks() {
        return maxTicks;
    }

    Map<String, List<ScriptParser.ScriptOp>> branches() {
        return branches;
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
                this.recordFailure(this.waitUntilLine, "waituntil",
                        "waitUntil timed out at line " + this.waitUntilLine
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
            this.addCase(this.waitUntilStartedTick, this.waitUntilLine, "WAIT_UNTIL",
                    "waituntil " + String.join(" ", this.waitUntilArgs),
                    "OK", condition.message(), condition.data());
            this.waitUntilArgs = null;
        }
        if (this.joinRunId != null) {
            if (!this.pollJoin()) {
                return;
            }
        }
        int executed = 0;
        while (this.state == State.RUNNING && !this.pending && this.waitUntilArgs == null
                && this.joinRunId == null && executed < 200) {
            if (this.waitTicks > 0) {
                this.waitTicks--;
                if (this.waitTicks == 0 && this.fastWaitActive) {
                    this.finishFastWait();
                }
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
                this.recordFailure(op.line(), op.type().name(),
                        "line " + op.line() + ": " + t.getMessage());
                if (this.failFast) {
                    this.finish(State.FAILED, "line " + op.line() + " threw " + t.getMessage());
                    return;
                }
            }
        }
    }

    private void finishFastWait() {
        this.fastWaitActive = false;
        TickControl.setSprinting(this.fastWaitPrevSprint);
        this.logLine("fast wait finished (sprint=" + this.fastWaitPrevSprint + ")");
    }

    private void handleSnapshot(ScriptParser.ScriptOp op, List<String> args) {
        if (args.isEmpty()) {
            this.handleResult(op, "snapshot", ActionResult.failed("usage: snapshot save/clear/list"));
            return;
        }
        String sub = args.get(0).toLowerCase(Locale.ROOT);
        switch (sub) {
            case "save": {
                if (args.size() < 8) {
                    this.handleResult(op, "snapshot save", ActionResult.failed("usage: snapshot save <name> <x1 y1 z1> <x2 y2 z2>"));
                    return;
                }
                BlockPos a;
                BlockPos b;
                try {
                    a = parseBlockPos(args, 2);
                    b = parseBlockPos(args, 5);
                } catch (IllegalArgumentException e) {
                    this.handleResult(op, "snapshot save", ActionResult.failed(e.getMessage()));
                    return;
                }
                try {
                    int volume = SnapshotStore.save(this.manager.server(), this.observationLevel(), args.get(1), a, b);
                    this.handleResult(op, "snapshot save " + args.get(1),
                            ActionResult.success("saved snapshot '" + args.get(1) + "' (" + volume + " blocks)"));
                } catch (IllegalArgumentException e) {
                    this.handleResult(op, "snapshot save " + args.get(1), ActionResult.failed(e.getMessage()));
                }
                return;
            }
            case "clear": {
                if (args.size() < 2) {
                    this.handleResult(op, "snapshot clear", ActionResult.failed("usage: snapshot clear <name>"));
                    return;
                }
                boolean removed = SnapshotStore.clear(this.manager.server(), args.get(1));
                this.handleResult(op, "snapshot clear " + args.get(1),
                        removed ? ActionResult.success("cleared snapshot '" + args.get(1) + "'")
                                : ActionResult.failed("snapshot not found: " + args.get(1)));
                return;
            }
            case "list": {
                var names = SnapshotStore.names(this.manager.server());
                this.handleResult(op, "snapshot list",
                        ActionResult.success("snapshots: " + (names.isEmpty() ? "(none)" : names)));
                return;
            }
            default:
                this.handleResult(op, "snapshot", ActionResult.failed("usage: snapshot save <name> <x1 y1 z1> <x2 y2 z2> | snapshot clear <name> | snapshot list"));
        }
    }

    public static double averageMspt(MinecraftServer server) {
        long[] times = server.getTickTimesNanos();
        long sum = 0L;
        int n = 0;
        for (long t : times) {
            if (t > 0L) {
                sum += t;
                n++;
            }
        }
        return n == 0 ? 0.0D : (double) sum / n / 1_000_000.0D;
    }

    private static String availableProperties(BlockState state) {
        StringBuilder sb = new StringBuilder();
        for (Property<?> p : state.getProperties()) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(p.getName());
        }
        return sb.length() == 0 ? "(none)" : sb.toString();
    }

    private static net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> resolveAttribute(String text) {
        String id = text.contains(":") ? text : "minecraft:" + text;
        Identifier rl = Identifier.tryParse(id);
        if (rl == null) {
            return null;
        }
        if (!BuiltInRegistries.ATTRIBUTE.containsKey(rl)) {
            return null;
        }
        return BuiltInRegistries.ATTRIBUTE.wrapAsHolder(BuiltInRegistries.ATTRIBUTE.getValue(rl));
    }

    private static String inventorySnapshot(ServerPlayer player) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"selected\":").append(player.getInventory().getSelectedSlot()).append(",\"slots\":{");
        boolean first = true;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(i).append("\":\"")
                    .append(BuiltInRegistries.ITEM.getKey(stack.getItem()))
                    .append(" x").append(stack.getCount()).append("\"");
        }
        sb.append("}}");
        return sb.toString();
    }

    private void execute(ScriptParser.ScriptOp op) {
        this.opStartedTick = this.manager.server().getTickCount();
        List<String> args = this.substituteArgs(op.args());
        switch (op.type()) {
            case WAIT: {
                int ticks = Integer.parseInt(args.get(0));
                this.waitTicks = Math.max(1, ticks);
                this.logLine("wait " + ticks);
                return;
            }
            case WAIT_FAST: {
                int ticks = Integer.parseInt(args.get(0));
                this.fastWaitPrevSprint = TickControl.isSprinting();
                TickControl.setSprinting(true);
                this.fastWaitActive = true;
                this.waitTicks = Math.max(1, ticks);
                this.logLine("wait " + ticks + " fast (sprint until finished)");
                return;
            }
            case TICK: {
                ActionResult result = TickControl.handle(args);
                this.handleResult(op, "tick " + String.join(" ", args), result);
                return;
            }
            case CLEAR_EVENTS: {
                EventLog.get(this.manager.server()).clear();
                this.handleResult(op, "clearevents", ActionResult.success("cleared event log"));
                return;
            }
            case TRIGGER: {
                ActionResult result = WorldTriggers.handle(this.observationLevel(), args);
                this.handleResult(op, "trigger " + String.join(" ", args), result);
                return;
            }
            case SNAPSHOT: {
                this.handleSnapshot(op, args);
                return;
            }
            case FORK: {
                String label = args.get(0);
                List<ScriptParser.ScriptOp> branchOps = this.branches.get(label);
                if (branchOps == null) {
                    this.handleResult(op, "fork " + label,
                            ActionResult.failed("unknown fork branch: " + label));
                    return;
                }
                ScriptRunner fork = this.manager.startFork(this, label, branchOps);
                this.forkedRuns.put(label, fork.runId());
                this.handleResult(op, "fork " + label,
                        ActionResult.success("forked '" + label + "' as " + fork.runId()));
                return;
            }
            case JOIN: {
                this.startJoin(op, args);
                return;
            }
            case JUMP: {
                int target = op.jumpTarget();
                if (target < this.pc - 1) {
                    this.backwardJumps++;
                    if (this.backwardJumps > 200000) {
                        this.recordFailure(op.line(), "loop",
                                "line " + op.line() + ": loop iteration limit exceeded (possible infinite loop)");
                        if (this.failFast) {
                            this.finish(State.FAILED, "loop iteration limit exceeded at line " + op.line());
                        }
                        return;
                    }
                }
                this.pc = target;
                return;
            }
            case JUMP_IF_FALSE: {
                List<String> cond = this.substituteArgs(op.cond());
                boolean matched;
                try {
                    matched = this.evaluateCondition(cond);
                } catch (Throwable t) {
                    this.recordFailure(op.line(), "if",
                            "line " + op.line() + ": condition error: " + t.getMessage());
                    if (this.failFast) {
                        this.finish(State.FAILED, "line " + op.line() + " condition error");
                    }
                    return;
                }
                if (!matched) {
                    this.pc = op.jumpTarget();
                }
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
                    this.manager.server().getCommands().performPrefixedCommand(
                            this.manager.server().createCommandSourceStack(), command);
                    this.logLine("server cmd '" + command + "' executed");
                } catch (Throwable t) {
                    this.recordFailure(op.line(), "server",
                            "line " + op.line() + ": server command failed: " + t);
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
            case REQUIRE_MOD: {
                String modId = args.get(0);
                if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded(modId)) {
                    this.logLine("require mod " + modId + ": not loaded, skipping script");
                    this.addCase(op.line(), "REQUIRE_MOD", "require mod " + modId,
                            "SKIPPED", "mod not loaded", null);
                    this.finish(State.SKIPPED, "required mod not loaded: " + modId);
                } else {
                    this.logLine("require mod " + modId + ": loaded");
                }
                return;
            }
            case ASSERT_SERVER: {
                if (!args.isEmpty() && args.get(0).equalsIgnoreCase("render")) {
                    this.startRenderAssert(op, args);
                    return;
                }
                ActionResult result = this.evalServerAssert(args);
                this.handleResult(op, "assert " + String.join(" ", args), result);
                return;
            }
            case PLAYER: {
                this.handlePlayerOp(op, args);
                return;
            }
            default:
                this.recordFailure(op.line(), op.type().name(), "unknown op " + op.type());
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
        this.waitUntilStartedTick = this.manager.server().getTickCount();
        this.waitUntilDeadline = this.waitUntilStartedTick + Math.max(1, timeout);
        this.lastWaitMessage = "";
        this.logLine("waitUntil start (line " + op.line() + "): " + String.join(" ", condition)
                + " timeout=" + timeout + "t");
    }

    private ActionResult evaluateWaitUntil(List<String> args) {
        String head = args.get(0).toLowerCase(Locale.ROOT);
        if (head.equals("block") || head.equals("blocknbt") || head.equals("entity")
                || head.equals("container") || head.equals("var") || head.equals("event")) {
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

    /**
     * 条件求值（if / elif / while）：复用 waituntil 条件语法，支持前缀 {@code not} 取反。
     */
    private boolean evaluateCondition(List<String> cond) {
        if (cond.isEmpty()) {
            throw new IllegalArgumentException("empty condition");
        }
        boolean negate = cond.get(0).equalsIgnoreCase("not");
        List<String> args = negate ? cond.subList(1, cond.size()) : cond;
        if (args.isEmpty()) {
            throw new IllegalArgumentException("empty condition after 'not'");
        }
        ActionResult result = this.evaluateWaitUntil(args);
        return negate != result.isSuccess();
    }

    // ------------------------------------------------------------------
    // fork / join
    // ------------------------------------------------------------------

    private void startJoin(ScriptParser.ScriptOp op, List<String> args) {
        String label = args.get(0);
        int timeout = 600;
        for (int i = 1; i < args.size(); i++) {
            if (args.get(i).equalsIgnoreCase("timeout") && i + 1 < args.size()) {
                timeout = Integer.parseInt(args.get(i + 1));
                break;
            }
        }
        String runId = this.forkedRuns.get(label);
        if (runId == null) {
            this.handleResult(op, "join " + label, ActionResult.failed(
                    "no fork named '" + label + "' (declare it with: fork " + label + " { ... })"));
            return;
        }
        this.joinRunId = runId;
        this.joinLabel = label;
        this.joinLine = op.line();
        this.joinStartedTick = this.manager.server().getTickCount();
        this.joinDeadline = this.joinStartedTick + Math.max(1, timeout);
        this.logLine("join " + label + " (" + runId + ") start, timeout=" + timeout + "t");
    }

    /** 返回 true 表示 join 已结束（成功或失败都已记录），可以继续执行下一条指令。 */
    private boolean pollJoin() {
        long now = this.manager.server().getTickCount();
        ScriptRunner branch = this.manager.find(this.joinRunId);
        if (branch != null && branch.state() == State.RUNNING) {
            if (now > this.joinDeadline) {
                this.joinRunId = null;
                this.recordFailure(this.joinLine, "join",
                        "line " + this.joinLine + ": join '" + this.joinLabel + "' timed out after "
                                + (now - this.joinStartedTick) + " ticks");
                if (this.failFast) {
                    this.finish(State.FAILED, "join timed out at line " + this.joinLine);
                }
                return false;
            }
            return false;
        }
        String label = this.joinLabel;
        int line = this.joinLine;
        long started = this.joinStartedTick;
        this.joinRunId = null;
        if (branch != null && branch.state() == State.COMPLETED && branch.failureCount() == 0) {
            String msg = "branch '" + label + "' completed ok=" + branch.successCount();
            this.successCount++;
            this.logLine("line " + line + " [join " + label + "] OK: " + msg);
            this.addCase(started, line, "JOIN", "join " + label, "OK", msg, null);
            return true;
        }
        String stateText = branch == null ? "missing" : branch.state().name();
        String reason = branch == null || branch.finishReason() == null ? "" : " (" + branch.finishReason() + ")";
        String failures = branch != null && branch.failureCount() > 0 ? " failures=" + branch.failureCount() : "";
        this.recordFailure(line, "join", "line " + line + ": join '" + label + "' failed: "
                + stateText + reason + failures);
        if (this.failFast) {
            this.finish(State.FAILED, "line " + line + " join '" + label + "' failed");
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------
    // spawn / 玩家动作
    // ------------------------------------------------------------------

    private void handleSpawn(ScriptParser.ScriptOp op, List<String> args) {
        String name = args.get(0);
        MinecraftServer server = this.manager.server();
        ServerLevel defaultLevel = this.initiator != null ? this.initiator.getLevel() : server.overworld();
        Vec3 defaultPos = this.initiator != null ? this.initiator.getPosition()
                : Vec3.atBottomCenterOf(server.overworld().getRespawnData().globalPos().pos());
        float defaultYaw = this.initiator != null ? this.initiator.getRotation().y : 0.0F;
        float defaultPitch = this.initiator != null ? this.initiator.getRotation().x : 0.0F;
        SpawnOptions options = SpawnOptions.parse(server, args.subList(1, args.size()), defaultPos);
        if (options.error != null) {
            this.handleResult(op, "spawn " + name, ActionResult.failed(options.error));
            return;
        }
        ServerLevel level = options.level != null ? options.level : defaultLevel;
        Vec3 pos;
        if (options.pos != null) {
            pos = options.pos;
        } else if (level != defaultLevel) {
            // 指定了其它维度但没给坐标：使用该维度的世界出生点
            pos = Vec3.atBottomCenterOf(level.getRespawnData().globalPos().pos());
        } else {
            pos = defaultPos;
        }
        float yaw = options.yaw != null ? options.yaw : defaultYaw;
        float pitch = options.pitch != null ? options.pitch : defaultPitch;
        ActionResult result = FakePlayerManager.get(server).spawn(name, level, pos, yaw, pitch, null);
        if (result.isSuccess() && options.gameMode != null) {
            FakePlayerController controller = FakePlayerManager.get(server).get(name);
            if (controller != null) {
                ActionResult gm = controller.actions().setGameMode(options.gameMode.getName());
                if (gm.isOk()) {
                    result = ActionResult.success(result.message() + " gamemode=" + options.gameMode.getName(),
                            result.data());
                } else {
                    result = ActionResult.success(result.message() + " (gamemode not applied: " + gm.message() + ")",
                            result.data());
                }
            }
        }
        this.handleResult(op, "spawn " + name, result);
    }

    private void handlePlayerOp(ScriptParser.ScriptOp op, List<String> args) {
        String playerName = args.get(0);
        String action = args.get(1);
        List<String> actionArgs = args.size() > 2 ? args.subList(2, args.size()) : List.of();
        FakePlayerController controller = FakePlayerManager.get(this.manager.server()).get(playerName);
        if (controller == null) {
            this.recordFailure(op.line(), "player", "line " + op.line()
                    + ": no fake player '" + playerName + "'");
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
            this.failureCount++;
            this.logLine("ERROR: line " + op.line() + " [" + description + "] FAILED: " + result.message());
            ExFakePlayerMod.LOGGER.warn("[script:{}] line {} [{}] FAILED: {}",
                    this.scriptName, op.line(), description, result.message());
            this.addCase(op.line(), op.type().name(), description, "FAILED", result.message(), result.data());
            if (this.failFast) {
                this.finish(State.FAILED, "line " + op.line() + " failed: " + result.message());
            }
        } else if (result.status() == ActionResult.Status.CANCELLED) {
            this.logLine("line " + op.line() + " [" + description + "] CANCELLED: " + result.message());
            this.addCase(op.line(), op.type().name(), description, "CANCELLED", result.message(), result.data());
            this.finish(State.STOPPED, "cancelled at line " + op.line());
        } else {
            this.successCount++;
            this.logLine("line " + op.line() + " [" + description + "] OK: " + result.message());
            this.addCase(op.line(), op.type().name(), description, "OK", result.message(), result.data());
        }
    }

    private void addCase(int line, String type, String name, String status, String message,
                         @Nullable Map<String, Object> data) {
        this.addCase(this.opStartedTick, line, type, name, status, message, data);
    }

    private void addCase(long startedAt, int line, String type, String name, String status, String message,
                         @Nullable Map<String, Object> data) {
        long now = this.manager.server().getTickCount();
        this.cases.add(new CaseRecord(this.cases.size(), line, type, name, status, message,
                startedAt, now, data == null || data.isEmpty() ? null : data));
    }

    private void recordFailure(String message) {
        this.recordFailure(-1, "error", message);
    }

    private void recordFailure(int line, String type, String message) {
        this.failureCount++;
        this.logLine("ERROR: " + message);
        ExFakePlayerMod.LOGGER.warn("[script:{}] {}", this.scriptName, message);
        this.addCase(line, type, "error", "FAILED", message, null);
    }

    // ------------------------------------------------------------------
    // 断言
    // ------------------------------------------------------------------

    /**
     * assert render [player] &lt;view&gt; &lt;baseline&gt; &lt;threshold&gt;：
     * 由已连接的 runClient 渲染单视图并与基线比较；无基线时自动记录并视为通过。
     */
    private void startRenderAssert(ScriptParser.ScriptOp op, List<String> args) {
        String description = "assert " + String.join(" ", args);
        String playerName;
        String view;
        String baseline;
        String thresholdText;
        if (args.size() == 5) {
            playerName = args.get(1);
            view = args.get(2);
            baseline = args.get(3);
            thresholdText = args.get(4);
        } else if (args.size() == 4) {
            List<String> names = FakePlayerManager.get(this.manager.server()).names();
            if (names.size() != 1) {
                this.handleResult(op, description, ActionResult.failed(
                        "assert render <view> <baseline> <threshold> needs exactly one fake player (found "
                                + names.size() + "); use: assert render <player> <view> <baseline> <threshold>"));
                return;
            }
            playerName = names.get(0);
            view = args.get(1);
            baseline = args.get(2);
            thresholdText = args.get(3);
        } else {
            this.handleResult(op, description, ActionResult.failed(
                    "usage: assert render [player] <view> <baseline> <threshold>"));
            return;
        }
        double threshold;
        try {
            threshold = Double.parseDouble(thresholdText);
        } catch (NumberFormatException e) {
            this.handleResult(op, description, ActionResult.failed("invalid threshold: " + thresholdText));
            return;
        }
        if (!Double.isFinite(threshold) || threshold < 0.0D || threshold > 1.0D) {
            this.handleResult(op, description, ActionResult.failed(
                    "threshold must be between 0.0 and 1.0 (pixel ratio), got: " + thresholdText));
            return;
        }
        if (FakePlayerManager.get(this.manager.server()).get(playerName) == null) {
            this.handleResult(op, description, ActionResult.failed("no fake player '" + playerName + "'"));
            return;
        }
        this.pending = true;
        ActionResult started = com.lisheng.exfakeplayer.server.RenderRequests.compare(
                this.manager.server(), playerName, view, baseline, threshold, 512, result -> {
                    this.pending = false;
                    this.handleResult(op, description, result);
                });
        if (started.isFailed()) {
            this.pending = false;
            this.handleResult(op, description, started);
            return;
        }
        this.logLine("line " + op.line() + ": " + description + " started: " + started.message());
    }

    private static CompoundTag saveEntityTag(Entity entity, MinecraftServer server) {
        net.minecraft.world.level.storage.TagValueOutput out = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
                net.minecraft.util.ProblemReporter.DISCARDING, server.registryAccess());
        entity.saveWithoutId(out);
        return out.buildResult();
    }

    private ActionResult evalServerAssert(List<String> args) {
        if (args.isEmpty()) {
            return ActionResult.failed("usage: assert block <x> <y> <z> <blockId> | assert var <name> <expected>"
                    + " | assert entity <selector> health <op> <value> | assert blocknbt <x> <y> <z> <path> <op> <value>"
                    + " | assert container <x> <y> <z> <slot> <itemId>");
        }        ServerLevel level = this.initiator != null ? this.initiator.getLevel() : this.manager.server().overworld();
        switch (args.get(0).toLowerCase(Locale.ROOT)) {
            case "block": {
                if (args.size() < 5) {
                    return ActionResult.failed("usage: assert block <x> <y> <z> <blockId>");
                }
                BlockPos pos = new BlockPos(Integer.parseInt(args.get(1)), Integer.parseInt(args.get(2)),
                        Integer.parseInt(args.get(3)));
                String expected = args.get(4);
                String actual = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", actual);
                data.put("expected", expected);
                data.put("pos", pos.toShortString());
                return expected.equals(actual)
                        ? ActionResult.success("block at " + pos.toShortString() + " is " + expected, data)
                        : ActionResult.failed("expected " + expected + " at " + pos.toShortString() + " but found " + actual, data);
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
                    if (args.get(2).equalsIgnoreCase("contains")) {
                        String needle = String.join(" ", args.subList(3, args.size()));
                        Map<String, Object> data = new LinkedHashMap<>();
                        data.put("actual", actual);
                        data.put("expected", needle);
                        data.put("op", "contains");
                        return actual.contains(needle)
                                ? ActionResult.success("var " + args.get(1) + " contains '" + needle + "'", data)
                                : ActionResult.failed("var " + args.get(1) + " '" + actual + "' does not contain '" + needle + "'", data);
                    }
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
                        case "!=", "<>" -> Math.abs(actualNum - expected) >= 1e-6D;
                        default -> false;
                    };
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("actual", actual);
                    data.put("expected", formatNumber(expected));
                    data.put("op", op);
                    return ok
                            ? ActionResult.success("var " + args.get(1) + " is " + actual + " (" + op + " " + expected + ")", data)
                            : ActionResult.failed("var " + args.get(1) + " is " + actual + ", expected " + op + " " + expected, data);
                }
                String expected = args.get(2);
                boolean equal = actual.equals(expected);
                if (!equal) {
                    try {
                        equal = Math.abs(Double.parseDouble(actual) - Double.parseDouble(expected)) < 1e-6D;
                    } catch (NumberFormatException ignored) {
                    }
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", actual);
                data.put("expected", expected);
                data.put("op", "=");
                return equal ? ActionResult.success("var " + args.get(1) + " = " + actual, data)
                        : ActionResult.failed("var " + args.get(1) + " is '" + actual + "' instead of '" + expected + "'", data);
            }
            case "entity": {
                if (args.size() < 3) {
                    return ActionResult.failed("usage: assert entity <selector> health <op> <value>"
                            + " | assert entity <selector> effect <effectId> <op> <ticks>"
                            + " | assert entity <selector> exists|notexists");
                }
                String selectorText = args.get(1);
                String field = args.get(2).toLowerCase(Locale.ROOT);
                if (field.equals("exists") || field.equals("notexists")) {
                    boolean expectPresent = field.equals("exists");
                    int count;
                    try {
                        count = countSelectorMatches(selectorText, this.observationSource());
                    } catch (IllegalArgumentException e) {
                        return ActionResult.failed(e.getMessage());
                    }
                    if (expectPresent ? count > 0 : count == 0) {
                        return ActionResult.success("selector " + selectorText + " matched " + count + " entities"
                                + (expectPresent ? "" : " (expected none)"));
                    }
                    return ActionResult.failed("selector " + selectorText + " matched " + count
                            + " entities, expected " + (expectPresent ? "at least 1" : "none"));
                }
                if (field.equals("count")) {
                    if (args.size() < 5) {
                        return ActionResult.failed("usage: assert entity <selector> count <op> <n>");
                    }
                    int count;
                    try {
                        count = countSelectorMatches(selectorText, this.observationSource());
                    } catch (IllegalArgumentException e) {
                        return ActionResult.failed(e.getMessage());
                    }
                    double expected;
                    try {
                        expected = Double.parseDouble(args.get(4));
                    } catch (NumberFormatException e) {
                        return ActionResult.failed("invalid count value: " + args.get(4));
                    }
                    return compareNumeric("entity " + selectorText + " count", count, args.get(3), expected);
                }
                Entity entity;
                try {
                    entity = resolveSingleEntity(selectorText, this.observationSource());
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed(e.getMessage());
                }
                if (field.equals("health")) {
                    if (args.size() < 5) {
                        return ActionResult.failed("usage: assert entity <selector> health <op> <value>");
                    }
                    if (!(entity instanceof LivingEntity living)) {
                        return ActionResult.failed("entity " + selectorText + " is not a LivingEntity");
                    }
                    double expected;
                    try {
                        expected = Double.parseDouble(args.get(4));
                    } catch (NumberFormatException e) {
                        return ActionResult.failed("invalid health value: " + args.get(4));
                    }
                    return compareNumeric("entity " + selectorText + " health", living.getHealth(), args.get(3), expected);
                }
                if (field.equals("effect")) {
                    if (args.size() < 6) {
                        return ActionResult.failed("usage: assert entity <selector> effect <effectId> <op> <durationTicks>");
                    }
                    net.minecraft.core.Holder<MobEffect> effect;
                    try {
                        effect = resolveEffect(args.get(3));
                    } catch (IllegalArgumentException e) {
                        return ActionResult.failed(e.getMessage());
                    }
                    if (!(entity instanceof LivingEntity living)) {
                        return ActionResult.failed("entity " + selectorText + " is not a LivingEntity");
                    }
                    MobEffectInstance instance = living.getEffect(effect);
                    int duration = instance == null ? 0 : instance.getDuration();
                    int amplifier = instance == null ? -1 : instance.getAmplifier();
                    double expected;
                    try {
                        expected = Double.parseDouble(args.get(5));
                    } catch (NumberFormatException e) {
                        return ActionResult.failed("invalid duration value: " + args.get(5));
                    }
                    ActionResult result = compareNumeric("entity " + selectorText + " effect " + args.get(3) + " duration",
                            duration, args.get(4), expected);
                    return result.isSuccess()
                            ? ActionResult.success("entity " + selectorText + " has " + args.get(3)
                                    + " for " + duration + " ticks (amp " + amplifier + ")")
                            : result;
                }
                if (field.equals("holding")) {
                    if (args.size() < 4) {
                        return ActionResult.failed("usage: assert entity <selector> holding <itemId> | holding offhand:<itemId>");
                    }
                    if (!(entity instanceof LivingEntity living)) {
                        return ActionResult.failed("entity " + selectorText + " is not a LivingEntity");
                    }
                    String spec = args.get(3);
                    boolean offhand = spec.toLowerCase(Locale.ROOT).startsWith("offhand:");
                    String itemId = normalizeItemId(offhand ? spec.substring(8) : spec);
                    ItemStack held = offhand ? living.getOffhandItem() : living.getMainHandItem();
                    String actual = held.isEmpty() ? "minecraft:air"
                            : BuiltInRegistries.ITEM.getKey(held.getItem()).toString();
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("actual", actual);
                    data.put("expected", itemId);
                    data.put("op", "=");
                    return actual.equals(itemId)
                            ? ActionResult.success("entity " + selectorText + (offhand ? " offhand" : " main hand")
                                    + " holds " + actual, data)
                            : ActionResult.failed("entity " + selectorText + (offhand ? " offhand" : " main hand")
                                    + " holds " + actual + " instead of " + itemId, data);
                }
                if (field.equals("inventory")) {
                    if (args.size() < 4) {
                        return ActionResult.failed("usage: assert entity <selector> inventory <itemId> [minCount]");
                    }
                    String itemId = normalizeItemId(args.get(3));
                    int min = args.size() > 4 ? Integer.parseInt(args.get(4)) : 1;
                    int total = 0;
                    if (entity instanceof Player p) {
                        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                            ItemStack s = p.getInventory().getItem(i);
                            if (!s.isEmpty() && BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals(itemId)) {
                                total += s.getCount();
                            }
                        }
                    } else if (entity instanceof InventoryCarrier carrier) {
                        var inv = carrier.getInventory();
                        for (int i = 0; i < inv.getContainerSize(); i++) {
                            ItemStack s = inv.getItem(i);
                            if (!s.isEmpty() && BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals(itemId)) {
                                total += s.getCount();
                            }
                        }
                    } else {
                        return ActionResult.failed("entity " + selectorText + " has no inventory ("
                                + entity.getClass().getSimpleName() + ")");
                    }
                    return compareNumeric("entity " + selectorText + " inventory " + itemId, total, ">=", min);
                }
                if (field.equals("nbt")) {
                    if (args.size() < 5) {
                        return ActionResult.failed("usage: assert entity <selector> nbt <nbtPath> [<op>] <value>");
                    }
                    String path = args.get(3);
                    String op;
                    String expectedText;
                    if (args.size() >= 6) {
                        op = args.get(4);
                        expectedText = String.join(" ", args.subList(5, args.size()));
                    } else {
                        op = "=";
                        expectedText = args.get(4);
                    }
                    CompoundTag entityTag = saveEntityTag(entity, this.manager.server());
                    Tag valueTag;
                    try {
                        valueTag = navigateNbt(entityTag, path);
                    } catch (IllegalArgumentException e) {
                        return ActionResult.failed("entity nbt " + selectorText + " " + path + ": " + e.getMessage());
                    }
                    return compareText("entity " + selectorText + " nbt " + path, nbtToText(valueTag), op, expectedText);
                }
                if (field.equals("touching")) {
                    if (args.size() < 6) {
                        return ActionResult.failed("usage: assert entity <selector> touching <x> <y> <z>");
                    }
                    BlockPos blockPos;
                    try {
                        blockPos = parseBlockPos(args, 3);
                    } catch (IllegalArgumentException e) {
                        return ActionResult.failed(e.getMessage());
                    }
                    var shape = level.getBlockState(blockPos).getCollisionShape(level, blockPos);
                    if (shape.isEmpty()) {
                        return ActionResult.failed("block at " + blockPos.toShortString() + " has no collision shape");
                    }
                    AABB box = shape.bounds().move(blockPos);
                    if (entity.getBoundingBox().intersects(box)) {
                        return ActionResult.success("entity " + selectorText + " is touching block at " + blockPos.toShortString());
                    }
                    return ActionResult.failed("entity " + selectorText + " is not touching block at " + blockPos.toShortString()
                            + " (entity AABB " + entity.getBoundingBox() + ", block AABB " + box + ")");
                }
                return ActionResult.failed("unknown entity assert field: " + args.get(2)
                        + " (use health|effect|exists|count|holding|inventory|nbt|touching)");
            }
            case "blocknbt": {
                if (args.size() < 5) {
                    return ActionResult.failed("usage: assert blocknbt <x> <y> <z> <nbtPath> [<op>] <value>");
                }
                BlockPos pos;
                try {
                    pos = parseBlockPos(args, 1);
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed(e.getMessage());
                }
                String path = args.get(4);
                String op;
                String expectedText;
                if (args.size() >= 7) {
                    op = args.get(5);
                    expectedText = String.join(" ", args.subList(6, args.size()));
                } else if (args.size() == 6) {
                    op = "=";
                    expectedText = args.get(5);
                } else {
                    return ActionResult.failed("usage: assert blocknbt <x> <y> <z> <nbtPath> <op> <value>");
                }
                BlockEntity blockEntity = level.getBlockEntity(pos);
                if (blockEntity == null) {
                    return ActionResult.failed("no block entity at " + pos.toShortString());
                }
                Tag tag;
                try {
                    tag = navigateNbt(blockEntityTag(blockEntity), path);
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed("blocknbt " + pos.toShortString() + " " + path + ": " + e.getMessage());
                }
                return compareText("blocknbt " + pos.toShortString() + " " + path, nbtToText(tag), op, expectedText);
            }
            case "container": {
                if (args.size() < 6) {
                    return ActionResult.failed("usage: assert container <x> <y> <z> <slot> <itemId|empty>");
                }
                BlockPos pos;
                try {
                    pos = parseBlockPos(args, 1);
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed(e.getMessage());
                }
                int slot;
                try {
                    slot = Integer.parseInt(args.get(4));
                } catch (NumberFormatException e) {
                    return ActionResult.failed("invalid container slot: " + args.get(4));
                }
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
                ItemStack stack = container.getItem(slot);
                String actual = stack.isEmpty() ? "minecraft:air"
                        : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                String expected = args.get(5);
                boolean expectEmpty = expected.equalsIgnoreCase("empty")
                        || expected.equalsIgnoreCase("air") || expected.equals("minecraft:air");
                boolean ok = expectEmpty ? stack.isEmpty() : actual.equals(normalizeItemId(expected));
                String amount = stack.isEmpty() ? "" : " x" + stack.getCount();
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", actual);
                data.put("expected", expected);
                data.put("pos", pos.toShortString());
                data.put("slot", slot);
                return ok
                        ? ActionResult.success("container " + pos.toShortString() + " slot " + slot
                                + " is " + actual + amount, data)
                        : ActionResult.failed("container " + pos.toShortString() + " slot " + slot
                                + " is " + actual + amount + ", expected " + expected, data);
            }
            case "event": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert event <type> [count <op> <n>] [contains <text...>]"
                            + " (e.g. assert event pickup count >= 1 | assert event hurt contains bot1)");
                }
                String type = args.get(1);
                String contains = null;
                String op = ">=";
                double expected = 1.0D;
                int i = 2;
                while (i < args.size()) {
                    String token = args.get(i).toLowerCase(Locale.ROOT);
                    if (token.equals("count")) {
                        if (i + 2 >= args.size()) {
                            return ActionResult.failed("usage: assert event <type> count <op> <n>");
                        }
                        op = args.get(i + 1);
                        try {
                            expected = Double.parseDouble(args.get(i + 2));
                        } catch (NumberFormatException e) {
                            return ActionResult.failed("invalid event count value: " + args.get(i + 2));
                        }
                        i += 3;
                    } else if (token.equals("contains")) {
                        if (i + 1 >= args.size()) {
                            return ActionResult.failed("usage: assert event <type> contains <text...>");
                        }
                        contains = String.join(" ", args.subList(i + 1, args.size()));
                        i = args.size();
                    } else {
                        return ActionResult.failed("unknown event assert option: " + args.get(i)
                                + " (use: count <op> <n> | contains <text...>)");
                    }
                }
                EventLog log = EventLog.get(this.manager.server());
                int actual = contains == null ? log.count(type) : log.countContaining(type, contains);
                String what = "event " + type + (contains == null ? "" : " contains '" + contains + "'") + " count";
                return compareNumeric(what, actual, op, expected);
            }
            case "item": {
                if (args.size() < 3) {
                    return ActionResult.failed("usage: assert item <itemId|*> count <op> <n> [near <x y z> [radius]]"
                            + " | assert item <itemId|*> exists|notexists [near <x y z> [radius]]");
                }
                String itemSpec = args.get(1);
                String spec = itemSpec.equals("*") ? "*" : normalizeItemId(itemSpec);
                String mode = args.get(2).toLowerCase(Locale.ROOT);
                String op;
                double expected;
                int idx;
                if (mode.equals("count")) {
                    if (args.size() < 5) {
                        return ActionResult.failed("usage: assert item <itemId|*> count <op> <n> [near <x y z> [radius]]");
                    }
                    op = args.get(3);
                    try {
                        expected = Double.parseDouble(args.get(4));
                    } catch (NumberFormatException e) {
                        return ActionResult.failed("invalid item count value: " + args.get(4));
                    }
                    idx = 5;
                } else if (mode.equals("exists")) {
                    op = ">=";
                    expected = 1.0D;
                    idx = 3;
                } else if (mode.equals("notexists")) {
                    op = "<";
                    expected = 1.0D;
                    idx = 3;
                } else {
                    return ActionResult.failed("usage: assert item <itemId|*> count <op> <n>|exists|notexists [near <x y z> [radius]]");
                }
                AABB area = new AABB(-3.0E7D, -320.0D, -3.0E7D, 3.0E7D, 320.0D, 3.0E7D);
                if (args.size() > idx) {
                    if (!args.get(idx).equalsIgnoreCase("near")) {
                        return ActionResult.failed("expected 'near' at argument " + idx + ", got: " + args.get(idx));
                    }
                    if (args.size() < idx + 4) {
                        return ActionResult.failed("usage: ... near <x> <y> <z> [radius]");
                    }
                    double nx;
                    double ny;
                    double nz;
                    double radius;
                    try {
                        nx = Double.parseDouble(args.get(idx + 1));
                        ny = Double.parseDouble(args.get(idx + 2));
                        nz = Double.parseDouble(args.get(idx + 3));
                        radius = args.size() > idx + 4 ? Double.parseDouble(args.get(idx + 4)) : 8.0D;
                    } catch (NumberFormatException e) {
                        return ActionResult.failed("invalid 'near' coordinate/radius: " + e.getMessage());
                    }
                    area = new AABB(nx - radius, ny - radius, nz - radius, nx + radius, ny + radius, nz + radius);
                }
                AABB searchArea = area;
                List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, searchArea,
                        e -> e.isAlive() && !e.isRemoved() && !e.getItem().isEmpty()
                                && (spec.equals("*")
                                || BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).toString().equals(spec)));
                int total = 0;
                for (ItemEntity it : items) {
                    total += it.getItem().getCount();
                }
                return compareNumeric("item " + itemSpec + " count (" + items.size() + " entities)", total, op, expected);
            }
            case "containerempty": {
                if (args.size() < 4) {
                    return ActionResult.failed("usage: assert containerempty <x> <y> <z>");
                }
                BlockPos pos;
                try {
                    pos = parseBlockPos(args, 1);
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed(e.getMessage());
                }
                BlockEntity blockEntity = level.getBlockEntity(pos);
                if (blockEntity == null) {
                    return ActionResult.failed("no block entity at " + pos.toShortString());
                }
                if (!(blockEntity instanceof Container container)) {
                    return ActionResult.failed("block entity at " + pos.toShortString()
                            + " is not a container (" + blockEntity.getClass().getSimpleName() + ")");
                }
                for (int i = 0; i < container.getContainerSize(); i++) {
                    ItemStack stack = container.getItem(i);
                    if (!stack.isEmpty()) {
                        return ActionResult.failed("container " + pos.toShortString() + " is not empty: slot " + i
                                + " has " + stack.getCount() + "x "
                                + BuiltInRegistries.ITEM.getKey(stack.getItem()));
                    }
                }
                return ActionResult.success("container " + pos.toShortString() + " is empty ("
                        + container.getContainerSize() + " slots)");
            }
            case "containercontains": {
                if (args.size() < 5) {
                    return ActionResult.failed("usage: assert containercontains <x> <y> <z> <itemId> [count <op> <n>]");
                }
                BlockPos pos;
                try {
                    pos = parseBlockPos(args, 1);
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed(e.getMessage());
                }
                String itemId = normalizeItemId(args.get(4));
                String op = ">=";
                double expected = 1.0D;
                if (args.size() >= 6) {
                    if (args.size() < 8 || !args.get(5).equalsIgnoreCase("count")) {
                        return ActionResult.failed("usage: assert containercontains <x> <y> <z> <itemId> [count <op> <n>]");
                    }
                    op = args.get(6);
                    try {
                        expected = Double.parseDouble(args.get(7));
                    } catch (NumberFormatException e) {
                        return ActionResult.failed("invalid count value: " + args.get(7));
                    }
                }
                BlockEntity blockEntity = level.getBlockEntity(pos);
                if (blockEntity == null) {
                    return ActionResult.failed("no block entity at " + pos.toShortString());
                }
                if (!(blockEntity instanceof Container container)) {
                    return ActionResult.failed("block entity at " + pos.toShortString()
                            + " is not a container (" + blockEntity.getClass().getSimpleName() + ")");
                }
                int total = 0;
                for (int i = 0; i < container.getContainerSize(); i++) {
                    ItemStack stack = container.getItem(i);
                    if (!stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(itemId)) {
                        total += stack.getCount();
                    }
                }
                return compareNumeric("container " + pos.toShortString() + " " + itemId + " total", total, op, expected);
            }
            case "blockstate": {
                if (args.size() < 5) {
                    return ActionResult.failed("usage: assert blockstate <x> <y> <z> <prop=value> [prop=value ...]");
                }
                BlockPos pos;
                try {
                    pos = parseBlockPos(args, 1);
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed(e.getMessage());
                }
                BlockState state = level.getBlockState(pos);
                String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                List<String> actualParts = new ArrayList<>();
                for (int i = 4; i < args.size(); i++) {
                    String token = args.get(i);
                    int eq = token.indexOf('=');
                    if (eq <= 0 || eq == token.length() - 1) {
                        return ActionResult.failed("invalid blockstate token '" + token + "' (use prop=value)");
                    }
                    String propName = token.substring(0, eq);
                    String valueText = token.substring(eq + 1);
                    Property<?> property = null;
                    for (Property<?> p : state.getProperties()) {
                        if (p.getName().equalsIgnoreCase(propName)) {
                            property = p;
                            break;
                        }
                    }
                    if (property == null) {
                        return ActionResult.failed("block " + blockId + " at " + pos.toShortString()
                                + " has no property '" + propName + "' (available: " + availableProperties(state) + ")");
                    }
                    Optional<?> parsed = property.getValue(valueText);
                    if (parsed.isEmpty()) {
                        return ActionResult.failed("invalid value '" + valueText + "' for property " + propName
                                + " (possible: " + property.getPossibleValues() + ")");
                    }
                    Object actualValue = state.getValue(property);
                    actualParts.add(property.getName() + "=" + actualValue);
                    if (!actualValue.equals(parsed.get())) {
                        return ActionResult.failed("blockstate " + pos.toShortString() + " " + property.getName()
                                + " is " + actualValue + " instead of " + valueText + " (" + blockId + ")");
                    }
                }
                return ActionResult.success("blockstate " + pos.toShortString() + " matches "
                        + String.join(" ", actualParts) + " (" + blockId + ")");
            }
            case "blocktag": {
                if (args.size() < 5) {
                    return ActionResult.failed("usage: assert blocktag <x> <y> <z> <blockTagId>");
                }
                BlockPos pos;
                try {
                    pos = parseBlockPos(args, 1);
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed(e.getMessage());
                }
                String tagText = args.get(4);
                Identifier tagId = Identifier.tryParse(tagText.contains(":") ? tagText : "minecraft:" + tagText);
                if (tagId == null) {
                    return ActionResult.failed("invalid block tag id: " + tagText);
                }
                TagKey<Block> tag = TagKey.create(Registries.BLOCK, tagId);
                BlockState state = level.getBlockState(pos);
                String actual = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                if (state.is(tag)) {
                    return ActionResult.success("block " + actual + " at " + pos.toShortString() + " is in #" + tagId);
                }
                return ActionResult.failed("block " + actual + " at " + pos.toShortString() + " is not in #" + tagId);
            }
            case "redstone": {
                if (args.size() < 6) {
                    return ActionResult.failed("usage: assert redstone <x> <y> <z> [<direction>] <op> <power>");
                }
                BlockPos pos;
                try {
                    pos = parseBlockPos(args, 1);
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed(e.getMessage());
                }
                Direction dir = args.size() >= 7 ? ActionDispatcher.parseDirection(args.get(4)) : null;
                if (args.size() >= 7 && dir == null) {
                    return ActionResult.failed("unknown direction: " + args.get(4));
                }
                String op = dir != null ? args.get(5) : args.get(4);
                double expected;
                try {
                    expected = Double.parseDouble(dir != null ? args.get(6) : args.get(5));
                } catch (NumberFormatException e) {
                    return ActionResult.failed("invalid redstone power value");
                }
                int power = dir != null ? level.getSignal(pos.relative(dir), dir) : level.getBestNeighborSignal(pos);
                String what = dir != null
                        ? "redstone " + pos.toShortString() + " dir=" + dir.getName()
                        : "redstone best neighbor signal at " + pos.toShortString();
                return compareNumeric(what, power, op, expected);
            }
            case "snapshot": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert snapshot <name> [same|diff <n>]");
                }
                String name = args.get(1);
                SnapshotStore.CompareResult result = SnapshotStore.compare(this.manager.server(), level, name);
                if (result == null) {
                    return ActionResult.failed("snapshot not found: " + name
                            + " (saved: " + SnapshotStore.names(this.manager.server()) + ")");
                }
                String mode = args.size() >= 3 ? args.get(2).toLowerCase(Locale.ROOT) : "same";
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("volume", result.volume());
                data.put("diffs", result.diffs());
                if (!result.samples().isEmpty()) {
                    data.put("samples", result.samples());
                }
                if (mode.equals("same")) {
                    return result.same()
                            ? ActionResult.success("snapshot " + name + " matches (" + result.volume() + " blocks)", data)
                            : ActionResult.failed("snapshot " + name + " differs at " + result.diffs() + "/"
                                    + result.volume() + " blocks: " + String.join("; ", result.samples()), data);
                }
                if (mode.equals("diff")) {
                    if (args.size() < 4) {
                        return ActionResult.failed("usage: assert snapshot <name> diff <n>");
                    }
                    int expected = Integer.parseInt(args.get(3));
                    if (result.diffs() == expected) {
                        return ActionResult.success("snapshot " + name + " has " + result.diffs()
                                + " differing blocks (expected " + expected + ")", data);
                    }
                    return ActionResult.failed("snapshot " + name + " has " + result.diffs()
                            + " differing blocks, expected " + expected
                            + (result.samples().isEmpty() ? "" : ": " + String.join("; ", result.samples())), data);
                }
                return ActionResult.failed("usage: assert snapshot <name> [same|diff <n>]");
            }
            case "mspt": {
                if (args.size() < 3) {
                    return ActionResult.failed("usage: assert mspt <op> <value>");
                }
                double expected;
                try {
                    expected = Double.parseDouble(args.get(2));
                } catch (NumberFormatException e) {
                    return ActionResult.failed("invalid mspt value: " + args.get(2));
                }
                double mspt = averageMspt(this.manager.server());
                return compareNumeric("server mspt", mspt, args.get(1), expected);
            }
            default: {
                var pluginAssert = com.lisheng.exfakeplayer.server.plugin.PluginManager.assertion(args.get(0));
                if (pluginAssert != null) {
                    try {
                        return pluginAssert.evaluate(this.pluginAssertContext(),
                                args.subList(1, args.size()));
                    } catch (Throwable t) {
                        return ActionResult.failed("plugin assert '" + args.get(0) + "' error: " + t);
                    }
                }
                return ActionResult.failed("unknown server assert: " + args.get(0));
            }
        }
    }

    private com.lisheng.exfakeplayer.api.test.TestContext pluginAssertContext() {
        return com.lisheng.exfakeplayer.server.plugin.PluginManager.contextFor(
                this.manager.server(), this.initiator, null);
    }

    private ActionResult evalPlayerAssert(FakePlayerController controller, List<String> args) {
        if (!args.isEmpty() && isServerOnlyAssert(args.get(0))) {
            return this.evalServerAssert(args);
        }
        return evalPlayerAssertStatic(controller, args);
    }

    /** 这些断言只依赖世界/服务器状态：写成 {@code <bot> assert <name> ...} 或顶层 {@code assert <name> ...} 都可用。 */
    private static boolean isServerOnlyAssert(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "item", "container", "containerempty", "containercontains", "blockstate", "blocktag",
                 "redstone", "snapshot", "mspt", "entity", "event", "blocknbt", "var" -> true;
            default -> false;
        };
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
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", id);
                data.put("expected", args.get(2));
                data.put("op", "=");
                return id.equals(args.get(2))
                        ? ActionResult.success("menu slot " + index + " is " + id, data)
                        : ActionResult.failed("menu slot " + index + " is " + id + " instead of " + args.get(2), data);
            }
            case "cursor": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert cursor <empty|itemId>");
                }
                ItemStack carried = player.containerMenu.getCarried();
                String id = carried.isEmpty() ? "empty"
                        : BuiltInRegistries.ITEM.getKey(carried.getItem()).toString();
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", id);
                data.put("expected", args.get(1));
                data.put("op", "=");
                return id.equals(args.get(1))
                        ? ActionResult.success("cursor is " + id, data)
                        : ActionResult.failed("cursor is " + id + " instead of " + args.get(1), data);
            }
            case "held": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert held <itemId>");
                }
                String id = BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()).toString();
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", id);
                data.put("expected", args.get(1));
                data.put("op", "=");
                return id.equals(args.get(1))
                        ? ActionResult.success("holding " + id, data)
                        : ActionResult.failed("holding " + id + " instead of " + args.get(1), data);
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
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", total);
                data.put("expected", min);
                data.put("op", ">=");
                return total >= min
                        ? ActionResult.success("inventory contains " + total + "x " + args.get(1), data)
                        : ActionResult.failed("inventory contains " + total + "x " + args.get(1) + ", expected >= " + min, data);
            }
            case "slot": {
                if (args.size() < 3) {
                    return ActionResult.failed("usage: assert slot <index> <itemId>");
                }
                int slot = Integer.parseInt(args.get(1));
                ItemStack stack = player.getInventory().getItem(slot);
                String id = stack.isEmpty() ? "minecraft:air"
                        : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", id);
                data.put("expected", args.get(2));
                data.put("op", "=");
                return id.equals(args.get(2))
                        ? ActionResult.success("slot " + slot + " is " + id, data)
                        : ActionResult.failed("slot " + slot + " is " + id + " instead of " + args.get(2), data);
            }
            case "menu": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert menu <name>");
                }
                String menu = player.containerMenu.getClass().getSimpleName();
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", menu);
                data.put("expected", args.get(1));
                return menu.toLowerCase(Locale.ROOT).contains(args.get(1).toLowerCase(Locale.ROOT))
                        ? ActionResult.success("menu is " + menu, data)
                        : ActionResult.failed("menu is " + menu + " instead of " + args.get(1), data);
            }
            case "block": {
                if (args.size() < 5) {
                    return ActionResult.failed("usage: assert block <x> <y> <z> <blockId>");
                }
                BlockPos pos = new BlockPos(Integer.parseInt(args.get(1)), Integer.parseInt(args.get(2)),
                        Integer.parseInt(args.get(3)));
                String expected = args.get(4);
                String actual = BuiltInRegistries.BLOCK.getKey(player.level().getBlockState(pos).getBlock()).toString();
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", actual);
                data.put("expected", expected);
                data.put("pos", pos.toShortString());
                return expected.equals(actual)
                        ? ActionResult.success("block at " + pos.toShortString() + " is " + expected, data)
                        : ActionResult.failed("expected " + expected + " at " + pos.toShortString() + " but found " + actual, data);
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
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", health);
                data.put("expected", value);
                data.put("op", args.get(1));
                return ok ? ActionResult.success("health is " + health, data)
                        : ActionResult.failed("health is " + health + ", expected " + args.get(1) + " " + value, data);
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
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", dist);
                data.put("expected", tol);
                data.put("op", "<=");
                return dist <= tol ? ActionResult.success("at target position (dist=" + dist + ")", data)
                        : ActionResult.failed("distance to target is " + dist + " (tolerance " + tol + ")", data);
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
            case "title", "subtitle", "actionbar": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert " + args.get(0).toLowerCase(Locale.ROOT) + " <text...>");
                }
                String needle = String.join(" ", args.subList(1, args.size()));
                String actual = switch (args.get(0).toLowerCase(Locale.ROOT)) {
                    case "title" -> controller.client().latestTitle();
                    case "subtitle" -> controller.client().latestSubtitle();
                    default -> controller.client().latestActionbar();
                };
                return containsAssert(args.get(0).toLowerCase(Locale.ROOT), actual, needle);
            }
            case "screen": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert screen <menuIdContains>");
                }
                String screen = controller.client().currentScreen();
                if (screen == null) {
                    return ActionResult.failed("no screen opened by client");
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("actual", screen);
                data.put("expected", args.get(1));
                return screen.contains(args.get(1))
                        ? ActionResult.success("screen is " + screen, data)
                        : ActionResult.failed("screen is " + screen + " instead of " + args.get(1), data);
            }
            case "packet": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert packet <PacketSimpleName> [count <op> <n>]");
                }
                String name = args.get(1);
                String op = ">=";
                double expected = 1.0D;
                if (args.size() >= 3) {
                    if (args.size() < 5 || !args.get(2).equalsIgnoreCase("count")) {
                        return ActionResult.failed("usage: assert packet <PacketSimpleName> [count <op> <n>]");
                    }
                    op = args.get(3);
                    expected = Double.parseDouble(args.get(4));
                }
                int actual = controller.client().packetCount(name);
                return compareNumeric("packet " + name + " count", actual, op, expected);
            }
            case "sound", "particle": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert " + args.get(0).toLowerCase(Locale.ROOT)
                            + " <idContains> [count <op> <n>]");
                }
                String needle = args.get(1);
                String op = ">=";
                double expected = 1.0D;
                if (args.size() >= 3) {
                    if (args.size() < 5 || !args.get(2).equalsIgnoreCase("count")) {
                        return ActionResult.failed("usage: assert " + args.get(0).toLowerCase(Locale.ROOT)
                                + " <idContains> [count <op> <n>]");
                    }
                    op = args.get(3);
                    expected = Double.parseDouble(args.get(4));
                }
                int actual = controller.client().countNotes(args.get(0).toLowerCase(Locale.ROOT), needle);
                return compareNumeric(args.get(0).toLowerCase(Locale.ROOT) + " '" + needle + "' count",
                        actual, op, expected);
            }
            case "bossbar": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert bossbar <nameContains>");
                }
                String needle = String.join(" ", args.subList(1, args.size()));
                for (String name : controller.client().bossBars().values()) {
                    if (name.contains(needle)) {
                        return ActionResult.success("bossbar present: " + name);
                    }
                }
                if (controller.client().countNotes("bossbar", needle) > 0) {
                    return ActionResult.success("bossbar packet mentioning: " + needle);
                }
                return ActionResult.failed("no bossbar containing '" + needle + "'");
            }
            case "effect": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert effect <effectId> [amp <op> <n>] [duration <op> <n>]");
                }
                net.minecraft.core.Holder<MobEffect> effect;
                try {
                    effect = resolveEffect(args.get(1));
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed(e.getMessage());
                }
                MobEffectInstance inst = player.getEffect(effect);
                if (inst == null) {
                    return ActionResult.failed("player has no effect " + args.get(1));
                }
                for (int i = 2; i < args.size(); i++) {
                    String key = args.get(i).toLowerCase(Locale.ROOT);
                    if ((key.equals("amp") || key.equals("amplifier") || key.equals("duration"))
                            && i + 2 < args.size()) {
                        double expected;
                        try {
                            expected = Double.parseDouble(args.get(i + 2));
                        } catch (NumberFormatException e) {
                            return ActionResult.failed("invalid effect " + key + " value: " + args.get(i + 2));
                        }
                        double actual = key.equals("duration") ? inst.getDuration() : inst.getAmplifier();
                        ActionResult r = compareNumeric("effect " + args.get(1) + " " + key, actual, args.get(i + 1), expected);
                        if (!r.isSuccess()) {
                            return r;
                        }
                        i += 2;
                    } else {
                        return ActionResult.failed("usage: assert effect <effectId> [amp <op> <n>] [duration <op> <n>]");
                    }
                }
                return ActionResult.success("player has effect " + args.get(1) + " (amp " + inst.getAmplifier()
                        + ", " + inst.getDuration() + "t)");
            }
            case "attribute": {
                if (args.size() < 4) {
                    return ActionResult.failed("usage: assert attribute <attributeId> <op> <value>");
                }
                var attr = resolveAttribute(args.get(1));
                if (attr == null) {
                    return ActionResult.failed("unknown attribute: " + args.get(1));
                }
                var inst = player.getAttribute(attr);
                if (inst == null) {
                    return ActionResult.failed("player has no attribute " + args.get(1));
                }
                double expected;
                try {
                    expected = Double.parseDouble(args.get(3));
                } catch (NumberFormatException e) {
                    return ActionResult.failed("invalid attribute value: " + args.get(3));
                }
                return compareNumeric("attribute " + args.get(1), inst.getValue(), args.get(2), expected);
            }
            case "advancement": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: assert advancement <advancementId>");
                }
                Identifier id = Identifier.tryParse(args.get(1).contains(":") ? args.get(1) : "minecraft:" + args.get(1));
                if (id == null) {
                    return ActionResult.failed("invalid advancement id: " + args.get(1));
                }
                MinecraftServer srv = player.level().getServer();
                if (srv == null) {
                    return ActionResult.failed("server unavailable");
                }
                var adv = srv.getAdvancements().get(id);
                if (adv == null) {
                    return ActionResult.failed("unknown advancement: " + id);
                }
                var progress = player.getAdvancements().getOrStartProgress(adv);
                if (progress.isDone()) {
                    return ActionResult.success("advancement " + id + " done");
                }
                int completed = 0;
                for (String ignored : progress.getCompletedCriteria()) {
                    completed++;
                }
                int remaining = 0;
                for (String ignored : progress.getRemainingCriteria()) {
                    remaining++;
                }
                return ActionResult.failed("advancement " + id + " not done (" + completed + "/"
                        + (completed + remaining) + " criteria)");
            }
            case "score": {
                if (args.size() < 4) {
                    return ActionResult.failed("usage: assert score <objective> <op> <value>");
                }
                var scoreboard = player.level().getScoreboard();
                var objective = scoreboard.getObjective(args.get(1));
                if (objective == null) {
                    return ActionResult.failed("unknown scoreboard objective: " + args.get(1));
                }
                int score = scoreboard.getOrCreatePlayerScore(net.minecraft.world.scores.ScoreHolder.forNameOnly(player.getScoreboardName()), objective).get();
                double expected;
                try {
                    expected = Double.parseDouble(args.get(3));
                } catch (NumberFormatException e) {
                    return ActionResult.failed("invalid score value: " + args.get(3));
                }
                return compareNumeric("score " + args.get(1), score, args.get(2), expected);
            }
            default:
                return ActionResult.failed("unknown assert: " + args.get(0));
        }
    }

    private static ActionResult containsAssert(String what, String actualText, String needle) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("actual", actualText);
        data.put("expected", needle);
        data.put("op", "contains");
        return actualText.contains(needle)
                ? ActionResult.success(what + " contains '" + needle + "' (actual: " + actualText + ")", data)
                : ActionResult.failed(what + " '" + actualText + "' does not contain '" + needle + "'", data);
    }

    // ------------------------------------------------------------------
    // capture
    // ------------------------------------------------------------------

    private ActionResult capture(List<String> args) {
        if (args.size() < 2) {
            return ActionResult.failed("usage: capture <var> <player|event|block|container|e:<selector>|mspt|tps|raycast> ...");
        }
        String varName = args.get(0);
        String playerName = args.get(1);
        if (playerName.startsWith("e:")) {
            return this.captureEntity(varName, playerName.substring(2), args.subList(2, args.size()));
        }
        if (playerName.equalsIgnoreCase("block")) {
            return this.captureBlockNbt(varName, args);
        }
        if (playerName.equalsIgnoreCase("container")) {
            return this.captureContainer(varName, args);
        }
        if (playerName.equalsIgnoreCase("event")) {
            return this.captureEvent(varName, args.subList(2, args.size()));
        }
        if (playerName.equalsIgnoreCase("mspt") || playerName.equalsIgnoreCase("tps")) {
            return this.captureServerMetric(varName, playerName.toLowerCase(Locale.ROOT));
        }
        if (playerName.equalsIgnoreCase("raycast")) {
            return this.captureRaycast(varName, args.subList(2, args.size()));
        }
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
            case "selectedslot" -> value = Integer.toString(player.getInventory().getSelectedSlot());
            case "dimension" -> value = player.level().dimension().identifier().toString();
            case "gamemode" -> value = player.gameMode.getGameModeForPlayer().getName();
            case "vehicle" -> {
                var root = player.getRootVehicle();
                value = root == player ? "none"
                        : BuiltInRegistries.ENTITY_TYPE.getKey(root.getType()).toString();
            }
            case "title" -> value = controller.client().latestTitle();
            case "subtitle" -> value = controller.client().latestSubtitle();
            case "actionbar" -> value = controller.client().latestActionbar();
            case "screen" -> value = controller.client().currentScreen() == null ? "" : controller.client().currentScreen();
            case "lastsound" -> value = controller.client().lastNote("sound", null);
            case "lastparticle" -> value = controller.client().lastNote("particle", null);
            case "lastbossbar" -> value = controller.client().lastNote("bossbar", null);
            case "bossbar" -> value = String.join(",", controller.client().bossBars().values());
            default -> {
                if (lower.equals("inv")) {
                    value = inventorySnapshot(player);
                } else if (lower.startsWith("effect:")) {
                    net.minecraft.core.Holder<MobEffect> effect = resolveEffect(field.substring(7));
                    MobEffectInstance inst = player.getEffect(effect);
                    value = Integer.toString(inst == null ? 0 : inst.getDuration());
                } else if (lower.startsWith("effectamp:")) {
                    net.minecraft.core.Holder<MobEffect> effect = resolveEffect(field.substring(10));
                    MobEffectInstance inst = player.getEffect(effect);
                    value = Integer.toString(inst == null ? -1 : inst.getAmplifier());
                } else if (lower.startsWith("attr:")) {
                    var attr = resolveAttribute(field.substring(5));
                    if (attr == null) {
                        return ActionResult.failed("unknown attribute: " + field.substring(5));
                    }
                    var inst = player.getAttribute(attr);
                    if (inst == null) {
                        return ActionResult.failed("player has no attribute " + field.substring(5));
                    }
                    value = formatNumber(inst.getValue());
                } else if (lower.startsWith("score:")) {
                    var obj = player.level().getScoreboard().getObjective(field.substring(6));
                    if (obj == null) {
                        return ActionResult.failed("unknown scoreboard objective: " + field.substring(6));
                    }
                    value = Integer.toString(player.level().getScoreboard()
                            .getOrCreatePlayerScore(net.minecraft.world.scores.ScoreHolder.forNameOnly(player.getScoreboardName()), obj).get());
                } else if (lower.startsWith("adv:")) {
                    Identifier id = Identifier.tryParse(
                            field.substring(4).contains(":") ? field.substring(4) : "minecraft:" + field.substring(4));
                    if (id == null) {
                        return ActionResult.failed("invalid advancement id: " + field.substring(4));
                    }
                    MinecraftServer srv = player.level().getServer();
                    if (srv == null) {
                        return ActionResult.failed("server unavailable");
                    }
                    var adv = srv.getAdvancements().get(id);
                    if (adv == null) {
                        return ActionResult.failed("unknown advancement: " + id);
                    }
                    value = player.getAdvancements().getOrStartProgress(adv).isDone() ? "1" : "0";
                } else if (lower.startsWith("cap:")) {
                    value = this.captureCapability(player, field.substring(4));
                } else if (lower.startsWith("pd:")) {
                    value = this.capturePersistentData(player, field.substring(3));
                } else if (lower.startsWith("slot:")) {
                    value = Integer.toString(findInventorySlot(player, field.substring(5)));
                } else if (lower.startsWith("count:")) {
                    value = Integer.toString(countInventoryItem(player, field.substring(6)));
                } else if (lower.startsWith("pkt:")) {
                    value = Integer.toString(controller.client().packetCount(field.substring(4)));
                } else if (lower.startsWith("state:")) {
                    Object stateValue = controller.actions().snapshot().get(field.substring(6));
                    if (stateValue == null) {
                        return ActionResult.failed("unknown state key: " + field.substring(6));
                    }
                    value = String.valueOf(stateValue);
                } else {
                    String pluginValue;
                    try {
                        pluginValue = com.lisheng.exfakeplayer.server.plugin.PluginManager
                                .captureValue(controller, field);
                    } catch (Throwable t) {
                        return ActionResult.failed("capture provider for '" + field + "' failed: " + t);
                    }
                    if (pluginValue == null) {
                        return ActionResult.failed("unknown capture field: " + field);
                    }
                    value = pluginValue;
                }
            }
        }
        this.variables.put(varName, value);
        this.logLine("capture " + varName + " = " + value + "  (" + playerName + "." + field + ")");
        return ActionResult.success("captured " + varName + " = " + value);
    }

    /** capture &lt;var&gt; mspt | tps：读取服务器最近 100 tick 的平均 MSPT / 估算 TPS。 */
    private ActionResult captureServerMetric(String varName, String metric) {
        double mspt = averageMspt(this.manager.server());
        String value;
        if (metric.equals("mspt")) {
            value = String.format(Locale.ROOT, "%.3f", mspt);
        } else {
            double tps = mspt <= 50.0D ? 20.0D : 1000.0D / mspt;
            value = String.format(Locale.ROOT, "%.2f", tps);
        }
        this.variables.put(varName, value);
        this.logLine("capture " + varName + " = " + value + "  (" + metric + ")");
        return ActionResult.success("captured " + varName + " = " + value);
    }

    /**
     * capture &lt;var&gt; raycast &lt;x1&gt; &lt;y1&gt; &lt;z1&gt; &lt;x2&gt; &lt;y2&gt; &lt;z2&gt;
     * [collider|outline|visual] [none|source_only|any|water]
     * 结果为 {@code blockId@x,y,z/face}，未命中为 {@code miss}。
     */
    private ActionResult captureRaycast(String varName, List<String> rest) {
        if (rest.size() < 6) {
            return ActionResult.failed("usage: capture <var> raycast <x1> <y1> <z1> <x2> <y2> <z2>"
                    + " [collider|outline|visual] [none|source_only|any|water]");
        }
        Vec3 from;
        Vec3 to;
        try {
            from = new Vec3(Double.parseDouble(rest.get(0)), Double.parseDouble(rest.get(1)), Double.parseDouble(rest.get(2)));
            to = new Vec3(Double.parseDouble(rest.get(3)), Double.parseDouble(rest.get(4)), Double.parseDouble(rest.get(5)));
        } catch (NumberFormatException e) {
            return ActionResult.failed("invalid raycast coordinates: " + e.getMessage());
        }
        ClipContext.Block shape = ClipContext.Block.COLLIDER;
        if (rest.size() > 6) {
            switch (rest.get(6).toLowerCase(Locale.ROOT)) {
                case "collider" -> shape = ClipContext.Block.COLLIDER;
                case "outline" -> shape = ClipContext.Block.OUTLINE;
                case "visual" -> shape = ClipContext.Block.VISUAL;
                default -> {
                    return ActionResult.failed("unknown raycast shape: " + rest.get(6) + " (use collider|outline|visual)");
                }
            }
        }
        ClipContext.Fluid fluid = ClipContext.Fluid.NONE;
        if (rest.size() > 7) {
            switch (rest.get(7).toLowerCase(Locale.ROOT)) {
                case "none" -> fluid = ClipContext.Fluid.NONE;
                case "source_only" -> fluid = ClipContext.Fluid.SOURCE_ONLY;
                case "any" -> fluid = ClipContext.Fluid.ANY;
                case "water" -> fluid = ClipContext.Fluid.WATER;
                default -> {
                    return ActionResult.failed("unknown raycast fluid: " + rest.get(7) + " (use none|source_only|any|water)");
                }
            }
        }
        ServerLevel level = this.observationLevel();
        // 1.21.1 的 ClipContext(Entity) 构造器不接受 null，这里统一用空碰撞上下文
        BlockHitResult hit = level.clip(new ClipContext(from, to, shape, fluid,
                net.minecraft.world.phys.shapes.CollisionContext.empty()));
        String value;
        if (hit.getType() == HitResult.Type.BLOCK) {
            BlockState state = level.getBlockState(hit.getBlockPos());
            value = BuiltInRegistries.BLOCK.getKey(state.getBlock()) + "@"
                    + hit.getBlockPos().getX() + "," + hit.getBlockPos().getY() + "," + hit.getBlockPos().getZ()
                    + "/" + hit.getDirection().getName();
        } else {
            value = "miss";
        }
        this.variables.put(varName, value);
        this.logLine("capture " + varName + " = " + value + "  (raycast)");
        return ActionResult.success("captured " + varName + " = " + value);
    }

    /**
     * capture cap:&lt;capabilityNameContains&gt;.&lt;field&gt;
     * 按名称包含查找玩家 capability 实现并读取 getter/字段。
     */
    private String captureCapability(ServerPlayer player, String spec) {
        // 1) 兼容旧语义：cap:<nameContains>.<field>，读取 Java 对象（getter/字段）
        int dot = spec.lastIndexOf('.');
        if (dot > 0 && dot < spec.length() - 1) {
            String nameContains = spec.substring(0, dot);
            String fieldName = spec.substring(dot + 1);
            Object impl = com.lisheng.exfakeplayer.server.dump.CapabilityAccess.findImplementation(player, nameContains);
            if (impl != null && !(impl instanceof CompoundTag)) {
                return com.lisheng.exfakeplayer.server.dump.CapabilityAccess.readValue(impl, fieldName);
            }
        }
        // 2) 26.3：Fabric Data Attachment 的值常常是 CompoundTag（模组的持久化数据袋），
        //    此时按 cap:<attachmentContains>.<nbtPath> 导航读取（路径支持点号与 [n] 下标）。
        int firstDot = spec.indexOf('.');
        if (firstDot > 0 && firstDot < spec.length() - 1) {
            String nameContains = spec.substring(0, firstDot);
            String path = spec.substring(firstDot + 1);
            Object impl = com.lisheng.exfakeplayer.server.dump.CapabilityAccess.findImplementation(player, nameContains);
            if (impl == null) {
                throw new IllegalArgumentException("capability not found on player: " + nameContains
                        + " (registered: " + com.lisheng.exfakeplayer.server.dump.CapabilityAccess.names(player) + ")");
            }
            if (impl instanceof CompoundTag tag) {
                return nbtToText(navigateNbt(tag, path));
            }
            return com.lisheng.exfakeplayer.server.dump.CapabilityAccess.readValue(impl, path);
        }
        throw new IllegalArgumentException("usage: cap:<capabilityNameContains>.<field|nbtPath>");
    }

    /**
     * capture pd:&lt;key&gt;：读取玩家持久化 NBT（exfakeplayer 自己的 Fabric Data Attachment）。
     */
    private String capturePersistentData(ServerPlayer player, String key) {
        net.minecraft.nbt.CompoundTag data = com.lisheng.exfakeplayer.server.PersistentData.of(player);
        net.minecraft.nbt.Tag tag = data.get(key);
        if (tag == null) {
            throw new IllegalArgumentException("persistentData key not found: " + key);
        }
        return switch (tag.getId()) {
            case net.minecraft.nbt.Tag.TAG_BYTE ->
                    Byte.toString(((net.minecraft.nbt.ByteTag) tag).byteValue());
            case net.minecraft.nbt.Tag.TAG_SHORT ->
                    Short.toString(((net.minecraft.nbt.ShortTag) tag).shortValue());
            case net.minecraft.nbt.Tag.TAG_INT ->
                    Integer.toString(((net.minecraft.nbt.IntTag) tag).intValue());
            case net.minecraft.nbt.Tag.TAG_LONG ->
                    Long.toString(((net.minecraft.nbt.LongTag) tag).longValue());
            case net.minecraft.nbt.Tag.TAG_FLOAT ->
                    formatNumber(((net.minecraft.nbt.FloatTag) tag).floatValue());
            case net.minecraft.nbt.Tag.TAG_DOUBLE ->
                    formatNumber(((net.minecraft.nbt.DoubleTag) tag).doubleValue());
            case net.minecraft.nbt.Tag.TAG_STRING ->
                    ((net.minecraft.nbt.StringTag) tag).value();
            default -> tag.toString();
        };
    }

    // ------------------------------------------------------------------
    // 实体 / 方块实体 / 容器观测
    // ------------------------------------------------------------------

    private CommandSourceStack observationSource() {
        return this.initiator != null ? this.initiator : this.manager.server().createCommandSourceStack();
    }

    private static EntitySelector parseSelector(String selectorText) {
        try {
            StringReader reader = new StringReader(selectorText);
            EntitySelector selector = new EntitySelectorParser(reader, true).parse();
            if (reader.canRead()) {
                throw new IllegalArgumentException("trailing characters after entity selector: '"
                        + reader.getRemaining() + "'");
            }
            return selector;
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException("invalid entity selector '" + selectorText + "': " + e.getMessage());
        }
    }

    private static Entity resolveSingleEntity(String selectorText, CommandSourceStack source) {
        EntitySelector selector = parseSelector(selectorText);
        try {
            return selector.findSingleEntity(source);
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException("entity selector '" + selectorText
                    + "' found no single match: " + e.getMessage());
        }
    }

    private static int countSelectorMatches(String selectorText, CommandSourceStack source) {
        try {
            return parseSelector(selectorText).findEntities(source).size();
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException("entity selector '" + selectorText + "' failed: " + e.getMessage());
        }
    }

    private static net.minecraft.core.Holder<MobEffect> resolveEffect(String id) {
        Identifier key = Identifier.tryParse(id);
        if (key == null) {
            throw new IllegalArgumentException("invalid effect id: " + id);
        }
        if (!BuiltInRegistries.MOB_EFFECT.containsKey(key)) {
            throw new IllegalArgumentException("unknown effect: " + id);
        }
        MobEffect effect = BuiltInRegistries.MOB_EFFECT.getValue(key);
        if (effect == null) {
            throw new IllegalArgumentException("unknown effect: " + id);
        }
        return BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect);
    }

    /**
     * capture &lt;var&gt; event &lt;type&gt; count | last [field]
     * 读取事件日志：count = 自上次 clearevents 起的条数；last = 最近一条的 summary（或指定字段：tick/summary/&lt;data key&gt;）。
     */
    private ActionResult captureEvent(String varName, List<String> rest) {
        if (rest.size() < 2) {
            return ActionResult.failed("usage: capture <var> event <type> count | last [field]");
        }
        String type = rest.get(0);
        String what = rest.get(1).toLowerCase(Locale.ROOT);
        EventLog log = EventLog.get(this.manager.server());
        String value;
        if (what.equals("count")) {
            value = Integer.toString(log.count(type));
        } else if (what.equals("last")) {
            EventLog.Entry entry = log.last(type, null);
            if (entry == null) {
                return ActionResult.failed("no '" + type + "' events recorded since last clearevents");
            }
            if (rest.size() >= 3) {
                String field = rest.get(2);
                if (field.equalsIgnoreCase("tick")) {
                    value = Long.toString(entry.tick());
                } else if (field.equalsIgnoreCase("summary")) {
                    value = entry.summary();
                } else {
                    Object raw = entry.data().get(field);
                    if (raw == null) {
                        return ActionResult.failed("event '" + type + "' has no field '" + field
                                + "' (available: " + entry.data().keySet() + ")");
                    }
                    value = String.valueOf(raw);
                }
            } else {
                value = entry.summary();
            }
        } else {
            return ActionResult.failed("usage: capture <var> event <type> count | last [field]");
        }
        this.variables.put(varName, value);
        this.logLine("capture " + varName + " = " + value + "  (event " + type + " " + what + ")");
        return ActionResult.success("captured " + varName + " = " + value);
    }

    /**
     * capture &lt;var&gt; e:&lt;selector&gt; health|alive|type|name|x|y|z
     * | effect:&lt;effectId&gt;（持续时间 tick）
     * | effectamp:&lt;effectId&gt;（等级；无效果时 -1）
     */
    private ActionResult captureEntity(String varName, String selectorText, List<String> rest) {
        if (rest.isEmpty()) {
            return ActionResult.failed("usage: capture <var> e:<selector> "
                    + "health|alive|type|name|x|y|z|nbt <nbtPath>|effect:<effectId>|effectamp:<effectId>");
        }
        Entity entity;
        try {
            entity = resolveSingleEntity(selectorText, this.observationSource());
        } catch (IllegalArgumentException e) {
            return ActionResult.failed(e.getMessage());
        }
        String field = rest.get(0);
        String lower = field.toLowerCase(Locale.ROOT);
        String value;
        String detail = "";
        switch (lower) {
            case "x" -> value = formatNumber(entity.getX());
            case "y" -> value = formatNumber(entity.getY());
            case "z" -> value = formatNumber(entity.getZ());
            case "type" -> value = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            case "name" -> value = entity.getName().getString();
            case "alive" -> value = entity.isAlive() ? "1" : "0";
            case "health" -> {
                if (!(entity instanceof LivingEntity living)) {
                    return ActionResult.failed("entity " + selectorText + " is not a LivingEntity");
                }
                value = formatNumber(living.getHealth());
            }
            case "nbt" -> {
                if (rest.size() < 2) {
                    return ActionResult.failed("usage: capture <var> e:<selector> nbt <nbtPath>");
                }
                CompoundTag entityTag = saveEntityTag(entity, this.manager.server());
                try {
                    value = nbtToText(navigateNbt(entityTag, rest.get(1)));
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed("entity nbt " + selectorText + " " + rest.get(1) + ": " + e.getMessage());
                }
            }
            default -> {
                boolean amplifier = lower.startsWith("effectamp:");
                if (!amplifier && !lower.startsWith("effect:")) {
                    return ActionResult.failed("unknown entity capture field: " + field);
                }
                String effectId = field.substring(amplifier ? "effectamp:".length() : "effect:".length());
                net.minecraft.core.Holder<MobEffect> effect;
                try {
                    effect = resolveEffect(effectId);
                } catch (IllegalArgumentException e) {
                    return ActionResult.failed(e.getMessage());
                }
                if (!(entity instanceof LivingEntity living)) {
                    return ActionResult.failed("entity " + selectorText + " is not a LivingEntity");
                }
                MobEffectInstance instance = living.getEffect(effect);
                if (amplifier) {
                    value = Integer.toString(instance == null ? -1 : instance.getAmplifier());
                } else {
                    value = Integer.toString(instance == null ? 0 : instance.getDuration());
                    detail = " (amp " + (instance == null ? -1 : instance.getAmplifier()) + ")";
                }
            }
        }
        this.variables.put(varName, value);
        this.logLine("capture " + varName + " = " + value
                + "  (e:" + selectorText + " " + field + detail + ")");
        return ActionResult.success("captured " + varName + " = " + value);
    }

    /**
     * capture &lt;var&gt; block &lt;x&gt; &lt;y&gt; &lt;z&gt; &lt;nbtPath&gt;
     * NBT 路径使用点号访问 compound、[n] 访问 list 下标，如 BrewTime、Items[0].id。
     */
    private ActionResult captureBlockNbt(String varName, List<String> args) {
        if (args.size() < 6) {
            return ActionResult.failed("usage: capture <var> block <x> <y> <z> <nbtPath>");
        }
        BlockPos pos;
        try {
            pos = parseBlockPos(args, 2);
        } catch (IllegalArgumentException e) {
            return ActionResult.failed(e.getMessage());
        }
        String path = args.get(5);
        ServerLevel level = this.observationLevel();
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity == null) {
            return ActionResult.failed("no block entity at " + pos.toShortString());
        }
        Tag tag;
        try {
            tag = navigateNbt(blockEntityTag(blockEntity), path);
        } catch (IllegalArgumentException e) {
            return ActionResult.failed("blocknbt " + pos.toShortString() + " " + path + ": " + e.getMessage());
        }
        String value = nbtToText(tag);
        this.variables.put(varName, value);
        this.logLine("capture " + varName + " = " + value
                + "  (block " + pos.toShortString() + " " + path + ")");
        return ActionResult.success("captured " + varName + " = " + value);
    }

    /**
     * capture &lt;var&gt; container &lt;x&gt; &lt;y&gt; &lt;z&gt; &lt;slot&gt;（返回物品 id，空槽为 minecraft:air）
     */
    private ActionResult captureContainer(String varName, List<String> args) {
        if (args.size() < 6) {
            return ActionResult.failed("usage: capture <var> container <x> <y> <z> <slot>");
        }
        BlockPos pos;
        try {
            pos = parseBlockPos(args, 2);
        } catch (IllegalArgumentException e) {
            return ActionResult.failed(e.getMessage());
        }
        int slot;
        try {
            slot = Integer.parseInt(args.get(5));
        } catch (NumberFormatException e) {
            return ActionResult.failed("invalid container slot: " + args.get(5));
        }
        BlockEntity blockEntity = this.observationLevel().getBlockEntity(pos);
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
        ItemStack stack = container.getItem(slot);
        String value = stack.isEmpty() ? "minecraft:air"
                : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        this.variables.put(varName, value);
        this.logLine("capture " + varName + " = " + value
                + (stack.isEmpty() ? "" : " x" + stack.getCount())
                + "  (container " + pos.toShortString() + " slot " + slot + ")");
        return ActionResult.success("captured " + varName + " = " + value);
    }

    private ServerLevel observationLevel() {
        return this.initiator != null ? this.initiator.getLevel() : this.manager.server().overworld();
    }

    /**
     * 方块实体完整 NBT（saveWithFullMetadata）。
     */
    private static CompoundTag blockEntityTag(BlockEntity blockEntity) {
        var level = blockEntity.getLevel();
        return blockEntity.saveWithFullMetadata(
                level != null ? level.registryAccess() : null);
    }

    private static Tag navigateNbt(CompoundTag root, String path) {
        Tag current = root;
        int i = 0;
        while (i < path.length()) {
            char c = path.charAt(i);
            if (c == '.') {
                i++;
                continue;
            }
            if (c == '[') {
                int end = path.indexOf(']', i);
                if (end < 0) {
                    throw new IllegalArgumentException("unclosed '[' in NBT path '" + path + "'");
                }
                String indexText = path.substring(i + 1, end).trim();
                int index;
                try {
                    index = Integer.parseInt(indexText);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("invalid list index '[" + indexText
                            + "]' in NBT path '" + path + "' (only numeric indices are supported)");
                }
                if (!(current instanceof ListTag list)) {
                    throw new IllegalArgumentException("'[" + index + "]' applied to a non-list tag");
                }
                if (index < 0 || index >= list.size()) {
                    throw new IllegalArgumentException("list index " + index + " out of range (size " + list.size() + ")");
                }
                current = list.get(index);
                i = end + 1;
                continue;
            }
            int start = i;
            while (i < path.length() && path.charAt(i) != '.' && path.charAt(i) != '[') {
                i++;
            }
            String key = path.substring(start, i);
            if (!(current instanceof CompoundTag compound)) {
                throw new IllegalArgumentException("key '" + key + "' applied to a non-compound tag");
            }
            Tag child = compound.get(key);
            if (child == null) {
                throw new IllegalArgumentException("key '" + key + "' not found (available: "
                        + compound.keySet() + ")");
            }
            current = child;
        }
        return current;
    }

    private static String nbtToText(Tag tag) {
        if (tag instanceof NumericTag numeric) {
            return formatNumber(numeric.doubleValue());
        }
        if (tag instanceof StringTag string) {
            return string.value();
        }
        return tag.toString();
    }

    private static BlockPos parseBlockPos(List<String> args, int offset) {
        try {
            return new BlockPos(Integer.parseInt(args.get(offset)),
                    Integer.parseInt(args.get(offset + 1)),
                    Integer.parseInt(args.get(offset + 2)));
        } catch (NumberFormatException | IndexOutOfBoundsException e) {
            throw new IllegalArgumentException("invalid block position at argument " + offset);
        }
    }

    private static String normalizeItemId(String id) {
        return id.indexOf(':') >= 0 ? id : "minecraft:" + id;
    }

    private static Double parseDoubleOrNull(String text) {
        try {
            return Double.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static ActionResult compareNumeric(String what, double actual, String op, double expected) {
        String normalized = op.toLowerCase(Locale.ROOT);
        boolean known = switch (normalized) {
            case ">", "above", ">=", "<", "below", "<=", "=", "==", "!=", "<>" -> true;
            default -> false;
        };
        if (!known) {
            return ActionResult.failed("unknown operator '" + op + "' (use = == != > >= < <=)");
        }
        boolean ok = switch (normalized) {
            case ">", "above" -> actual > expected;
            case ">=" -> actual >= expected;
            case "<", "below" -> actual < expected;
            case "<=" -> actual <= expected;
            case "=", "==" -> Math.abs(actual - expected) < 1e-6D;
            case "!=", "<>" -> Math.abs(actual - expected) >= 1e-6D;
            default -> false;
        };
        String actualText = formatNumber(actual);
        String expectedText = formatNumber(expected);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("actual", actualText);
        data.put("expected", expectedText);
        data.put("op", op);
        return ok
                ? ActionResult.success(what + " is " + actualText + " (" + op + " " + expectedText + ")", data)
                : ActionResult.failed(what + " is " + actualText + ", expected " + op + " " + expectedText, data);
    }

    /**
     * 文本/NBT 比较：两边都能解析为数字时按数值比较，否则支持 = == != 与 contains。
     */
    private static ActionResult compareText(String what, String actualText, String op, String expectedText) {
        String normalized = op.toLowerCase(Locale.ROOT);
        Double actualNumber = parseDoubleOrNull(actualText);
        Double expectedNumber = parseDoubleOrNull(expectedText);
        if (actualNumber != null && expectedNumber != null && !normalized.equals("contains")) {
            return compareNumeric(what, actualNumber, op, expectedNumber);
        }
        boolean known = switch (normalized) {
            case "=", "==", "!=", "<>", "contains" -> true;
            default -> false;
        };
        if (!known) {
            return ActionResult.failed("cannot compare '" + actualText + "' with operator '" + op
                    + "' (non-numeric value; use = == != or contains)");
        }
        boolean ok = switch (normalized) {
            case "=", "==" -> actualText.equals(expectedText);
            case "!=", "<>" -> !actualText.equals(expectedText);
            case "contains" -> actualText.contains(expectedText);
            default -> false;
        };
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("actual", actualText);
        data.put("expected", expectedText);
        data.put("op", op);
        return ok
                ? ActionResult.success(what + " is '" + actualText + "' ("
                        + (normalized.equals("contains") ? "contains " : op + " ") + "'" + expectedText + "')", data)
                : ActionResult.failed(what + " is '" + actualText + "', expected "
                        + (normalized.equals("contains") ? "contains " : op + " ") + "'" + expectedText + "'", data);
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
        // 恢复 wait N fast 开启的 sprint
        if (this.fastWaitActive) {
            this.fastWaitActive = false;
            TickControl.setSprinting(this.fastWaitPrevSprint);
        }
        // 主脚本结束时停止仍然存活的 fork 分支，避免孤儿后台脚本
        for (String forkId : this.forkedRuns.values()) {
            ScriptRunner branch = this.manager.find(forkId);
            if (branch != null && branch.state() == State.RUNNING) {
                this.manager.stop(forkId);
            }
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
        this.persistJson();
        this.persistJUnitXml();
        if (this.initiator != null) {
            ChatFormatting color = switch (finalState) {
                case COMPLETED -> ChatFormatting.GREEN;
                case STOPPED, SKIPPED -> ChatFormatting.YELLOW;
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

    private void persistJson() {
        try {
            String pretty = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
                    .toJson(this.toJson());
            ExFileUtils.writeString(this.jsonFile, pretty + System.lineSeparator());
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.warn("Could not write script result JSON {}", this.jsonFile, t);
        }
    }

    private void persistJUnitXml() {
        try {
            ExFileUtils.writeString(this.xmlFile, this.toJUnitXml());
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.warn("Could not write script JUnit XML {}", this.xmlFile, t);
        }
    }

    public Path jsonFile() {
        return jsonFile;
    }

    public Path xmlFile() {
        return xmlFile;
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
        json.addProperty("durationTicks", Math.max(0L, endTick - startTick));
        json.addProperty("durationMs", Math.max(0L, endTick - startTick) * 50L);
        json.addProperty("log", logFile.toAbsolutePath().toString());
        json.addProperty("json", jsonFile.toAbsolutePath().toString());
        json.addProperty("xml", xmlFile.toAbsolutePath().toString());
        JsonArray caseArray = new JsonArray();
        for (CaseRecord record : this.cases) {
            JsonObject entry = new JsonObject();
            entry.addProperty("index", record.index());
            entry.addProperty("line", record.line());
            entry.addProperty("type", record.type());
            entry.addProperty("name", record.name());
            entry.addProperty("status", record.status());
            entry.addProperty("message", record.message());
            entry.addProperty("startTick", record.startTick());
            entry.addProperty("endTick", record.endTick());
            entry.addProperty("durationTicks", Math.max(0L, record.endTick() - record.startTick()));
            Map<String, Object> data = record.data();
            if (data != null && !data.isEmpty()) {
                JsonObject dataJson = new JsonObject();
                for (Map.Entry<String, Object> field : data.entrySet()) {
                    Object value = field.getValue();
                    if (value instanceof Number number) {
                        dataJson.addProperty(field.getKey(), number);
                    } else if (value instanceof Boolean bool) {
                        dataJson.addProperty(field.getKey(), bool);
                    } else {
                        dataJson.addProperty(field.getKey(), String.valueOf(value));
                    }
                }
                entry.add("data", dataJson);
                if (data.get("actual") != null) {
                    entry.addProperty("actual", String.valueOf(data.get("actual")));
                }
                if (data.get("expected") != null) {
                    entry.addProperty("expected", String.valueOf(data.get("expected")));
                }
                if (data.get("op") != null) {
                    entry.addProperty("op", String.valueOf(data.get("op")));
                }
            }
            caseArray.add(entry);
        }
        json.add("cases", caseArray);
        return json;
    }

    /**
     * JUnit XML：每个断言/动作/capture 一个 testcase；失败输出 failure，取消输出 skipped。
     */
    private String toJUnitXml() {
        int failures = 0;
        int skipped = 0;
        for (CaseRecord record : this.cases) {
            if ("FAILED".equals(record.status())) {
                failures++;
            } else if ("CANCELLED".equals(record.status()) || "SKIPPED".equals(record.status())) {
                skipped++;
            }
        }
        if (this.cases.isEmpty()) {
            if (this.state == State.COMPLETED) {
                failures = 0;
            } else if (this.state == State.SKIPPED) {
                skipped = 1;
            } else {
                failures = 1;
            }
        }
        double totalSeconds = Math.max(0L, this.endTick - this.startTick) * 0.05D;
        StringBuilder xml = new StringBuilder(4096);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>").append('\n');
        xml.append("<testsuite name=\"").append(xmlEscape(this.scriptName)).append('"')
                .append(" tests=\"").append(Math.max(1, this.cases.size())).append('"')
                .append(" failures=\"").append(failures).append('"')
                .append(" errors=\"0\"")
                .append(" skipped=\"").append(skipped).append('"')
                .append(" time=\"").append(String.format(Locale.ROOT, "%.3f", totalSeconds)).append("\">\n");
        if (this.cases.isEmpty()) {
            xml.append("  <testcase classname=\"exfakeplayer.script\" name=\"script ")
                    .append(xmlEscape(this.runId)).append("\" time=\"")
                    .append(String.format(Locale.ROOT, "%.3f", totalSeconds)).append("\">");
            if (this.state == State.SKIPPED) {
                xml.append("<skipped message=\"").append(xmlEscape(this.finishReason)).append("\"/>");
            } else if (this.state != State.COMPLETED) {
                xml.append("<failure message=\"").append(xmlEscape(this.finishReason)).append("\">")
                        .append(xmlEscape(this.finishReason)).append("</failure>");
            }
            xml.append("</testcase>\n");
        } else {
            for (CaseRecord record : this.cases) {
                double seconds = Math.max(0L, record.endTick() - record.startTick()) * 0.05D;
                xml.append("  <testcase classname=\"exfakeplayer.script\" name=\"")
                        .append(xmlEscape(("L" + record.line() + " " + record.name()))).append("\" time=\"")
                        .append(String.format(Locale.ROOT, "%.3f", seconds)).append("\">");
                if ("FAILED".equals(record.status())) {
                    xml.append("<failure message=\"").append(xmlEscape(record.message())).append("\">")
                            .append(xmlEscape("line " + record.line() + ": " + record.message()))
                            .append("</failure>");
                } else if ("CANCELLED".equals(record.status()) || "SKIPPED".equals(record.status())) {
                    xml.append("<skipped message=\"").append(xmlEscape(record.message())).append("\"/>");
                }
                xml.append("</testcase>\n");
            }
        }
        xml.append("</testsuite>").append('\n');
        return xml.toString();
    }

    private static String xmlEscape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
