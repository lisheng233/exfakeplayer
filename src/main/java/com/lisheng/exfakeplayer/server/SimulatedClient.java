package com.lisheng.exfakeplayer.server;

import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 模拟客户端：挂在真实 {@link ServerPlayer} 的 {@link Connection} 出口上，
 * 捕获服务端发往客户端的所有数据包，并模拟真实客户端的必要应答
 * （例如传送确认），使得服务端认为"有一个正常客户端在线"。
 */
public final class SimulatedClient {

    public record ChatEntry(long tick, String text, boolean overlay) {
    }

    private record Delayed(Packet<?> packet, long dueTick) {
    }

    private static final int MAX_LOG = 500;
    private static final java.lang.reflect.Field CONNECTION_CHANNEL_FIELD = findChannelField();

    private static java.lang.reflect.Field findChannelField() {
        try {
            java.lang.reflect.Field field = Connection.class.getDeclaredField("channel");
            try {
                field.setAccessible(true);
            } catch (Throwable ignored) {
                // 生产环境中由 accesstransformer.cfg 将字段开放为 public，无需 setAccessible
            }
            return field;
        } catch (Throwable t) {
            throw new ExceptionInInitializerError("Could not access Connection.channel: " + t);
        }
    }

    private final Connection connection;
    private final EmbeddedChannel channel;
    private final ArrayDeque<ChatEntry> chatLog = new ArrayDeque<>();
    private final List<String> recentScreens = new ArrayList<>();
    private ServerPlayer player;
    private long tickCounter;
    private boolean disconnected;
    private String disconnectReason;
    private String currentScreen;
    private int selectedSlot = -1;
    private int receivedPackets;
    private int ackedTeleports;
    // 测试专用网络故障注入：客户端包延迟/抖动/乱序
    private int packetDelayTicks;
    private int packetJitterTicks;
    private boolean reorderPackets;
    private long serverTick;
    private final ArrayDeque<Delayed> delayedPackets = new ArrayDeque<>();

    public SimulatedClient(Connection connection) {
        this.connection = connection;
        this.channel = new EmbeddedChannel();
        try {
            CONNECTION_CHANNEL_FIELD.set(connection, this.channel);
        } catch (Throwable t) {
            throw new IllegalStateException("Could not inject simulated channel into Connection", t);
        }
    }

    public Connection connection() {
        return connection;
    }

    public void bindPlayer(ServerPlayer player) {
        this.player = player;
    }

    public ServerPlayer player() {
        return player;
    }

    public void tick(long serverTick) {
        this.tickCounter++;
        this.serverTick = serverTick;
        deliverDuePackets();
    }

    /**
     * 取出并处理当前所有已排队的 Clientbound 数据包。
     * 服务端发包通过 EmbeddedEventLoop 排队，这里驱动执行并消费。
     * 当开启了网络故障注入时，包会按 due tick 延迟投递（见 {@link #tick(long)}）。
     */
    public void pump() {
        this.channel.runPendingTasks();
        Object message;
        boolean faultActive = this.packetDelayTicks > 0 || this.packetJitterTicks > 0 || this.reorderPackets;
        while ((message = this.channel.readOutbound()) != null) {
            if (message instanceof Packet<?> packet) {
                if (!faultActive) {
                    this.receivedPackets++;
                    this.handlePacket(packet);
                } else {
                    long due = this.serverTick + Math.max(0, this.packetDelayTicks)
                            + (this.packetJitterTicks > 0
                            ? ThreadLocalRandom.current().nextInt(this.packetJitterTicks + 1) : 0)
                            + (this.reorderPackets ? 1 : 0);
                    this.delayedPackets.addLast(new Delayed(packet, due));
                }
            }
        }
    }

    private void deliverDuePackets() {
        if (this.delayedPackets.isEmpty()) {
            return;
        }
        List<Delayed> due = new ArrayList<>();
        Iterator<Delayed> iterator = this.delayedPackets.iterator();
        while (iterator.hasNext()) {
            Delayed delayed = iterator.next();
            if (delayed.dueTick() <= this.serverTick) {
                due.add(delayed);
                iterator.remove();
            }
        }
        if (this.reorderPackets && due.size() > 1) {
            Collections.reverse(due);
        }
        for (Delayed delayed : due) {
            this.receivedPackets++;
            this.handlePacket(delayed.packet());
        }
    }

    /**
     * 测试专用：客户端包延迟 + 抖动（tick）。
     */
    public void setNetworkFault(int delayTicks, int jitterTicks) {
        this.packetDelayTicks = Math.max(0, delayTicks);
        this.packetJitterTicks = Math.max(0, jitterTicks);
    }

    public void setReorderPackets(boolean reorder) {
        this.reorderPackets = reorder;
    }

    /**
     * 关闭故障注入，并按原顺序立刻投递积压的包（避免卡住传送 ack）。
     */
    public void clearNetworkFault() {
        this.packetDelayTicks = 0;
        this.packetJitterTicks = 0;
        this.reorderPackets = false;
        List<Delayed> pending = new ArrayList<>(this.delayedPackets);
        this.delayedPackets.clear();
        for (Delayed delayed : pending) {
            this.receivedPackets++;
            this.handlePacket(delayed.packet());
        }
    }

    public int pendingPackets() {
        return this.delayedPackets.size();
    }

    public int packetDelayTicks() {
        return packetDelayTicks;
    }

    public int packetJitterTicks() {
        return packetJitterTicks;
    }

    public boolean reorderPackets() {
        return reorderPackets;
    }

    private void handlePacket(Packet<?> packet) {
        if (packet instanceof ClientboundPlayerPositionPacket position) {
            if (this.player != null && !this.player.hasDisconnected()) {
                this.ackedTeleports++;
                this.player.connection.handleAcceptTeleportPacket(
                        new ServerboundAcceptTeleportationPacket(position.getId()));
            }
        } else if (packet instanceof ClientboundSystemChatPacket chat) {
            this.pushChat(new ChatEntry(this.tickCounter, chat.content().getString(), chat.overlay()));
        } else if (packet instanceof ClientboundDisconnectPacket disconnect) {
            this.disconnected = true;
            this.disconnectReason = disconnect.getReason().getString();
        } else if (packet instanceof ClientboundOpenScreenPacket openScreen) {
            this.currentScreen = openScreen.getType().toString();
            this.recentScreens.add(this.currentScreen);
            if (this.recentScreens.size() > 32) {
                this.recentScreens.remove(0);
            }
        } else if (packet instanceof ClientboundSetCarriedItemPacket carried) {
            this.selectedSlot = carried.getSlot();
        }
    }

    private void pushChat(ChatEntry entry) {
        this.chatLog.addLast(entry);
        while (this.chatLog.size() > MAX_LOG) {
            this.chatLog.removeFirst();
        }
    }

    @Nullable
    public String currentScreen() {
        return currentScreen;
    }

    public void clearScreen() {
        this.currentScreen = null;
    }

    public List<String> recentScreens() {
        return List.copyOf(this.recentScreens);
    }

    public List<ChatEntry> chatLog() {
        return List.copyOf(this.chatLog);
    }

    public String chatTail(int lines) {
        StringBuilder sb = new StringBuilder();
        List<ChatEntry> list = new ArrayList<>(this.chatLog);
        int from = Math.max(0, list.size() - lines);
        for (int i = from; i < list.size(); i++) {
            ChatEntry e = list.get(i);
            sb.append(e.overlay() ? "[actionbar] " : "").append(e.text()).append('\n');
        }
        return sb.toString();
    }

    public boolean isDisconnected() {
        return disconnected;
    }

    public String disconnectReason() {
        return disconnectReason;
    }

    public int selectedSlot() {
        return selectedSlot;
    }

    public int receivedPackets() {
        return receivedPackets;
    }

    public int ackedTeleports() {
        return ackedTeleports;
    }

    public long tickCounter() {
        return tickCounter;
    }

    public void close() {
        try {
            this.channel.close();
        } catch (Throwable ignored) {
        }
    }
}
