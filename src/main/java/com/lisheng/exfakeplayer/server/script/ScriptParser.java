package com.lisheng.exfakeplayer.server.script;

import java.util.ArrayList;
import java.util.List;

/**
 * 脚本解析器：行式 DSL。
 *
 * 语法示例：
 * <pre>
 * # 注释
 * spawn bot1                       在脚本执行者位置生成假玩家
 * spawn bot2 at 10 64 10          指定坐标
 * wait 20                          等待 20 tick（全局）
 * server time set day              由服务器控制台执行命令
 * bot1 key hold forward 40         按住 W 40 tick
 * bot1 mine 10 63 5                完整挖掘流程
 * bot1 dump cap                    dump capability
 * bot1 assert inv minecraft:stone  断言
 *
 * # 变量与表达式
 * set targetX 10
 * calc targetX ${targetX} + 1      四则运算（+ - * / % 与括号）
 * capture px bot1 x                读取玩家字段到变量（x/y/z/yaw/pitch/health/food/slot:item/count:item/state:key）
 * capture hp e:@e[tag=boss,limit=1] health        读取实体生命值（支持原版目标选择器）
 * capture burn e:@e[tag=boss,limit=1] effect:minecraft:poison  效果剩余 tick（effectamp: 读等级）
 * capture cs block 10 64 5 ForgeData.craftSuccess 读取方块实体 NBT（点号路径、[n] 列表下标）
 * capture out container 10 64 5 6 读取容器槽位物品 id
 * assert render bot1 front ui_case 0.01   离屏渲染 + 基线对比（需 runClient 在线）
 * loop 3 as i {                    循环变量 i = 0,1,2
 *   bot1 chat iter ${i}
 * }
 *
 * # 条件等待（复用断言条件；默认 600 tick 超时）
 * bot1 waituntil pos 10 64 10 1.0 timeout 200
 * waituntil block 10 63 5 minecraft:stone timeout 100
 * waituntil blocknbt 10 64 5 ForgeData.kaishi = 0 timeout 100
 * waituntil bot1 alive timeout 100
 *
 * # 测试状态准备（P0-2）
 * bot1 useair                      不做射线，保证在空气中右键
 * bot1 sneak on                    真实 PRESS_SHIFT_KEY
 * bot1 pdset lianqi 5              持久化 NBT（自动 bool/int/long/double/string）
 * bot1 blockdata merge 10 64 5 {ForgeData:{huoyan:1}}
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
        PLAYER
    }

    public record ScriptOp(OpType type, List<String> args, int line) {
    }

    public static final class ScriptException extends Exception {
        public ScriptException(String message) {
            super(message);
        }
    }

    private sealed interface Node permits LineNode, LoopNode {
    }

    private record LineNode(List<String> tokens, int line) implements Node {
    }

    private record LoopNode(int count, String loopVar, List<Node> children, int line) implements Node {
    }

    private ScriptParser() {
    }

    public static List<ScriptOp> parse(String source) throws ScriptException {
        List<Node> nodes = new ArrayList<>();
        List<String> lines = source.lines().toList();
        int[] index = {0};
        parseBlock(lines, index, nodes, 0);
        List<ScriptOp> ops = new ArrayList<>();
        emit(nodes, ops, 20000);
        return ops;
    }

    private static void parseBlock(List<String> lines, int[] index, List<Node> out, int depth) throws ScriptException {
        if (depth > 32) {
            throw new ScriptException("loop nesting too deep");
        }
        while (index[0] < lines.size()) {
            int lineNo = index[0] + 1;
            String raw = lines.get(index[0]++);
            List<String> tokens = tokenize(raw);
            if (tokens.isEmpty()) {
                continue;
            }
            String first = tokens.get(0).toLowerCase();
            if (first.equals("}")) {
                if (depth == 0) {
                    throw new ScriptException("line " + lineNo + ": unexpected '}'");
                }
                return;
            }
            if (first.equals("loop")) {
                if (tokens.size() < 3) {
                    throw new ScriptException("line " + lineNo + ": usage: loop <count> [as <var>] {");
                }
                int count;
                try {
                    count = Integer.parseInt(tokens.get(1));
                } catch (NumberFormatException e) {
                    throw new ScriptException("line " + lineNo + ": invalid loop count " + tokens.get(1));
                }
                if (count <= 0) {
                    throw new ScriptException("line " + lineNo + ": loop count must be > 0");
                }
                int braceIndex = tokens.size() - 1;
                if (!tokens.get(braceIndex).equals("{")) {
                    throw new ScriptException("line " + lineNo + ": expected '{' after loop header");
                }
                String loopVar = null;
                if (tokens.size() >= 5 && tokens.get(2).equalsIgnoreCase("as")) {
                    loopVar = tokens.get(3);
                    if (loopVar.isBlank()) {
                        throw new ScriptException("line " + lineNo + ": empty loop variable name");
                    }
                } else if (tokens.size() != 3) {
                    throw new ScriptException("line " + lineNo + ": usage: loop <count> [as <var>] {");
                }
                List<Node> children = new ArrayList<>();
                parseBlock(lines, index, children, depth + 1);
                out.add(new LoopNode(count, loopVar, children, lineNo));
                continue;
            }
            out.add(new LineNode(tokens, lineNo));
        }
        if (depth > 0) {
            throw new ScriptException("unclosed loop block");
        }
    }

    private static void emit(List<Node> nodes, List<ScriptOp> out, int limit) throws ScriptException {
        for (Node node : nodes) {
            if (out.size() >= limit) {
                throw new ScriptException("script too long (over " + limit + " ops after loop expansion)");
            }
            if (node instanceof LineNode lineNode) {
                out.add(toOp(lineNode));
            } else if (node instanceof LoopNode loopNode) {
                for (int i = 0; i < loopNode.count; i++) {
                    if (out.size() >= limit) {
                        throw new ScriptException("script too long (over " + limit + " ops after loop expansion)");
                    }
                    if (loopNode.loopVar != null) {
                        out.add(new ScriptOp(OpType.SET, List.of(loopNode.loopVar, Integer.toString(i)), loopNode.line));
                    }
                    emit(loopNode.children, out, limit);
                }
            }
        }
    }

    private static ScriptOp toOp(LineNode node) throws ScriptException {
        List<String> tokens = node.tokens;
        String first = tokens.get(0).toLowerCase();
        List<String> args = tokens.subList(1, tokens.size());
        switch (first) {
            case "wait":
                requireArgs(args, 1, node.line, "wait <ticks>");
                return new ScriptOp(OpType.WAIT, args, node.line);
            case "say":
                return new ScriptOp(OpType.SAY, args, node.line);
            case "log":
                return new ScriptOp(OpType.LOG, args, node.line);
            case "stop":
                return new ScriptOp(OpType.STOP, List.of(), node.line);
            case "server":
                return new ScriptOp(OpType.SERVER_CMD, args, node.line);
            case "spawn":
                if (args.isEmpty()) {
                    throw new ScriptException("line " + node.line + ": usage: spawn <name> [at x y z]");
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
                requireArgs(args, 3, node.line, "capture <var> <player> <field>"
                        + " | capture <var> e:<selector> <field>"
                        + " | capture <var> block <x> <y> <z> <nbtPath>"
                        + " | capture <var> container <x> <y> <z> <slot>");
                return new ScriptOp(OpType.CAPTURE, args, node.line);
            case "waituntil":
                requireArgs(args, 1, node.line, "waituntil <player> <condition...>"
                        + " | waituntil block|blocknbt|entity|container|var <condition...> [timeout ticks]");
                return new ScriptOp(OpType.WAIT_UNTIL, args, node.line);
            case "require": {
                if (args.size() < 2 || !args.get(0).equalsIgnoreCase("mod")) {
                    throw new ScriptException("line " + node.line + ": usage: require mod <modId>");
                }
                return new ScriptOp(OpType.REQUIRE_MOD,
                        List.of(args.get(1)), node.line);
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
