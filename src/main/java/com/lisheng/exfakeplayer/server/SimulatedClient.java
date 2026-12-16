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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /**
     * {@link Connection} 里那个 Netty {@code Channel} 字段。
     *
     * <h2>为什么不能按名字反射（2026-12-11 修）</h2>
     * 旧实现是 {@code Connection.class.getDeclaredField("channel")}：开发环境（official 映射）
     * 字段就叫 {@code channel}，能跑；但正式服的 {@code Connection} 被混淆过，字段名是
     * {@code f_129482_} 之类，于是抛 {@code NoSuchFieldException}，假人一个都起不来，
     * 表现为 {@code [efp] failed to spawn fake player: ExceptionInInitializerError}
     * （生产服实测 10/10 失败）。
     *
     * <p>AT（{@code public net.minecraft.network.Connection channel}）在这个项目里只作用于运行期，
     * 编译期字段仍是 private（实测 {@code channel 在 Connection 中是 private 访问控制}），
     * 所以直接赋值走不通。
     *
     * <p>最终方案：**先按名字试，失败就按字段类型找**。{@code Connection} 里
     * {@code io.netty.channel.Channel} 类型的字段唯一，所以类型匹配没有歧义，
     * 且完全不依赖映射名——dev 与正式服走同一条代码。
     */
    private static final java.lang.reflect.Field CONNECTION_CHANNEL_FIELD = findChannelField();

    private static java.lang.reflect.Field findChannelField() {
        try {
            java.lang.reflect.Field field = Connection.class.getDeclaredField("channel");
            try {
                field.setAccessible(true);
            } catch (Throwable ignored) {
            }
            return field;
        } catch (Throwable ignored) {
            // 正式服：走类型兜底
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
     *
     * <p>用来回答「某个包到底发了多少次」这类问题。没有它就只能比 total：
     * 而 total 里混着实体同步/区块/时间/keepAlive 等基线流量（实测单假人 60 秒
     * 光基线就有上千包），想验证「属性同步从 10 包/秒降到 1 包/秒」会被噪声淹掉。</p>
     *
     * <p>只在 handlePacket 里累加，不保留历史、有界（包类型数是有限的），代价可忽略。</p>
     */
    private final Map<String, Integer> packetTypeCounts = new LinkedHashMap<>();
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
        // 直接赋值，**不做反射**。
        //
        // 旧实现是 `Connection.class.getDeclaredField("channel")`：在开发环境（official 映射）
        // 字段就叫 channel，能跑；但正式服的 `Connection` 是混淆过的（字段名 f_129482_ 之类），
        // 于是 `getDeclaredField("channel")` 抛 NoSuchFieldException，假人一个都起不来——
        // 表现是服务端日志里 `[efp] failed to spawn fake player: ExceptionInInitializerError`。
        // （2026-12-11 在生产服复现，10/10 失败。）
        //
        // 字段的可见性由 accesstransformer.cfg 的
        //   public net.minecraft.network.Connection channel
        // 保证；ForgeGradle 会在 reobf 时把这次字段访问重映射成 SRG 名，
        // 所以 dev 与正式服走同一条代码路径，不再有两套行为。
        try {
            CONNECTION_CHANNEL_FIELD.set(connection, this.channel);
        } catch (Throwable t) {
            throw new IllegalStateException("无法把模拟 Channel 注入 Connection：" + t, t);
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
        // 1.20.1 的 Connection 会把同一 tick 的多个包**合并成 ClientboundBundlePacket** 发出，
        // 所以顶层对象往往只是个 bundle。旧版本这里只统计顶层类型，于是
        // 真实业务包（例如属性同步）在统计里显示为 0，总包数也严重失真。
        // 这里把 bundle 拆开逐个统计并处理。
        if (packet instanceof net.minecraft.network.protocol.game.ClientboundBundlePacket bundle) {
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
