package com.example.efpplugin;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin;
import com.lisheng.exfakeplayer.api.test.TestExtensions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Locale;

/**
 * 示例测试插件：不修改 Ex Fake Player 源码，通过 SPI 注册：
 * - 动作 demoheal / demochat
 * - capture 前缀 demo:（health/name/food/x/y/z）
 * - 断言 demohealth <player> <op> <value>
 * - 夹具 demomark（把当前位置写入 pdc）
 */
public final class DemoTestPlugin implements ExFakePlayerTestPlugin {

    @Override
    public String id() {
        return "efp-plugin-demo";
    }

    @Override
    public void register(TestExtensions extensions) {
        extensions
                .action("demoheal", (context, args) -> {
                    ServerPlayer player = context.player();
                    if (player == null) {
                        return ActionResult.failed("demoheal requires a fake player");
                    }
                    float before = player.getHealth();
                    player.setHealth(player.getMaxHealth());
                    return ActionResult.success("demoheal: " + player.getName().getString()
                            + " health " + before + " -> " + player.getHealth());
                })
                .action("demochat", (context, args) -> {
                    ServerPlayer player = context.player();
                    if (player == null) {
                        return ActionResult.failed("demochat requires a fake player");
                    }
                    String text = args.isEmpty() ? "hello from efp-plugin-demo" : String.join(" ", args);
                    player.displayClientMessage(Component.literal(text), false);
                    return ActionResult.success("demo chat: " + text);
                })
                .capture("demo:", (context, key) -> {
                    ServerPlayer player = context.player();
                    if (player == null) {
                        throw new IllegalStateException("demo capture requires a fake player");
                    }
                    return switch (key.toLowerCase(Locale.ROOT)) {
                        case "health" -> Float.toString(player.getHealth());
                        case "maxhealth" -> Float.toString(player.getMaxHealth());
                        case "name" -> player.getName().getString();
                        case "food" -> Integer.toString(player.getFoodData().getFoodLevel());
                        case "x" -> Double.toString(player.getX());
                        case "y" -> Double.toString(player.getY());
                        case "z" -> Double.toString(player.getZ());
                        default -> throw new IllegalArgumentException("unknown demo capture key: " + key
                                + " (use health|maxhealth|name|food|x|y|z)");
                    };
                })
                .assertion("demohealth", (context, args) -> {
                    if (args.size() < 3) {
                        return ActionResult.failed("usage: assert demohealth <player> <op> <value>");
                    }
                    ServerPlayer target = context.server().getPlayerList().getPlayerByName(args.get(0));
                    if (target == null) {
                        return ActionResult.failed("no online player: " + args.get(0));
                    }
                    double expected;
                    try {
                        expected = Double.parseDouble(args.get(2));
                    } catch (NumberFormatException e) {
                        return ActionResult.failed("invalid health value: " + args.get(2));
                    }
                    double actual = target.getHealth();
                    boolean ok = switch (args.get(1)) {
                        case ">", "above" -> actual > expected;
                        case ">=" -> actual >= expected;
                        case "<", "below" -> actual < expected;
                        case "<=" -> actual <= expected;
                        case "=", "==" -> Math.abs(actual - expected) < 1e-3D;
                        default -> false;
                    };
                    return ok
                            ? ActionResult.success("demo health is " + actual + " (" + args.get(1) + " " + expected + ")")
                            : ActionResult.failed("demo health is " + actual + ", expected " + args.get(1) + " " + expected);
                })
                .fixture("demomark", (context, args) -> {
                    ServerPlayer player = context.player();
                    if (player == null) {
                        return ActionResult.failed("demomark fixture requires a fake player");
                    }
                    player.getPersistentData().putString("efp_demo_mark",
                            player.blockPosition().getX() + "," + player.blockPosition().getY()
                                    + "," + player.blockPosition().getZ());
                    return ActionResult.success("demomark: " + player.getPersistentData().getString("efp_demo_mark"));
                });
    }
}
