package com.lisheng.exfakeplayer.server;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.api.FakePlayerActionEvent;
import com.lisheng.exfakeplayer.server.action.ActionScheduler;
import com.lisheng.exfakeplayer.server.action.KeySimulator;
import com.lisheng.exfakeplayer.server.action.PlayerActions;
import com.lisheng.exfakeplayer.server.dump.DumpService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

/**
 * 单个虚拟玩家的控制器：持有真实 ServerPlayer、模拟客户端、tick 调度器与动作门面。
 * 玩家死亡重生后 ServerPlayer 实例会更换，这里通过 {@link #rebind()} 跟随。
 */
public final class FakePlayerController {

    public record HistoryEntry(long tick, String action, ActionResult result) {
    }

    private static final int MAX_HISTORY = 200;

    private final FakePlayerManager manager;
    private final MinecraftServer server;
    private final String name;
    private final UUID uuid;
    private final SimulatedClient client;
    private final ActionScheduler scheduler = new ActionScheduler();
    private final KeySimulator keys;
    private final PlayerActions actions;
    private final DumpService dump;
    private final Deque<HistoryEntry> history = new ArrayDeque<>();
    private ServerPlayer player;
    private boolean removed;
    private final long spawnTick;

    FakePlayerController(FakePlayerManager manager, MinecraftServer server, ServerPlayer player,
                         SimulatedClient client, String name, UUID uuid) {
        this.manager = manager;
        this.server = server;
        this.player = player;
        this.client = client;
        this.name = name;
        this.uuid = uuid;
        this.spawnTick = server.getTickCount();
        this.keys = new KeySimulator(this);
        this.actions = new PlayerActions(this);
        this.dump = new DumpService(this);
        this.client.bindPlayer(player);
    }

    public FakePlayerManager manager() {
        return manager;
    }

    public MinecraftServer server() {
        return server;
    }

    public String name() {
        return name;
    }

    public UUID uuid() {
        return uuid;
    }

    public long spawnTick() {
        return spawnTick;
    }

    public SimulatedClient client() {
        return client;
    }

    public ActionScheduler scheduler() {
        return scheduler;
    }

    public KeySimulator keys() {
        return keys;
    }

    public PlayerActions actions() {
        return actions;
    }

    public DumpService dump() {
        return dump;
    }

    public boolean isRemoved() {
        return removed;
    }

    void markRemoved() {
        this.removed = true;
    }

    /**
     * 死亡重生后 connection 上挂载新的 ServerPlayer 实例，这里同步引用。
     */
    public void rebind() {
        ServerPlayer current = this.player.connection != null ? this.player.connection.player : null;
        if (current != null && current != this.player) {
            this.player = current;
            this.client.bindPlayer(current);
        }
    }

    public ServerPlayer player() {
        this.rebind();
        return player;
    }

    public boolean isAliveAndOnline() {
        ServerPlayer p = player();
        return !removed && !p.hasDisconnected() && !client.isDisconnected();
    }

    public void tickPre() {
        if (removed) {
            return;
        }
        this.rebind();
        this.scheduler.tick();
        this.keys.tickPre();
        this.actions.tickNavigation();
        // 真实服务器中 ServerPlayer#doTick（完整物理/状态 tick）由网络连接的
        // ServerGamePacketListenerImpl#tick 驱动；没有真实 socket 时手动驱动。
        // 注意：不能调用 connection.tick()，它会把物理结果回滚到 firstGood 位置
        // （位置本应由客户端移动包权威决定，见 handleMovePlayer）。
        ServerPlayer current = player();
        if (current.isAlive() && !current.hasDisconnected()) {
            try {
                current.doTick();
            } catch (Throwable t) {
                com.lisheng.exfakeplayer.ExFakePlayerMod.LOGGER.error(
                        "Fake player {} doTick failed", this.name, t);
            }
        }
    }

    public void tickPost() {
        if (removed) {
            return;
        }
        this.client.tick(this.server.getTickCount());
        this.client.pump();
        ServerPlayer current = player();
        if (current.hasDisconnected()) {
            return;
        }
        this.actions.gui().tick();
        this.actions.vehicle().tick();
        // 模拟真实客户端的移动包：把本 tick 的物理结果回报给服务端（走 handleMovePlayer
        // 的校验与落地/坠落伤害路径），并同步 onGround 状态。
        boolean onGround = current.onGround() || current.verticalCollisionBelow;
        current.setOnGroundWithKnownMovement(onGround, net.minecraft.world.phys.Vec3.ZERO);
        current.connection.handleMovePlayer(new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.PosRot(
                current.getX(), current.getY(), current.getZ(), current.getYRot(), current.getXRot(), onGround));
        this.client.pump();
    }

    public void record(String action, ActionResult result) {
        this.history.addLast(new HistoryEntry(this.server.getTickCount(), action, result));
        while (this.history.size() > MAX_HISTORY) {
            this.history.removeFirst();
        }
        try {
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new FakePlayerActionEvent(this.name, action, result));
        } catch (Throwable t) {
            com.lisheng.exfakeplayer.ExFakePlayerMod.LOGGER.error(
                    "FakePlayerActionEvent listener failed for {}", this.name, t);
        }
    }

    public Deque<HistoryEntry> history() {
        return this.history;
    }

    public void shutdown() {
        this.actions.navigation().cancelSilently();
        this.scheduler.clear();
        this.keys.releaseAll();
        this.client.close();
    }

    @Nullable
    public HistoryEntry lastAction() {
        return this.history.peekLast();
    }
}
