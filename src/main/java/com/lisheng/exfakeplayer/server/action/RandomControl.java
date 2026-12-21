package com.lisheng.exfakeplayer.server.action;

import com.lisheng.exfakeplayer.api.ActionResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

import java.lang.reflect.Field;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 测试专用随机控制：直接改写 {@link ServerLevel#getRandom()} 的 LCG 内部种子（AtomicLong），
 * 使下一次 nextDouble() 可控。
 *
 * <p>不引入 Mixin；按字段类型（AtomicLong）反射，兼容生产 SRG 运行时。
 * 仅适用于原版 Legacy/ThreadSafeLegacy 随机源；其他模组替换的 RandomSource 会明确报错。</p>
 */
public final class RandomControl {

    private static final long MULTIPLIER = 25214903917L;
    private static final long ADDEND = 11L;
    private static final long MASK = (1L << 48) - 1;

    private RandomControl() {
    }

    private static AtomicLong seedOf(RandomSource random) {
        for (Class<?> type = random.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (AtomicLong.class.isAssignableFrom(field.getType())) {
                    try {
                        field.setAccessible(true);
                        Object value = field.get(random);
                        if (value instanceof AtomicLong atomic) {
                            return atomic;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return null;
    }

    private static long nextState(long state) {
        return (state * MULTIPLIER + ADDEND) & MASK;
    }

    /**
     * 模拟 BitRandomSource.nextDouble()：((next(26) << 27) + next(27)) * 2^-53。
     */
    private static double firstDouble(long initialState) {
        long s1 = nextState(initialState);
        int first = (int) (s1 >>> 22);
        long s2 = nextState(s1);
        int second = (int) (s2 >>> 21);
        return ((long) first << 27 | (long) second) * 0x1.0p-53;
    }

    public static ActionResult seed(ServerLevel level, long seed) {
        AtomicLong state = seedOf(level.getRandom());
        if (state == null) {
            return ActionResult.failed("level random is not a vanilla LCG source ("
                    + level.getRandom().getClass().getSimpleName() + "); cannot seed");
        }
        state.set((seed ^ MULTIPLIER) & MASK);
        return ActionResult.success("level random seeded: seed=" + seed
                + " state=" + state.get());
    }

    /**
     * 让下一次 nextDouble() 返回接近 target 的值（容差 1e-4 内；找不到则用最接近的种子）。
     */
    public static ActionResult nextDouble(ServerLevel level, double target) {
        if (!(target >= 0.0D) || target >= 1.0D || !Double.isFinite(target)) {
            return ActionResult.failed("random target must be in [0, 1), got: " + target);
        }
        AtomicLong state = seedOf(level.getRandom());
        if (state == null) {
            return ActionResult.failed("level random is not a vanilla LCG source ("
                    + level.getRandom().getClass().getSimpleName() + "); cannot control");
        }
        long bestState = -1L;
        double bestValue = 0.0D;
        double bestDelta = Double.MAX_VALUE;
        for (long candidate = 0L; candidate < 4_000_000L; candidate++) {
            double value = firstDouble(candidate);
            double delta = Math.abs(value - target);
            if (delta < bestDelta) {
                bestDelta = delta;
                bestState = candidate;
                bestValue = value;
                if (delta < 1e-4D) {
                    break;
                }
            }
        }
        if (bestState < 0L) {
            return ActionResult.failed("could not find a seed for target " + target);
        }
        state.set(bestState);
        return ActionResult.success(String.format(Locale.ROOT,
                "level random next nextDouble ≈ %.6f (target %.6f, delta %.6f, state=%d)",
                bestValue, target, bestDelta, bestState),
                java.util.Map.of("predicted", bestValue, "target", target, "state", bestState));
    }
}
