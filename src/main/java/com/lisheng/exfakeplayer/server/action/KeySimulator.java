package com.lisheng.exfakeplayer.server.action;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.api.FakeKey;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.world.entity.player.Input;
import net.minecraft.server.level.ServerPlayer;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;

/**
 * 人类按键模拟器。
 *
 * 移动类按键（WASD/跳跃/潜行/疾跑）在服务端 tick 前写入玩家输入状态，
 * 由服务端物理（Player#travel / aiStep）驱动真实移动；
 * 动作类按键（攻击/使用/丢弃/交换副手）通过真实 Serverbound 数据包注入。
 */
public final class KeySimulator {

    private final FakePlayerController controller;
    private final EnumSet<FakeKey> held = EnumSet.noneOf(FakeKey.class);
    private final Map<FakeKey, ActionScheduler.Task> holdTasks = new EnumMap<>(FakeKey.class);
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

    public ActionResult press(FakeKey key, int times, int intervalTicks) {
        if (times <= 0) {
            return ActionResult.failed("times must be > 0");
        }
        if (times == 1) {
            return this.tap(key);
        }
        this.controller.scheduler().repeat(0, intervalTicks, times, i -> this.pressDown(key, 1), null);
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
        return ActionResult.success("all keys released");
    }

    public boolean isHeld(FakeKey key) {
        return this.held.contains(key);
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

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
