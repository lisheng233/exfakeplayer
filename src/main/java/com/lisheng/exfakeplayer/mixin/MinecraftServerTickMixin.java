package com.lisheng.exfakeplayer.mixin;

import com.lisheng.exfakeplayer.server.tick.TickControl;
import net.minecraft.Util;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

/**
 * 1.20.1 tick 时间控制：为 {@code /efp tick} 与脚本 {@code tick}/{@code wait N fast} 提供
 * freeze / step / sprint / rate 能力。
 *
 * <p>注入点只有两处：</p>
 * <ul>
 *   <li>{@code tickChildren(BooleanSupplier)} HEAD：冻结且无 step 预算时直接取消（世界/实体/方块实体不 tick，
 *       但 ServerTickEvent、脚本与命令仍按服务器循环推进）；</li>
 *   <li>{@code waitUntilNextTick()} HEAD：改写原版 {@code nextTickTime / delayedTasksMaxNextTickTime}
 *       两个调度字段，实现自定义 TPS 与无等待快进。</li>
 * </ul>
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerTickMixin {

    @Shadow
    protected long nextTickTime;

    @Shadow
    private long delayedTasksMaxNextTickTime;

    @Inject(method = "tickChildren", at = @At("HEAD"), cancellable = true)
    private void efp$tickChildren(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        if (!TickControl.allowTickChildren()) {
            ci.cancel();
        }
    }

    @Inject(method = "waitUntilNextTick", at = @At("HEAD"))
    private void efp$beforeWait(CallbackInfo ci) {
        long now = Util.getMillis();
        if (TickControl.isSprinting()) {
            // 快进：不等待，且把 nextTickTime 拉回当前时间，避免下一 tick 被原版"落后补偿/等待"拖慢
            this.nextTickTime = now;
            this.delayedTasksMaxNextTickTime = Long.MAX_VALUE;
            return;
        }
        if (TickControl.isCustomRate()) {
            long period = TickControl.tickPeriodMs();
            long deadline = TickControl.nextDeadline(now, period);
            // 下一轮 runServer 开头 nextTickTime += 50 后正好落在 deadline 附近，不会触发"Can't keep up"补偿
            this.nextTickTime = deadline - 50L;
            this.delayedTasksMaxNextTickTime = deadline;
            return;
        }
        if (TickControl.consumeScheduleReset()) {
            // 从快进 / 自定义速率回到默认 20 TPS：对齐原版调度，避免一次性追帧或长等待
            this.nextTickTime = now;
            this.delayedTasksMaxNextTickTime = now + 50L;
        }
    }
}
