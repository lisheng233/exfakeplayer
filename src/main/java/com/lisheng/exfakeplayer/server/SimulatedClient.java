package com.lisheng.exfakeplayer.server;

import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;

import org.jspecify.annotations.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 模拟客户端：挂在真实 {@link ServerPlayer} 的 {@link Connection} 出口上，
 * 捕获服务端发往客户端的所有数据包，并模拟真实客户端的必要应答
 * （例如传送确认、客户端加载完成），使得服务端认为"有一个正常客户端在线"。
 */
public final class SimulatedClient {

    public record ChatEntry(long tick, String text, boolean overlay) {
    }

    private record Delayed(Packet<?> packet, long dueTick) {
    }

    private static final int MAX_LOG = 500;

    /**
     * {@link Connection} 里那个 Netty {@code Channel} 字段。
     *
     * <p>26.3 官方类名未混淆，字段名就是 {@code channel}；先按名字反射，
     * 失败则按字段类型（{@code io.netty.channel.Channel} 在 Connection 中唯一）兜底。</p>
     */
    private static final java.lang.reflect.Field CONNECTION_CHANNEL_FIELD = findChannelField();

    private static java.lang.reflect.Field findChannelField() {
        try {
            java.lang.reflect.Field field = Connection.class.getDeclaredField("channel");
            field.setAccessible(true);
            return field;
        } catch (Throwable ignored) {
            // 按名字找不到：走类型兜底
        }
        for (Class<?> c = Connection.class; c != null; c = c.getSuperclass()) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (io.netty.channel.Channel.class.isAssignableFrom(f.getType())) {
                    try {
                        f.setAccessible(true);
                    } catch (Throwable ignored) {
                    }
                    return f;
                }
            }
        }
        throw new ExceptionInInitializerError(
                "Connection 里既没有名为 channel 的字段，也没有 io.netty.channel.Channel 类型的字段");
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
    /**
     * 按**包类型**计数（简单类名 → 次数）。
     * 用来回答「某个包到底发了多少次」这类问题（避免被实体同步/区块/时间等基线流量淹没）。
     */
    private final Map<String, Integer> packetTypeCounts = new LinkedHashMap<>();
    private int ackedTeleports;
    private boolean playerLoadedSent;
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
        // Connection 会把同一 tick 的多个包**合并成 ClientboundBundlePacket** 发出，
        // 所以顶层对象往往只是个 bundle。这里把 bundle 拆开逐个统计并处理。
        if (packet instanceof ClientboundBundlePacket bundle) {
            packetTypeCounts.merge("ClientboundBundlePacket", 1, Integer::sum);
            for (Packet<?> sub : bundle.subPackets()) {
                handlePacket(sub);
            }
            return;
        }
        packetTypeCounts.merge(packet.getClass().getSimpleName(), 1, Integer::sum);
        if (packet instanceof ClientboundPlayerPositionPacket position) {
            if (this.player != null && !this.player.hasDisconnected()) {
                this.ackedTeleports++;
                // 26.3：handleAcceptTeleportPacket 会接着调用 handlePlayerPositionChange(x,y,z,...)，
                // 其中的“移动过快”校验依赖 listener 的 firstGood/lastGood。真实连接由 tick() 每 tick
                // 调 resetPosition() 维护；模拟连接没有 connection.tick()，这里在确认传送前手动同步到
                // 玩家当前（已应用传送的）位置，否则会陷入“moved too quickly -> teleport”死循环。
                this.player.connection.resetPosition();
                this.player.connection.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(
                        position.id(),
                        this.player.getX(), this.player.getY(), this.player.getZ(),
                        this.player.getYRot(), this.player.getXRot()));
                // 26.3：服务端要求客户端回报「世界加载完成」后才接受交互类数据包（hasClientLoaded）。
                // 每次传送确认（含首次登录、重连、死亡重生后的传送）都回报一次，等价于真实客户端。
                this.playerLoadedSent = true;
                this.player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
            }
        } else if (packet instanceof ClientboundSystemChatPacket chat) {
            this.pushChat(new ChatEntry(this.tickCounter, chat.content().getString(), chat.overlay()));
        } else if (packet instanceof ClientboundPlayerChatPacket chat) {
            // 26.3：玩家聊天（含 /efp chat 广播）走 ClientboundPlayerChatPacket，不再转成 SystemChat。
            String text = chat.unsignedContent().map(c -> c.getString()).orElseGet(() -> chat.body().content());
            this.pushChat(new ChatEntry(this.tickCounter, text, false));
        } else if (packet instanceof ClientboundDisguisedChatPacket chat) {
            this.pushChat(new ChatEntry(this.tickCounter, chat.message().getString(), false));
        } else if (packet instanceof ClientboundDisconnectPacket disconnect) {
            this.disconnected = true;
            this.disconnectReason = disconnect.reason().getString();
        } else if (packet instanceof ClientboundOpenScreenPacket openScreen) {
            this.currentScreen = openScreen.getType().toString();
            this.recentScreens.add(this.currentScreen);
            if (this.recentScreens.size() > 32) {
                this.recentScreens.remove(0);
            }
        } else if (packet instanceof ClientboundSetHeldSlotPacket carried) {
            this.selectedSlot = carried.slot();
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

    /** 按包类型统计（只读快照，按首次出现顺序） */
    public Map<String, Integer> packetTypeCounts() {
        return new LinkedHashMap<>(packetTypeCounts);
    }

    public int packetCount(String simpleTypeName) {
        Integer v = packetTypeCounts.get(simpleTypeName);
        return v == null ? 0 : v;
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
