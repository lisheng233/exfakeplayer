package com.lisheng.exfakeplayer.server.script;

import org.jspecify.annotations.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 脚本解析器：行式 DSL，支持变量、条件、循环、并发分支与 include。
 *
 * <pre>
 * # 注释
 * spawn bot1 [at x y z] [facing yaw pitch] [in &lt;gamemode|dimension&gt;]   生成假玩家
 * wait 20                          等待 20 tick（全局）
 * wait 200 fast                    快进：以 sprint 模式尽快跑完 200 tick（结束后恢复原状）
 * tick freeze|unfreeze|step N|rate T|sprint|unsprint|stop|status    tick 时间控制
 * server time set day              由服务器控制台执行命令
 * bot1 key hold forward 40         按住 W 40 tick
 * bot1 key attack continuous       持续攻击（stop 停止）；key use interval 5 周期右键；key use once 右键一次
 * bot1 stop                        停止全部持续动作/挖掘/使用
 * bot1 mine 10 63 5                完整挖掘流程
 * bot1 dump cap                    dump
 * bot1 drop offhand | drop mainhand all | drop slot:9 [all]
 *
 * # 变量与表达式
 * set targetX 10
 * calc targetX ${targetX} + 1      四则运算（+ - * / % 与括号）
 * capture px bot1 x                读取玩家字段到变量（x/y/z/yaw/pitch/health/food/slot:item/count:item/state:key）
 * capture hp e:@e[tag=boss,limit=1] health        读取实体生命值（支持原版目标选择器）
 * capture burn e:@e[tag=boss,limit=1] effect:minecraft:poison  效果剩余 tick（effectamp: 读等级）
 * capture cs block 10 64 5 BrewTime 读取方块实体 NBT（点号路径、[n] 列表下标）
 * capture out container 10 64 5 6 读取容器槽位物品 id
 * capture ev event hurt count      读取事件日志（count / last / last &lt;field&gt;）
 * capture t1 bot1 title            最近一次 title 文本
 * assert render bot1 front ui_case 0.01   离屏渲染 + 基线对比（需 runClient 在线）
 *
 * # 流程控制
 * if var acc &gt; 2 {
 *     bot1 chat big
 * } elif var acc = 2 {
 *     bot1 chat two
 * } else {
 *     bot1 chat small
 * }
 * set i 0
 * while var i &lt; 3 {
 *     calc i ${i} + 1
 * }
 * loop 3 as i {                    循环变量 i = 0,1,2
 *   bot1 chat iter ${i}
 * }
 * loop 3 as i { ... }              计数循环（运行时执行，支持 break/continue）
 * break / continue
 * include common.exfp              在解析期展开同目录脚本
 * fork worker { ... }              并发分支（独立运行实例，从下一 tick 起推进）
 * join worker [timeout 600]        等待分支结束，分支失败则主脚本失败
 *
 * # 事件 / 断言
 * clearevents                      清空服务端事件日志计数
 * waituntil event hurt count &gt;= 1 timeout 100
 * assert event pickup contains minecraft:stone count &gt;= 1
 * bot1 assert title Victory! | bot1 assert sound ui.toast.challenge_complete | bot1 assert packet ClientboundSetTitleTextPacket
 *
 * # 条件等待（复用断言条件；默认 600 tick 超时）
 * bot1 waituntil pos 10 64 10 1.0 timeout 200
 * waituntil block 10 63 5 minecraft:stone timeout 100
 * waituntil blocknbt 10 64 5 BrewTime = 0 timeout 100
 * waituntil bot1 alive timeout 100
 *
 * # 测试状态准备（P0-2）
 * bot1 useair                      不做射线，保证在空气中右键
 * bot1 sneak on                    通过 ServerboundPlayerInputPacket 上报潜行
 * bot1 pdset lianqi 5              持久化 NBT（自动 bool/int/long/double/string）
 * bot1 blockdata merge 10 64 5 {BrewTime:100}
 * bot1 containerset 10 64 5 1 minecraft:iron_ingot 2
 * bot1 cooldown clear all          清物品冷却
 * bot1 random next 0.9            控制下一次 nextDouble（20% 成功率的配方必失败）
 * bot1 net delay 2 2              模拟客户端包延迟 + 抖动（net reorder on/off）
 * bot1 reconnect                  断线重连（同 UUID/位置/游戏模式）
 *
 * # 测试夹具与清理（P0-3）
 * bot1 fixture arena 8             清天气/时间/难度 + 关自然生成 + 隔离平台
 * bot1 fixture player              重置背包/效果/冷却/pdc 并回出生点
 * bot1 cleanup entities tag:trash  移除带 tag 的测试实体
 * bot1 cleanup blocks 9 63 9 11 65 11  区域清为空气
 *
 * # 依赖守卫（模组缺失时脚本以 SKIPPED 结束，CI 视为跳过）
 * require mod yvanchuzongmen
 * </pre>
 */
public final class ScriptParser {

    public enum OpType {
        WAIT,
        WAIT_FAST,
        SAY,
        LOG,
        STOP,
        SERVER_CMD,
        SPAWN,
        DESPAWN,
        ASSERT_SERVER,
        SET,
        CALC,
        CAPTURE,
        WAIT_UNTIL,
        REQUIRE_MOD,
        PLAYER,
        /** tick freeze|unfreeze|step N|rate T|sprint|unsprint|stop|status */
        TICK,
        /** 清空事件日志（clearevents / events clear） */
        CLEAR_EVENTS,
        /** 确定性世界触发：args = randomtick/tiletick/blockevent/update/removeentity ... */
        TRIGGER,
        /** 区域方块快照：args = save/clear/list ... */
        SNAPSHOT,
        /** 并发分支：args=[label]，分支体见 ParsedScript.branches */
        FORK,
        /** 等待分支：args=[label] [timeout N] */
        JOIN,
        /** 无条件跳转：jumpTarget 为目标 pc */
        JUMP,
        /** 条件为假则跳转：cond 为条件 token，jumpTarget 为目标 pc */
        JUMP_IF_FALSE
    }

    public record ScriptOp(OpType type, List<String> args, int line, int jumpTarget, List<String> cond) {
        public ScriptOp(OpType type, List<String> args, int line) {
            this(type, args, line, -1, List.of());
        }
    }

    /** 解析结果：主程序指令 + fork 分支程序（label → 指令）。 */
    public record ParsedScript(List<ScriptOp> ops, Map<String, List<ScriptOp>> branches) {
    }

    /** include 解析器：把同目录脚本名解析为脚本文本。 */
    @FunctionalInterface
    public interface SourceResolver {
        String resolve(String fileName) throws ScriptException;
    }

    public static final class ScriptException extends Exception {
        public ScriptException(String message) {
            super(message);
        }
    }

    private static final int MAX_OPS = 50000;
    private static final int MAX_INCLUDE_DEPTH = 8;

    private sealed interface Node permits LineNode, LoopNode, IfNode, WhileNode, ForkNode, BreakNode, ContinueNode {
    }

    private record Line(List<String> tokens, int line) {
    }

    private record LineNode(List<String> tokens, int line) implements Node {
    }

    private record LoopNode(String countText, @Nullable String loopVar, List<Node> children, int line) implements Node {
    }

    private record IfBranch(List<String> cond, List<Node> body, int line) {
    }

    private record IfNode(List<IfBranch> branches, List<Node> elseBody, int line) implements Node {
    }

    private record WhileNode(List<String> cond, List<Node> body, int line) implements Node {
    }

    private record ForkNode(String label, int line) implements Node {
    }

    private record BreakNode(int line) implements Node {
    }

    private record ContinueNode(int line) implements Node {
    }

    private ScriptParser() {
    }

    // ------------------------------------------------------------------
    // 公共入口
    // ------------------------------------------------------------------

    public static List<ScriptOp> parse(String source) throws ScriptException {
        return parseScript(source, null, null).ops();
    }

    public static ParsedScript parseScript(String source, @Nullable SourceResolver resolver,
                                           @Nullable String rootName) throws ScriptException {
        Parser parser = new Parser(source.lines().toList(), resolver, new ArrayDeque<>(), null, null);
        if (rootName != null && !rootName.isBlank()) {
            parser.includeStack.addLast(rootName);
        }
        List<Node> nodes = parser.parseAll();
        Assembler asm = new Assembler();
        emitNodes(nodes, asm, new ArrayDeque<>());
        if (asm.ops.size() > MAX_OPS) {
            throw new ScriptException("script too long (" + asm.ops.size() + " ops, max " + MAX_OPS + ")");
        }
        Map<String, List<ScriptOp>> branches = new LinkedHashMap<>();
        for (Map.Entry<String, List<ScriptOp>> entry : parser.branches.entrySet()) {
            branches.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return new ParsedScript(List.copyOf(asm.ops), Map.copyOf(branches));
    }

    // ------------------------------------------------------------------
    // 解析：文本行 → AST
    // ------------------------------------------------------------------

    private static final class Parser {
        private final List<Line> lines = new ArrayList<>();
        private int pos;
        @Nullable
        private final SourceResolver resolver;
        private final Deque<String> includeStack;
        private final Map<String, List<ScriptOp>> branches;
        private final Set<String> branchLabels;

        private Parser(List<String> rawLines, @Nullable SourceResolver resolver, Deque<String> includeStack,
                       @Nullable Map<String, List<ScriptOp>> sharedBranches, @Nullable Set<String> sharedLabels) {
            for (int i = 0; i < rawLines.size(); i++) {
                List<String> tokens = tokenize(rawLines.get(i));
                if (tokens.isEmpty()) {
                    continue;
                }
                // 支持 "} else {" / "} elif cond {" 写在同一行：把行首的 '}' 拆成独立逻辑行
                if (tokens.size() > 1 && tokens.get(0).equals("}")) {
                    this.lines.add(new Line(List.of("}"), i + 1));
                    this.lines.add(new Line(new ArrayList<>(tokens.subList(1, tokens.size())), i + 1));
                } else {
                    this.lines.add(new Line(tokens, i + 1));
                }
            }
            this.resolver = resolver;
            this.includeStack = includeStack;
            this.branches = sharedBranches != null ? sharedBranches : new LinkedHashMap<>();
            this.branchLabels = sharedLabels != null ? sharedLabels : new HashSet<>();
        }

        private List<Node> parseAll() throws ScriptException {
            List<Node> nodes = this.parseBlock(0, false);
            if (this.pos < this.lines.size()) {
                Line line = this.lines.get(this.pos);
                throw new ScriptException("line " + line.line + ": unexpected '" + line.tokens.get(0) + "'");
            }
            return nodes;
        }

        private List<Node> parseBlock(int depth, boolean expectClose) throws ScriptException {
            if (depth > 32) {
                throw new ScriptException("block nesting too deep");
            }
            List<Node> nodes = new ArrayList<>();
            while (this.pos < this.lines.size()) {
                Line line = this.lines.get(this.pos);
                List<String> tokens = line.tokens;
                String first = tokens.get(0).toLowerCase(Locale.ROOT);
                if (first.equals("}")) {
                    if (!expectClose) {
                        throw new ScriptException("line " + line.line + ": unexpected '}'");
                    }
                    this.pos++;
                    return nodes;
                }
                if (first.equals("elif") || first.equals("else")) {
                    throw new ScriptException("line " + line.line + ": '" + first + "' without matching 'if'");
                }
                switch (first) {
                    case "loop" -> nodes.add(this.parseLoop(depth));
                    case "if" -> nodes.add(this.parseIf(depth));
                    case "while" -> nodes.add(this.parseWhile(depth));
                    case "fork" -> nodes.add(this.parseFork(depth));
                    case "break" -> {
                        this.pos++;
                        nodes.add(new BreakNode(line.line));
                    }
                    case "continue" -> {
                        this.pos++;
                        nodes.add(new ContinueNode(line.line));
                    }
                    case "include" -> {
                        this.pos++;
                        this.parseInclude(nodes, line);
                    }
                    default -> {
                        this.pos++;
                        nodes.add(new LineNode(tokens, line.line));
                    }
                }
            }
            if (expectClose) {
                throw new ScriptException("unclosed block (missing '}')");
            }
            return nodes;
        }

        private LoopNode parseLoop(int depth) throws ScriptException {
            Line line = this.lines.get(this.pos);
            List<String> tokens = line.tokens;
            if (tokens.size() < 3 || !tokens.get(tokens.size() - 1).equals("{")) {
                throw new ScriptException("line " + line.line + ": usage: loop <count> [as <var>] {");
            }
            String countText;
            String loopVar = null;
            if (tokens.size() == 3) {
                countText = tokens.get(1);
            } else if (tokens.size() == 5 && tokens.get(2).equalsIgnoreCase("as")) {
                countText = tokens.get(1);
                loopVar = tokens.get(3);
                if (loopVar.isBlank()) {
                    throw new ScriptException("line " + line.line + ": empty loop variable name");
                }
            } else {
                throw new ScriptException("line " + line.line + ": usage: loop <count> [as <var>] {");
            }
            if (!countText.contains("${")) {
                try {
                    if (Integer.parseInt(countText) <= 0) {
                        throw new ScriptException("line " + line.line + ": loop count must be > 0");
                    }
                } catch (NumberFormatException e) {
                    throw new ScriptException("line " + line.line + ": invalid loop count " + countText);
                }
            }
            this.pos++;
            List<Node> children = this.parseBlock(depth + 1, true);
            return new LoopNode(countText, loopVar, children, line.line);
        }

        private IfNode parseIf(int depth) throws ScriptException {
            Line header = this.lines.get(this.pos);
            List<String> tokens = header.tokens;
            if (tokens.size() < 3 || !tokens.get(tokens.size() - 1).equals("{")) {
                throw new ScriptException("line " + header.line + ": usage: if <condition> {");
            }
            List<IfBranch> branches = new ArrayList<>();
            List<String> cond = new ArrayList<>(tokens.subList(1, tokens.size() - 1));
            this.pos++;
            branches.add(new IfBranch(cond, this.parseBlock(depth + 1, true), header.line));
            List<Node> elseBody = List.of();
            while (this.pos < this.lines.size()) {
                Line next = this.lines.get(this.pos);
                String first = next.tokens.get(0).toLowerCase(Locale.ROOT);
                if (first.equals("elif")) {
                    List<String> nt = next.tokens;
                    if (nt.size() < 3 || !nt.get(nt.size() - 1).equals("{")) {
                        throw new ScriptException("line " + next.line + ": usage: elif <condition> {");
                    }
                    List<String> c = new ArrayList<>(nt.subList(1, nt.size() - 1));
                    this.pos++;
                    branches.add(new IfBranch(c, this.parseBlock(depth + 1, true), next.line));
                    continue;
                }
                if (first.equals("else")) {
                    List<String> nt = next.tokens;
                    if (nt.size() != 2 || !nt.get(1).equals("{")) {
                        throw new ScriptException("line " + next.line + ": usage: else {");
                    }
                    this.pos++;
                    elseBody = this.parseBlock(depth + 1, true);
                }
                break;
            }
            return new IfNode(branches, elseBody, header.line);
        }

        private WhileNode parseWhile(int depth) throws ScriptException {
            Line header = this.lines.get(this.pos);
            List<String> tokens = header.tokens;
            if (tokens.size() < 3 || !tokens.get(tokens.size() - 1).equals("{")) {
                throw new ScriptException("line " + header.line + ": usage: while <condition> {");
            }
            List<String> cond = new ArrayList<>(tokens.subList(1, tokens.size() - 1));
            this.pos++;
            List<Node> body = this.parseBlock(depth + 1, true);
            return new WhileNode(cond, body, header.line);
        }

        private ForkNode parseFork(int depth) throws ScriptException {
            Line header = this.lines.get(this.pos);
            List<String> tokens = header.tokens;
            if (tokens.size() != 3 || !tokens.get(2).equals("{")) {
                throw new ScriptException("line " + header.line + ": usage: fork <label> {");
            }
            String label = tokens.get(1);
            if (!label.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                throw new ScriptException("line " + header.line + ": invalid fork label '" + label + "'");
            }
            if (!this.branchLabels.add(label)) {
                throw new ScriptException("line " + header.line + ": duplicate fork label '" + label + "'");
            }
            this.pos++;
            List<Node> body = this.parseBlock(depth + 1, true);
            Assembler branchAsm = new Assembler();
            emitNodes(body, branchAsm, new ArrayDeque<>());
            if (branchAsm.ops.size() > MAX_OPS) {
                throw new ScriptException("line " + header.line + ": fork branch '" + label + "' too long");
            }
            this.branches.put(label, branchAsm.ops);
            return new ForkNode(label, header.line);
        }

        private void parseInclude(List<Node> out, Line line) throws ScriptException {
            List<String> tokens = line.tokens;
            if (tokens.size() != 2) {
                throw new ScriptException("line " + line.line + ": usage: include <file>");
            }
            if (this.resolver == null) {
                throw new ScriptException("line " + line.line + ": include is not available in this context");
            }
            String file = tokens.get(1);
            if (this.includeStack.size() >= MAX_INCLUDE_DEPTH) {
                throw new ScriptException("line " + line.line + ": include nesting too deep (max " + MAX_INCLUDE_DEPTH + ")");
            }
            if (this.includeStack.contains(file)) {
                throw new ScriptException("line " + line.line + ": circular include: "
                        + String.join(" -> ", this.includeStack) + " -> " + file);
            }
            String source = this.resolver.resolve(file);
            this.includeStack.addLast(file);
            try {
                Parser sub = new Parser(source.lines().toList(), this.resolver, this.includeStack,
                        this.branches, this.branchLabels);
                out.addAll(sub.parseAll());
            } finally {
                this.includeStack.removeLast();
            }
        }
    }

    // ------------------------------------------------------------------
    // 编译：AST → 带跳转地址的扁平指令
    // ------------------------------------------------------------------

    private static final class Assembler {
        private final List<ScriptOp> ops = new ArrayList<>();
        private int loopSeq;

        int emit(ScriptOp op) throws ScriptException {
            if (this.ops.size() >= MAX_OPS) {
                throw new ScriptException("script too long (over " + MAX_OPS + " ops)");
            }
            this.ops.add(op);
            return this.ops.size() - 1;
        }

        void patch(int opIndex, int targetPc) {
            ScriptOp op = this.ops.get(opIndex);
            this.ops.set(opIndex, new ScriptOp(op.type(), op.args(), op.line(), targetPc, op.cond()));
        }

        String nextLoopCounter(int line) {
            return "__efp_loop_" + (this.loopSeq++) + "_" + line;
        }
    }

    private static final class LoopCtx {
        final List<Integer> breakPatches = new ArrayList<>();
        final List<Integer> continuePatches = new ArrayList<>();
        final int continueTarget; // -1 表示 continue 目标未知（如运行时计数 loop 的尾部）

        LoopCtx(int continueTarget) {
            this.continueTarget = continueTarget;
        }
    }

    private static void emitNodes(List<Node> nodes, Assembler asm, Deque<LoopCtx> loops) throws ScriptException {
        for (Node node : nodes) {
            if (node instanceof LineNode lineNode) {
                asm.emit(toOp(lineNode));
            } else if (node instanceof LoopNode loopNode) {
                emitLoop(loopNode, asm, loops);
            } else if (node instanceof IfNode ifNode) {
                List<Integer> endJumps = new ArrayList<>();
                for (IfBranch branch : ifNode.branches()) {
                    int ifFalse = asm.emit(new ScriptOp(OpType.JUMP_IF_FALSE, List.of(), branch.line(), -1, branch.cond()));
                    emitNodes(branch.body(), asm, loops);
                    endJumps.add(asm.emit(new ScriptOp(OpType.JUMP, List.of(), branch.line(), -1, List.of())));
                    asm.patch(ifFalse, asm.ops.size());
                }
                if (!ifNode.elseBody().isEmpty()) {
                    emitNodes(ifNode.elseBody(), asm, loops);
                }
                int end = asm.ops.size();
                for (int jump : endJumps) {
                    asm.patch(jump, end);
                }
            } else if (node instanceof WhileNode whileNode) {
                int start = asm.ops.size();
                int ifFalse = asm.emit(new ScriptOp(OpType.JUMP_IF_FALSE, List.of(), whileNode.line(), -1, whileNode.cond()));
                LoopCtx ctx = new LoopCtx(start);
                loops.push(ctx);
                emitNodes(whileNode.body(), asm, loops);
                asm.emit(new ScriptOp(OpType.JUMP, List.of(), whileNode.line(), start, List.of()));
                int end = asm.ops.size();
                asm.patch(ifFalse, end);
                for (int jump : ctx.breakPatches) {
                    asm.patch(jump, end);
                }
                loops.pop();
            } else if (node instanceof ForkNode forkNode) {
                asm.emit(new ScriptOp(OpType.FORK, List.of(forkNode.label()), forkNode.line()));
            } else if (node instanceof BreakNode breakNode) {
                if (loops.isEmpty()) {
                    throw new ScriptException("line " + breakNode.line() + ": 'break' outside loop");
                }
                loops.peek().breakPatches.add(asm.emit(new ScriptOp(OpType.JUMP, List.of(), breakNode.line(), -1, List.of())));
            } else if (node instanceof ContinueNode continueNode) {
                if (loops.isEmpty()) {
                    throw new ScriptException("line " + continueNode.line() + ": 'continue' outside loop");
                }
                LoopCtx ctx = loops.peek();
                if (ctx.continueTarget >= 0) {
                    asm.emit(new ScriptOp(OpType.JUMP, List.of(), continueNode.line(), ctx.continueTarget, List.of()));
                } else {
                    ctx.continuePatches.add(asm.emit(new ScriptOp(OpType.JUMP, List.of(), continueNode.line(), -1, List.of())));
                }
            } else {
                throw new ScriptException("internal: unknown node " + node);
            }
        }
    }

    private static void emitLoop(LoopNode loopNode, Assembler asm, Deque<LoopCtx> loops) throws ScriptException {
        String counter = asm.nextLoopCounter(loopNode.line());
        asm.emit(new ScriptOp(OpType.SET, List.of(counter, "0"), loopNode.line()));
        int condPc = asm.ops.size();
        int ifFalse = asm.emit(new ScriptOp(OpType.JUMP_IF_FALSE, List.of(), loopNode.line(), -1,
                List.of("var", counter, "<", loopNode.countText())));
        LoopCtx ctx = new LoopCtx(-1);
        loops.push(ctx);
        if (loopNode.loopVar() != null) {
            asm.emit(new ScriptOp(OpType.SET, List.of(loopNode.loopVar(), "${" + counter + "}"), loopNode.line()));
        }
        emitNodes(loopNode.children(), asm, loops);
        int contPc = asm.ops.size();
        for (int jump : ctx.continuePatches) {
            asm.patch(jump, contPc);
        }
        asm.emit(new ScriptOp(OpType.CALC, List.of(counter, "${" + counter + "}", "+", "1"), loopNode.line()));
        asm.emit(new ScriptOp(OpType.JUMP, List.of(), loopNode.line(), condPc, List.of()));
        int end = asm.ops.size();
        asm.patch(ifFalse, end);
        for (int jump : ctx.breakPatches) {
            asm.patch(jump, end);
        }
        loops.pop();
    }

    private static ScriptOp toOp(LineNode node) throws ScriptException {
        List<String> tokens = node.tokens;
        String first = tokens.get(0).toLowerCase(Locale.ROOT);
        List<String> args = tokens.subList(1, tokens.size());
        switch (first) {
            case "wait": {
                requireArgs(args, 1, node.line, "wait <ticks> [fast]");
                if (args.size() == 2 && args.get(1).equalsIgnoreCase("fast")) {
                    return new ScriptOp(OpType.WAIT_FAST, List.of(args.get(0)), node.line);
                }
                if (args.size() != 1) {
                    throw new ScriptException("line " + node.line + ": usage: wait <ticks> [fast]");
                }
                return new ScriptOp(OpType.WAIT, args, node.line);
            }
            case "say":
                return new ScriptOp(OpType.SAY, args, node.line);
            case "log":
                return new ScriptOp(OpType.LOG, args, node.line);
            case "stop":
                return new ScriptOp(OpType.STOP, List.of(), node.line);
            case "tick": {
                requireArgs(args, 1, node.line,
                        "tick freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status");
                return new ScriptOp(OpType.TICK, args, node.line);
            }
            case "clearevents":
                return new ScriptOp(OpType.CLEAR_EVENTS, List.of(), node.line);
            case "trigger": {
                requireArgs(args, 1, node.line, "trigger randomtick <x y z> [times] | tiletick <x y z> <blockId|auto> [delay]"
                        + " | blockevent <x y z> <blockId|auto> <eventId> <eventParam> | update <x y z> [block|state|light]"
                        + " | removeentity <selector>");
                return new ScriptOp(OpType.TRIGGER, args, node.line);
            }
            case "snapshot": {
                requireArgs(args, 1, node.line,
                        "snapshot save <name> <x1 y1 z1> <x2 y2 z2> | snapshot clear <name> | snapshot list");
                return new ScriptOp(OpType.SNAPSHOT, args, node.line);
            }
            case "events": {
                if (args.size() == 1 && args.get(0).equalsIgnoreCase("clear")) {
                    return new ScriptOp(OpType.CLEAR_EVENTS, List.of(), node.line);
                }
                throw new ScriptException("line " + node.line + ": usage: clearevents  (or: events clear)");
            }
            case "join": {
                requireArgs(args, 1, node.line, "join <label> [timeout <ticks>]");
                return new ScriptOp(OpType.JOIN, args, node.line);
            }
            case "server":
                return new ScriptOp(OpType.SERVER_CMD, args, node.line);
            case "spawn":
                if (args.isEmpty()) {
                    throw new ScriptException("line " + node.line
                            + ": usage: spawn <name> [at x y z] [facing yaw pitch] [in <gamemode|dimension>]");
                }
                return new ScriptOp(OpType.SPAWN, args, node.line);
            case "despawn":
                if (args.isEmpty()) {
                    throw new ScriptException("line " + node.line + ": usage: despawn <name>");
                }
                return new ScriptOp(OpType.DESPAWN, args, node.line);
            case "assert":
                return new ScriptOp(OpType.ASSERT_SERVER, args, node.line);
            case "set":
                requireArgs(args, 2, node.line, "set <name> <value...>");
                return new ScriptOp(OpType.SET, args, node.line);
            case "calc":
                requireArgs(args, 2, node.line, "calc <name> <expression...>");
                return new ScriptOp(OpType.CALC, args, node.line);
            case "capture":
                requireArgs(args, 2, node.line, "capture <var> <player> <field>"
                        + " | capture <var> e:<selector> <field>"
                        + " | capture <var> block <x> <y> <z> <nbtPath>"
                        + " | capture <var> container <x> <y> <z> <slot>"
                        + " | capture <var> event <type> count|last [field]"
                        + " | capture <var> mspt|tps"
                        + " | capture <var> raycast <x1 y1 z1> <x2 y2 z2> [shape] [fluid]");
                return new ScriptOp(OpType.CAPTURE, args, node.line);
            case "waituntil":
                requireArgs(args, 1, node.line, "waituntil <player> <condition...>"
                        + " | waituntil block|blocknbt|entity|container|var|event <condition...> [timeout ticks]");
                return new ScriptOp(OpType.WAIT_UNTIL, args, node.line);
            case "require": {
                if (args.size() < 2 || !args.get(0).equalsIgnoreCase("mod")) {
                    throw new ScriptException("line " + node.line + ": usage: require mod <modId>");
                }
                return new ScriptOp(OpType.REQUIRE_MOD, List.of(args.get(1)), node.line);
            }
            default:
                if (tokens.size() < 2) {
                    throw new ScriptException("line " + node.line + ": unknown statement '" + first + "'");
                }
                // 玩家作用域 waituntil: <player> waituntil <condition...>
                if (tokens.get(1).equalsIgnoreCase("waituntil") && tokens.size() >= 3) {
                    List<String> waitArgs = new ArrayList<>();
                    waitArgs.add(tokens.get(0));
                    waitArgs.addAll(tokens.subList(2, tokens.size()));
                    return new ScriptOp(OpType.WAIT_UNTIL, waitArgs, node.line);
                }
                return new ScriptOp(OpType.PLAYER, tokens, node.line);
        }
    }

    private static void requireArgs(List<String> args, int count, int line, String usage) throws ScriptException {
        if (args.size() < count) {
            throw new ScriptException("line " + line + ": usage: " + usage);
        }
    }

    /**
     * 按空白切分，支持 "双引号" / '单引号' 字符串（仅 token 起始处作为定界符，
     * 以便保留 SNBT 参数中的引号），支持行内 # 注释。
     */
    public static List<String> tokenize(String raw) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inToken = false;
        char quote = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (quote != 0) {
                if (c == '\\' && i + 1 < raw.length() && raw.charAt(i + 1) == quote) {
                    current.append(quote);
                    i++;
                } else if (c == quote) {
                    quote = 0;
                } else {
                    current.append(c);
                }
                inToken = true;
                continue;
            }
            if ((c == '"' || c == '\'') && !inToken) {
                // 仅当引号出现在 token 起始位置时作为字符串定界符；
                // token 中间的引号保留（SNBT 参数如 {display:{Name:'{"text":"X"}'}}）。
                quote = c;
                inToken = true;
                continue;
            }
            if (c == '#') {
                break;
            }
            if (Character.isWhitespace(c)) {
                if (inToken) {
                    tokens.add(current.toString());
                    current.setLength(0);
                    inToken = false;
                }
                continue;
            }
            current.append(c);
            inToken = true;
        }
        if (inToken) {
            tokens.add(current.toString());
        }
        return tokens;
    }
}
