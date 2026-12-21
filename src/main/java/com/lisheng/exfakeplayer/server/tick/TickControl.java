package com.lisheng.exfakeplayer.server.tick;

import com.lisheng.exfakeplayer.api.ActionResult;

import java.util.List;
import java.util.Locale;

/**
 * Tick 时间控制（26.3 Fabric：原版 /tick 基于 TickRateManager，这里用 Mixin 直接控制 MinecraftServer，
 * 与 1.20.1 / 1.21.1 / 1.12.2 保持同一套语义，并让脚本/命令在冻结时继续推进）：
 *
 * <ul>
 *   <li>{@code freeze}：取消 {@code tickChildren}，世界/实体/方块实体全部暂停；ServerTickEvent 与脚本仍推进；</li>
 *   <li>{@code step N}：冻结状态下放行 N 个 tick（逐 tick 步进，适合精确时序断言）；</li>
 *   <li>{@code sprint}：不等待、尽可能快地连续执行 tick（逻辑仍是逐 tick 推进）；</li>
 *   <li>{@code rate <tps>}：修改目标 tick 周期（默认 20 TPS = 50ms/tick，范围 1–10000）。</li>
 * </ul>
 *
 * <p>所有方法都只在服务端主线程调用；字段使用 volatile 以便脚本/命令线程读取状态。</p>
 */
public final class TickControl {

    public static final float DEFAULT_RATE = 20.0F;
    public static final float MIN_RATE = 1.0F;
    public static final float MAX_RATE = 10000.0F;

    private static volatile boolean frozen;
    private static volatile int stepBudget;
    private static volatile boolean sprinting;
    private static volatile float tickRate = DEFAULT_RATE;
    /** 自定义速率 / 快进退出后，通知混入在下一个 waitUntilNextTick 处把原版 nextTickTime 重置到当前时间 */
    private static volatile boolean scheduleReset;
    /** 自定义速率模式下的下一个 tick 截止时间（毫秒，主线程使用） */
    private static long nextDeadline;
    /** 本 tick 开始时是否处于"世界可 tick"状态（冻结且无步进预算时为 false） */
    private static volatile boolean tickActive = true;

    private TickControl() {
    }

    public static synchronized void reset() {
        frozen = false;
        stepBudget = 0;
        sprinting = false;
        tickRate = DEFAULT_RATE;
        scheduleReset = false;
        nextDeadline = 0L;
        tickActive = true;
    }

    // ------------------------------------------------------------------
    // 控制
    // ------------------------------------------------------------------

    public static synchronized boolean freeze(boolean on) {
        if (frozen != on || on) {
            // 进入冻结（或重复冻结）时清空遗留的步进预算
            stepBudget = 0;
        }
        frozen = on;
        return frozen;
    }

    public static boolean isFrozen() {
        return frozen;
    }

    public static synchronized int step(int ticks) {
        if (ticks <= 0) {
            throw new IllegalArgumentException("step ticks must be > 0");
        }
        stepBudget += ticks;
        return stepBudget;
    }

    public static int stepBudget() {
        return stepBudget;
    }

    public static synchronized boolean setSprinting(boolean on) {
        sprinting = on;
        if (!on) {
            scheduleReset = true;
        }
        return sprinting;
    }

    public static boolean isSprinting() {
        return sprinting;
    }

    public static synchronized float setTickRate(float rate) {
        float clamped = Math.max(MIN_RATE, Math.min(MAX_RATE, rate));
        tickRate = clamped;
        nextDeadline = 0L;
        if (Math.abs(clamped - DEFAULT_RATE) < 1e-4F) {
            scheduleReset = true;
        }
        return clamped;
    }

    public static float tickRate() {
        return tickRate;
    }

    public static boolean isCustomRate() {
        return Math.abs(tickRate - DEFAULT_RATE) > 1e-4F;
    }

    /** 一次完整复位：取消快进、恢复 20 TPS、解除冻结。 */
    public static synchronized void stopAll() {
        frozen = false;
        stepBudget = 0;
        sprinting = false;
        tickRate = DEFAULT_RATE;
        nextDeadline = 0L;
        scheduleReset = true;
    }

    public static String statusLine() {
        String state = frozen ? "frozen" : "running";
        return "tick state=" + state + " step=" + stepBudget + " sprint=" + sprinting
                + " rate=" + String.format(Locale.ROOT, "%.1f", tickRate) + "tps";
    }

    /**
     * 统一入口（命令 /efp tick 与脚本 tick 语句共用）：
     * freeze | unfreeze | step &lt;n&gt; | rate &lt;tps&gt; | sprint | unsprint | stop | status
     */
    public static ActionResult handle(List<String> args) {
        if (args.isEmpty()) {
            return ActionResult.failed("usage: tick freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status");
        }
        String sub = args.get(0).toLowerCase(Locale.ROOT);
        switch (sub) {
            case "freeze":
                freeze(true);
                return ActionResult.success("tick frozen (world ticking paused; scripts keep running)");
            case "unfreeze":
                freeze(false);
                return ActionResult.success("tick unfrozen");
            case "step": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: tick step <ticks>");
                }
                int ticks;
                try {
                    ticks = Integer.parseInt(args.get(1));
                } catch (NumberFormatException e) {
                    return ActionResult.failed("invalid step ticks: " + args.get(1));
                }
                if (ticks <= 0) {
                    return ActionResult.failed("step ticks must be > 0");
                }
                if (!isFrozen()) {
                    return ActionResult.failed("tick is not frozen; run 'tick freeze' before 'tick step <n>'");
                }
                int budget = step(ticks);
                return ActionResult.success("stepping " + ticks + " tick(s) (remaining budget=" + budget + ")");
            }
            case "rate": {
                if (args.size() < 2) {
                    return ActionResult.failed("usage: tick rate <tps> (1-10000)");
                }
                float rate;
                try {
                    rate = Float.parseFloat(args.get(1));
                } catch (NumberFormatException e) {
                    return ActionResult.failed("invalid tick rate: " + args.get(1));
                }
                if (Float.isNaN(rate) || Float.isInfinite(rate) || rate < MIN_RATE || rate > MAX_RATE) {
                    return ActionResult.failed("tick rate must be between " + (int) MIN_RATE + " and " + (int) MAX_RATE + " tps");
                }
                float applied = setTickRate(rate);
                return ActionResult.success("tick rate " + String.format(Locale.ROOT, "%.1f", applied)
                        + "tps (period " + tickPeriodMs() + "ms)");
            }
            case "sprint":
            case "warp":
                setSprinting(true);
                return ActionResult.success("tick sprint enabled (running as fast as possible; use 'tick stop' or 'tick unsprint')");
            case "unsprint":
                setSprinting(false);
                return ActionResult.success("tick sprint disabled");
            case "stop":
                stopAll();
                return ActionResult.success("tick control reset (running, rate=20tps, no sprint)");
            case "status":
                return ActionResult.success(statusLine() + " period=" + tickPeriodMs() + "ms");
            default:
                return ActionResult.failed("unknown tick subcommand: " + sub
                        + " (use freeze|unfreeze|step|rate|sprint|unsprint|stop|status)");
        }
    }

    // ------------------------------------------------------------------
    // 混入钩子
    // ------------------------------------------------------------------

    /**
     * ServerTickEvent START 阶段调用：计算并记录本 tick 是否允许驱动假玩家。
     * 注意必须在混入消费 stepBudget 之前调用（START 事件在 tickChildren 之前）。
     */
    public static boolean beginTick() {
        boolean active = !frozen || stepBudget > 0;
        tickActive = active;
        return active;
    }

    /** 本 tick 是否允许驱动假玩家（与 beginTick 结果一致，供 tickPost 使用）。 */
    public static boolean tickActive() {
        return tickActive;
    }

    /**
     * 混入 {@code MinecraftServer#tickChildren} HEAD：冻结且没有步进预算时返回 false（取消世界 tick）。
     * 有预算时消费 1 个并放行。
     */
    public static boolean allowTickChildren() {
        if (!frozen) {
            return true;
        }
        if (stepBudget > 0) {
            stepBudget--;
            return true;
        }
        return false;
    }

    /** 自定义速率模式：推进并返回下一个 tick 的截止时间（毫秒）。 */
    public static synchronized long nextDeadline(long now, long periodMs) {
        if (nextDeadline <= 0L || nextDeadline < now - 1000L) {
            nextDeadline = now + periodMs;
        } else {
            nextDeadline += periodMs;
            if (nextDeadline < now) {
                nextDeadline = now + periodMs;
            }
        }
        return nextDeadline;
    }

    public static long tickPeriodMs() {
        return isCustomRate() ? Math.max(1L, Math.round(1000.0D / tickRate)) : 50L;
    }

    public static boolean consumeScheduleReset() {
        boolean value = scheduleReset;
        scheduleReset = false;
        return value;
    }
}
