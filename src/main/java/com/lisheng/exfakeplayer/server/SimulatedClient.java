package com.lisheng.exfakeplayer.server;

import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundClearTitlesPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;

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

    /** 语义化客户端包记录（title/subtitle/actionbar/sound/particle/screen/bossbar/game_event）。 */
    public record PacketNote(long tick, String type, String summary) {
    }

    private record Delayed(Packet<?> packet, long dueTick) {
    }

    private static final int MAX_LOG = 500;
    private static final int MAX_NOTES = 256;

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
            try {
                field.setAccessible(true);
            } catch (Throwable ignored) {
            }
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
    private final ArrayDeque<PacketNote> packetNotes = new ArrayDeque<>();
    private final Map<java.util.UUID, String> bossBars = new LinkedHashMap<>();
    private String latestTitle = "";
    private String latestSubtitle = "";
    private String latestActionbar = "";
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
            String screen = screenId(openScreen);
            this.currentScreen = screen;
            this.recentScreens.add(screen);
            if (this.recentScreens.size() > 32) {
                this.recentScreens.remove(0);
            }
            note("screen", screen + " " + openScreen.getTitle().getString());
        } else if (packet instanceof ClientboundSetHeldSlotPacket carried) {
            this.selectedSlot = carried.slot();
        } else if (packet instanceof ClientboundSetTitleTextPacket title) {
            this.latestTitle = title.text().getString();
            note("title", this.latestTitle);
        } else if (packet instanceof ClientboundSetSubtitleTextPacket subtitle) {
            this.latestSubtitle = subtitle.text().getString();
            note("subtitle", this.latestSubtitle);
        } else if (packet instanceof ClientboundSetActionBarTextPacket actionBar) {
            this.latestActionbar = actionBar.text().getString();
            note("actionbar", this.latestActionbar);
        } else if (packet instanceof ClientboundClearTitlesPacket) {
            this.latestTitle = "";
            this.latestSubtitle = "";
            note("title_clear", "");
        } else if (packet instanceof ClientboundSoundPacket sound) {
            String id = sound.getSound().unwrapKey().map(key -> key.identifier().toString())
                    .orElseGet(() -> sound.getSound().value().location().toString());
            note("sound", id);
        } else if (packet instanceof ClientboundLevelParticlesPacket particles) {
            var key = BuiltInRegistries.PARTICLE_TYPE.getKey(particles.particle().getType());
            note("particle", key == null ? "unknown" : key.toString());
        } else if (packet instanceof ClientboundBossEventPacket boss) {
            handleBossEvent(boss);
        } else if (packet instanceof ClientboundGameEventPacket gameEvent) {
            note("game_event", gameEventName(gameEvent.getEvent()) + " " + gameEvent.getParam());
        }
    }

    private static String screenId(ClientboundOpenScreenPacket packet) {
        var key = BuiltInRegistries.MENU.getKey(packet.getType());
        return key == null ? packet.getType().toString() : key.toString();
    }

    private static String gameEventName(ClientboundGameEventPacket.Type type) {
        if (type == ClientboundGameEventPacket.CHANGE_GAME_MODE) {
            return "change_game_mode";
        }
        if (type == ClientboundGameEventPacket.WIN_GAME) {
            return "win_game";
        }
        if (type == ClientboundGameEventPacket.START_RAINING) {
            return "start_raining";
        }
        if (type == ClientboundGameEventPacket.STOP_RAINING) {
            return "stop_raining";
        }
        if (type == ClientboundGameEventPacket.NO_RESPAWN_BLOCK_AVAILABLE) {
            return "no_respawn_block";
        }
        if (type == ClientboundGameEventPacket.IMMEDIATE_RESPAWN) {
            return "immediate_respawn";
        }
        return String.valueOf(type);
    }

    private void handleBossEvent(ClientboundBossEventPacket packet) {
        packet.dispatch(new ClientboundBossEventPacket.Handler() {
            @Override
            public void add(java.util.UUID id, Component name, float progress, BossEvent.BossBarColor color,
                            BossEvent.BossBarOverlay overlay, boolean darken, boolean music, boolean fog) {
                bossBars.put(id, name.getString());
                note("bossbar", "add " + name.getString());
            }

            @Override
            public void remove(java.util.UUID id) {
                String name = bossBars.remove(id);
                note("bossbar", "remove " + (name == null ? id : name));
            }

            @Override
            public void updateName(java.util.UUID id, Component name) {
                bossBars.put(id, name.getString());
                note("bossbar", "name " + name.getString());
            }

            @Override
            public void updateProgress(java.util.UUID id, float progress) {
                String name = bossBars.getOrDefault(id, id.toString());
                note("bossbar", "progress " + name + " " + progress);
            }
        });
    }

    private void note(String type, String summary) {
        this.packetNotes.addLast(new PacketNote(this.tickCounter, type, summary));
        while (this.packetNotes.size() > MAX_NOTES) {
            this.packetNotes.removeFirst();
        }
    }

    /** 语义化包记录（最近 {@value #MAX_NOTES} 条，按时间顺序）。 */
    public List<PacketNote> packetNotes() {
        return new ArrayList<>(this.packetNotes);
    }

    /** 统计语义类型（title/sound/...）+ summary 包含文本（忽略大小写）的条数；text 为空则只按类型统计。 */
    public int countNotes(String type, @Nullable String text) {
        String needle = text == null ? null : text.toLowerCase(java.util.Locale.ROOT);
        int n = 0;
        for (PacketNote entry : this.packetNotes) {
            if (!entry.type().equals(type)) {
                continue;
            }
            if (needle == null || entry.summary().toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                n++;
            }
        }
        return n;
    }

    /** 指定语义类型最近一条记录（可带包含过滤），没有则返回 null。 */
    @Nullable
    public String lastNote(String type, @Nullable String text) {
        String needle = text == null ? null : text.toLowerCase(java.util.Locale.ROOT);
        String found = null;
        for (PacketNote entry : this.packetNotes) {
            if (entry.type().equals(type)
                    && (needle == null || entry.summary().toLowerCase(java.util.Locale.ROOT).contains(needle))) {
                found = entry.summary();
            }
        }
        return found;
    }

    public String latestTitle() {
        return latestTitle;
    }

    public String latestSubtitle() {
        return latestSubtitle;
    }

    public String latestActionbar() {
        return latestActionbar;
    }

    public Map<java.util.UUID, String> bossBars() {
        return new LinkedHashMap<>(this.bossBars);
    }

    /** 清空包计数、语义记录、标题/头衔/动作栏/BOSS 条缓存（聊天与界面状态保留）。 */
    public void clearPacketLog() {
        this.packetTypeCounts.clear();
        this.packetNotes.clear();
        this.bossBars.clear();
        this.latestTitle = "";
        this.latestSubtitle = "";
        this.latestActionbar = "";
        this.receivedPackets = 0;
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
