package com.lisheng.exfakeplayer.server.action;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.api.FakeKey;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.world.entity.player.Input;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

/**
 * 人类按键模拟器（含 ActionPack 式持续动作）。
 *
 * <ul>
 *   <li>移动类按键（WASD/跳跃/潜行/疾跑）在服务端 tick 前写入玩家输入状态，由服务端物理驱动真实移动；</li>
 *   <li>动作类按键（攻击/使用/丢弃/交换副手）通过真实 Serverbound 数据包注入；</li>
 *   <li>{@code once}：单次动作；{@code continuous}/{@code interval <ticks>}：持续/周期动作，直到 {@code stop}。</li>
 * </ul>
 */
public final class KeySimulator {

    private final FakePlayerController controller;
    private final EnumSet<FakeKey> held = EnumSet.noneOf(FakeKey.class);
    private final Map<FakeKey, ActionScheduler.Task> holdTasks = new EnumMap<>(FakeKey.class);
    private final Map<FakeKey, ActionScheduler.Task> intervalTasks = new EnumMap<>(FakeKey.class);
    private final List<ActionScheduler.Task> ownedTasks = new ArrayList<>();
    private ActionScheduler.Task attackRepeatTask;

    public KeySimulator(FakePlayerController controller) {
        this.controller = controller;
    }

    // ------------------------------------------------------------------
    // 公共 API
    // ------------------------------------------------------------------

    public ActionResult tap(FakeKey key) {
        if (!this.controller.isAliveAndOnline()) {
            return ActionResult.failed("player is not online");
        }
        if (this.isHeld(key)) {
            this.release(key);
        }
        return this.pressDown(key, 1);
    }

    /**
     * 单次动作（Carpet ActionPack 风格）：use = 准星右键一次（实体/方块/空气），attack = 准星攻击一次，
     * 其余按键等价于 tap。
     */
    public ActionResult once(FakeKey key) {
        if (!this.controller.isAliveAndOnline()) {
            return ActionResult.failed("player is not online");
        }
        return switch (key) {
            case USE -> this.controller.actions().useRaycast();
            case ATTACK -> this.controller.actions().attackRaycast();
            default -> this.tap(key);
        };
    }

    /** 持续动作：等同于 down，一直保持（攻击每 5 tick 一次、使用保持长按）直到 {@code stop}。 */
    public ActionResult continuous(FakeKey key) {
        if (!this.controller.isAliveAndOnline()) {
            return ActionResult.failed("player is not online");
        }
        if (key == FakeKey.USE || key == FakeKey.ATTACK || key.isMovement()) {
            ActionResult result = this.down(key);
            if (!result.isOk()) {
                return result;
            }
            return ActionResult.success("continuous " + key.id() + " started (use 'stop' to end)");
        }
        return ActionResult.failed("key " + key.id() + " has no continuous mode (use once or interval <ticks>)");
    }

    /** 周期动作：每 {@code intervalTicks} tick 执行一次（首次立即执行），直到 {@code stop}。 */
    public ActionResult interval(FakeKey key, int intervalTicks) {
        if (!this.controller.isAliveAndOnline()) {
            return ActionResult.failed("player is not online");
        }
        if (intervalTicks <= 0) {
            return ActionResult.failed("interval must be > 0");
        }
        ActionScheduler.Task old = this.intervalTasks.remove(key);
        if (old != null) {
            old.cancel();
        }
        ActionScheduler.Task[] holder = new ActionScheduler.Task[1];
        holder[0] = this.controller.scheduler().repeat(0, intervalTicks, Integer.MAX_VALUE,
                i -> this.performIntervalTick(key),
                () -> this.intervalTasks.remove(key, holder[0]));
        this.intervalTasks.put(key, holder[0]);
        return ActionResult.success("interval " + key.id() + " every " + intervalTicks + "t started (use 'stop' to end)");
    }

    /**
     * 停止该假玩家的全部持续动作：松开按住的键、取消 hold/press/interval/连击任务、中止进行中的挖掘与物品使用。
     */
    public ActionResult stopAll() {
        List<String> stopped = new ArrayList<>();
        for (FakeKey key : EnumSet.copyOf(this.held)) {
            this.release(key);
            stopped.add(key.id());
        }
        for (ActionScheduler.Task task : new ArrayList<>(this.holdTasks.values())) {
            task.cancel();
        }
        this.holdTasks.clear();
        for (Map.Entry<FakeKey, ActionScheduler.Task> entry : new ArrayList<>(this.intervalTasks.entrySet())) {
            entry.getValue().cancel();
            stopped.add("interval:" + entry.getKey().id());
        }
        this.intervalTasks.clear();
        for (ActionScheduler.Task task : new ArrayList<>(this.ownedTasks)) {
            task.cancel();
        }
        if (!this.ownedTasks.isEmpty()) {
            stopped.add("press");
        }
        this.ownedTasks.clear();
        if (this.attackRepeatTask != null) {
            this.attackRepeatTask.cancel();
            this.attackRepeatTask = null;
        }
        if (this.controller.actions().activeMinePos() != null) {
            this.controller.actions().abortActiveMine("stop");
            stopped.add("mine");
        }
        if (this.controller.actions().isUsing()) {
            this.controller.actions().endUse();
            stopped.add("using");
        }
        return ActionResult.success(stopped.isEmpty() ? "nothing to stop" : "stopped: " + String.join(", ", stopped));
    }

    public ActionResult press(FakeKey key, int times, int intervalTicks) {
        if (times <= 0) {
            return ActionResult.failed("times must be > 0");
        }
        if (times == 1) {
            return this.tap(key);
        }
        ActionScheduler.Task[] holder = new ActionScheduler.Task[1];
        holder[0] = this.controller.scheduler().repeat(0, intervalTicks, times,
                i -> this.pressDown(key, 1),
                () -> this.ownedTasks.remove(holder[0]));
        this.ownedTasks.add(holder[0]);
        return ActionResult.started("pressing " + key.id() + " x" + times + " every " + intervalTicks + "t");
    }

    public ActionResult hold(FakeKey key, int ticks) {
        if (ticks <= 0) {
            return ActionResult.failed("ticks must be > 0");
        }
        ActionResult result = this.down(key);
        if (!result.isOk()) {
            return result;
        }
        ActionScheduler.Task old = this.holdTasks.remove(key);
        if (old != null) {
            old.cancel();
        }
        ActionScheduler.Task task = this.controller.scheduler().delay(ticks, () -> {
            this.holdTasks.remove(key);
            this.release(key);
        });
        this.holdTasks.put(key, task);
        return ActionResult.started("holding " + key.id() + " for " + ticks + "t");
    }

    public ActionResult down(FakeKey key) {
        if (!this.controller.isAliveAndOnline()) {
            return ActionResult.failed("player is not online");
        }
        if (key.isMovement()) {
            this.held.add(key);
            if (key == FakeKey.SNEAK) {
                this.sendSneakInput(true);
                this.controller.player().setShiftKeyDown(true);
            } else if (key == FakeKey.SPRINT) {
                this.sendSprintInput(true);
                this.sendCommand(ServerboundPlayerCommandPacket.Action.START_SPRINTING);
                this.controller.player().setSprinting(true);
            }
            return ActionResult.success("key down: " + key.id());
        }
        switch (key) {
            case ATTACK:
                this.held.add(key);
                this.startAttackHold();
                return ActionResult.success("key down: attack");
            case USE:
                this.held.add(key);
                this.controller.actions().beginUse();
                return ActionResult.success("key down: use");
            default:
                return this.performInstant(key);
        }
    }

    public ActionResult up(FakeKey key) {
        if (!this.controller.isAliveAndOnline()) {
            return ActionResult.failed("player is not online");
        }
        return this.release(key);
    }

    public ActionResult releaseAll() {
        for (FakeKey key : EnumSet.copyOf(this.held)) {
            this.release(key);
        }
        if (this.attackRepeatTask != null) {
            this.attackRepeatTask.cancel();
            this.attackRepeatTask = null;
        }
        for (ActionScheduler.Task task : this.intervalTasks.values()) {
            task.cancel();
        }
        this.intervalTasks.clear();
        for (ActionScheduler.Task task : this.ownedTasks) {
            task.cancel();
        }
        this.ownedTasks.clear();
        return ActionResult.success("all keys released");
    }

    public boolean isHeld(FakeKey key) {
        return this.held.contains(key);
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private void performIntervalTick(FakeKey key) {
        if (!this.controller.isAliveAndOnline()) {
            return;
        }
        switch (key) {
            case USE -> this.controller.actions().useRaycast();
            case ATTACK -> this.controller.actions().attackRaycast();
            case JUMP, FORWARD, BACK, LEFT, RIGHT, SNEAK, SPRINT -> this.pressDown(key, 1);
            case DROP -> this.controller.actions().drop(false);
            case DROP_ALL -> this.controller.actions().drop(true);
            case SWAP_OFFHAND -> this.controller.actions().swapOffhand();
            case SWING -> this.controller.actions().swing();
            default -> {
            }
        }
    }

    private ActionResult pressDown(FakeKey key, int releaseAfterTicks) {
        if (key.isMovement()) {
            this.down(key);
            this.controller.scheduler().delay(releaseAfterTicks, () -> this.release(key));
            return ActionResult.success("tapped " + key.id());
        }
        ActionResult result = this.down(key);
        if (result.isOk()) {
            this.controller.scheduler().delay(releaseAfterTicks, () -> this.release(key));
        }
        return result;
    }

    private ActionResult release(FakeKey key) {
        this.held.remove(key);
        ActionScheduler.Task interval = this.intervalTasks.remove(key);
        if (interval != null) {
            interval.cancel();
        }
        switch (key) {
            case SNEAK:
                this.sendSneakInput(false);
                ServerPlayer player = this.controller.player();
                player.setShiftKeyDown(false);
                break;
            case SPRINT:
                this.sendSprintInput(false);
                this.sendCommand(ServerboundPlayerCommandPacket.Action.STOP_SPRINTING);
                this.controller.player().setSprinting(false);
                break;
            case ATTACK:
                if (this.attackRepeatTask != null) {
                    this.attackRepeatTask.cancel();
                    this.attackRepeatTask = null;
                }
                break;
            case USE:
                this.controller.actions().endUse();
                break;
            default:
                break;
        }
        return ActionResult.success("key up: " + key.id());
    }

    private ActionResult performInstant(FakeKey key) {
        return switch (key) {
            case DROP -> this.controller.actions().drop(false);
            case DROP_ALL -> this.controller.actions().drop(true);
            case SWAP_OFFHAND -> this.controller.actions().swapOffhand();
            case SWING -> this.controller.actions().swing();
            case INVENTORY -> ActionResult.success("inventory screen is client-side; use /efp click to operate it");
            default -> ActionResult.failed("key " + key.id() + " is not an instant action");
        };
    }

    private void startAttackHold() {
        if (this.attackRepeatTask != null) {
            this.attackRepeatTask.cancel();
        }
        this.attackRepeatTask = this.controller.scheduler().repeat(0, 5, Integer.MAX_VALUE,
                i -> this.controller.actions().attackRaycast(), null);
    }

    /** 26.3：潜行状态通过 ServerboundPlayerInputPacket(Input.shift) 上报（无 PRESS/RELEASE_SHIFT_KEY 命令）。 */
    private void sendSneakInput(boolean sneak) {
        ServerPlayer player = this.controller.player();
        player.connection.handlePlayerInput(new ServerboundPlayerInputPacket(new Input(
                false, false, false, false, false, sneak, player.isSprinting())));
        this.controller.client().pump();
    }

    /** 26.3：疾跑状态通过 ServerboundPlayerInputPacket(Input.sprint) 上报。 */
    private void sendSprintInput(boolean sprint) {
        ServerPlayer player = this.controller.player();
        player.connection.handlePlayerInput(new ServerboundPlayerInputPacket(new Input(
                false, false, false, false, false, player.isShiftKeyDown(), sprint)));
        this.controller.client().pump();
    }

    private void sendCommand(ServerboundPlayerCommandPacket.Action action) {
        ServerPlayer player = this.controller.player();
        player.connection.handlePlayerCommand(new ServerboundPlayerCommandPacket(player, action));
        this.controller.client().pump();
    }

    /**
     * 每 tick 在服务端玩家 tick 之前应用按键状态。
     */
    public void tickPre() {
        if (!this.controller.isAliveAndOnline()) {
            return;
        }
        ServerPlayer player = this.controller.player();
        float forward = (this.held.contains(FakeKey.FORWARD) ? 1 : 0) - (this.held.contains(FakeKey.BACK) ? 1 : 0);
        float strafe = (this.held.contains(FakeKey.LEFT) ? 1 : 0) - (this.held.contains(FakeKey.RIGHT) ? 1 : 0);
        player.zza = forward;
        player.xxa = strafe;
        player.setJumping(this.held.contains(FakeKey.JUMP));
        if (this.held.contains(FakeKey.SNEAK) && !player.isShiftKeyDown()) {
            player.setShiftKeyDown(true);
        }
        if (this.held.contains(FakeKey.SPRINT) && !player.isSprinting()) {
            player.setSprinting(true);
        }
    }
}
