package com.lisheng.exfakeplayer.server.action;

import org.jspecify.annotations.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;

/**
 * 基于服务端 tick 的调度器，用于"按住 N tick"、"每 X tick 点击一次"、
 * 挖掘轮询、脚本推进等异步操作。只在服务端主线程使用。
 */
public final class ActionScheduler {

    public static final class Task {
        private int delay;
        private final int interval;
        private int remainingExecutions;
        private final Consumer<Integer> action;
        private final Runnable onDone;
        private boolean cancelled;
        private int executions;

        private Task(int delay, int interval, int executions, Consumer<Integer> action, @Nullable Runnable onDone) {
            this.delay = Math.max(0, delay);
            this.interval = Math.max(1, interval);
            this.remainingExecutions = executions;
            this.action = action;
            this.onDone = onDone;
        }

        public void cancel() {
            this.cancelled = true;
        }

        public boolean isCancelled() {
            return cancelled;
        }

        public int executions() {
            return executions;
        }
    }

    private final List<Task> tasks = new ArrayList<>();
    private final List<Task> pending = new ArrayList<>();

    /**
     * 延迟若干 tick 执行一次。
     */
    public Task delay(int delayTicks, Runnable action) {
        return this.schedule(delayTicks, 1, 1, i -> action.run(), null);
    }

    /**
     * 延迟 delayTicks 后开始执行，之后每 intervalTicks 执行一次，共 times 次。
     */
    public Task repeat(int delayTicks, int intervalTicks, int times, Consumer<Integer> action, @Nullable Runnable onDone) {
        return this.schedule(delayTicks, intervalTicks, Math.max(1, times), action, onDone);
    }

    /**
     * 每 tick 执行直到被取消（用于挖掘轮询等）。返回的 Task 可 cancel。
     */
    public Task everyTick(Consumer<Integer> action, @Nullable Runnable onDone) {
        return this.schedule(0, 1, Integer.MAX_VALUE, action, onDone);
    }

    public Task schedule(int delayTicks, int intervalTicks, int times, Consumer<Integer> action, @Nullable Runnable onDone) {
        Task task = new Task(delayTicks, intervalTicks, times, action, onDone);
        this.pending.add(task);
        return task;
    }

    public void tick() {
        if (!this.pending.isEmpty()) {
            this.tasks.addAll(this.pending);
            this.pending.clear();
        }
        if (this.tasks.isEmpty()) {
            return;
        }
        Iterator<Task> it = this.tasks.iterator();
        while (it.hasNext()) {
            Task task = it.next();
            if (task.cancelled) {
                it.remove();
                if (task.onDone != null) {
                    task.onDone.run();
                }
                continue;
            }
            if (task.delay > 0) {
                task.delay--;
                continue;
            }
            task.executions++;
            task.remainingExecutions--;
            try {
                task.action.accept(task.executions);
            } catch (Throwable t) {
                task.cancelled = true;
            }
            if (task.cancelled || task.remainingExecutions <= 0) {
                it.remove();
                if (task.onDone != null) {
                    task.onDone.run();
                }
                continue;
            }
            task.delay = task.interval - 1;
        }
    }

    public void clear() {
        this.tasks.forEach(t -> t.cancelled = true);
        this.pending.forEach(t -> t.cancelled = true);
        this.tasks.clear();
        this.pending.clear();
    }
}
