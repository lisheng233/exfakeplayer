package com.lisheng.exfakeplayer.server.integration;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin;
import com.lisheng.exfakeplayer.api.test.TestContext;
import com.lisheng.exfakeplayer.api.test.TestExtensions;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * fabaokuozhan（法宝）测试扩展插件：把原硬编码的 fabao 动作/capture/断言迁移到 SPI。
 * 模组未加载时由 PluginManager 跳过注册；动作内部也有 "mod not loaded" 兜底。
 */
public final class FabaoTestPlugin implements ExFakePlayerTestPlugin {

    @Override
    public String id() {
        return "exfakeplayer-fabao";
    }

    @Override
    public void register(TestExtensions extensions) {
        extensions.action("fabao", this::handleFabao)
                // 兼容旧脚本的扁平动作名
                .action("fabaobind", (ctx, args) -> withPlayer(ctx, FabaoIntegration::bind))
                .action("fabaounbind", (ctx, args) -> withPlayer(ctx, FabaoIntegration::unbind))
                .action("fabaostatus", (ctx, args) -> withPlayer(ctx, FabaoIntegration::status))
                .assertion("fabao", this::assertFabao)
                .capture("fabao:", (ctx, key) -> {
                    ServerPlayer player = ctx.player();
                    if (player == null) {
                        throw new IllegalStateException("fabao capture requires a fake player");
                    }
                    try {
                        return FabaoIntegration.capture(player, key);
                    } catch (ClassNotFoundException e) {
                        throw new IllegalStateException("fabaokuozhan mod not loaded");
                    } catch (Throwable t) {
                        throw new IllegalStateException("fabao capture failed: " + t, t);
                    }
                });
    }

    private ActionResult handleFabao(TestContext context, List<String> args) {
        if (args.isEmpty()) {
            return ActionResult.failed("usage: fabao <bind|unbind|status>");
        }
        ServerPlayer player = context.player();
        if (player == null) {
            return ActionResult.failed("fabao action requires a fake player");
        }
        return switch (args.get(0).toLowerCase(Locale.ROOT)) {
            case "bind" -> FabaoIntegration.bind(player);
            case "unbind" -> FabaoIntegration.unbind(player);
            case "status" -> FabaoIntegration.status(player);
            default -> ActionResult.failed("usage: fabao <bind|unbind|status>");
        };
    }

    private ActionResult withPlayer(TestContext context,
                                    java.util.function.Function<ServerPlayer, ActionResult> action) {
        ServerPlayer player = context.player();
        if (player == null) {
            return ActionResult.failed("this action requires a fake player");
        }
        return action.apply(player);
    }

    /**
     * assert fabao bound &lt;player&gt; | assert fabao stage &lt;player&gt; &lt;op&gt; &lt;value&gt;
     * | assert fabao item &lt;player&gt; &lt;itemId&gt;
     */
    private ActionResult assertFabao(TestContext context, List<String> args) {
        if (args.size() < 2) {
            return ActionResult.failed("usage: assert fabao bound <player>"
                    + " | assert fabao stage <player> <op> <value> | assert fabao item <player> <itemId>");
        }
        String what = args.get(0).toLowerCase(Locale.ROOT);
        ServerPlayer target = context.server().getPlayerList().getPlayerByName(args.get(1));
        if (target == null) {
            return ActionResult.failed("no online player: " + args.get(1));
        }
        Map<String, Object> data;
        try {
            data = FabaoIntegration.readBoundFields(target);
        } catch (ClassNotFoundException e) {
            return ActionResult.failed("fabaokuozhan mod not loaded");
        } catch (Throwable t) {
            return ActionResult.failed("fabao assert error: " + t);
        }
        switch (what) {
            case "bound": {
                return data.isEmpty()
                        ? ActionResult.failed("player " + args.get(1) + " has no bound treasure")
                        : ActionResult.success("player " + args.get(1) + " bound to " + data.get("itemId"));
            }
            case "stage": {
                if (args.size() < 4) {
                    return ActionResult.failed("usage: assert fabao stage <player> <op> <value>");
                }
                double actual = toDouble(data.get("stage"));
                double expected;
                try {
                    expected = Double.parseDouble(args.get(3));
                } catch (NumberFormatException e) {
                    return ActionResult.failed("invalid stage value: " + args.get(3));
                }
                String op = args.get(2);
                boolean ok = switch (op) {
                    case ">", "above" -> actual > expected;
                    case ">=" -> actual >= expected;
                    case "<", "below" -> actual < expected;
                    case "<=" -> actual <= expected;
                    case "=", "==" -> Math.abs(actual - expected) < 1e-6D;
                    default -> false;
                };
                return ok
                        ? ActionResult.success("bound stage is " + actual + " (" + op + " " + expected + ")")
                        : ActionResult.failed("bound stage is " + actual + ", expected " + op + " " + expected);
            }
            case "item": {
                if (args.size() < 3) {
                    return ActionResult.failed("usage: assert fabao item <player> <itemId>");
                }
                String actual = String.valueOf(data.getOrDefault("itemId", ""));
                return actual.equals(args.get(2))
                        ? ActionResult.success("bound item is " + actual)
                        : ActionResult.failed("bound item is '" + actual + "', expected '" + args.get(2) + "'");
            }
            default:
                return ActionResult.failed("unknown fabao assert: " + args.get(0)
                        + " (use bound|stage|item)");
        }
    }

    private static double toDouble(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0.0D;
    }
}
