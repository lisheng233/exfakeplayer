package com.lisheng.exfakeplayer.server.event;

import net.minecraft.server.MinecraftServer;

import org.jspecify.annotations.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 服务端事件日志：{@link ServerEventLogger} 把玩家交互/世界事件记到环形缓冲区里，
 * 脚本可用 {@code clearevents} / {@code waituntil event ...} / {@code assert event ...} /
 * {@code capture ... event <type> ...} 进行事件级断言（比轮询状态更精确，不会漏掉瞬时事件）。
 *
 * <p>计数与条目都"自上次 clear 起"累计；最大保留 {@value #MAX_ENTRIES} 条最近条目，
 * 计数不受环形缓冲淘汰影响。</p>
 */
public final class EventLog {

    public record Entry(long tick, String type, String summary, Map<String, Object> data) {
    }

    private static final int MAX_ENTRIES = 1024;
    private static final Map<MinecraftServer, EventLog> INSTANCES = new IdentityHashMap<>();
    /** Fabric 没有全局 ServerLifecycleHooks：由 ExFakePlayerMod 在 SERVER_STARTING / SERVER_STOPPED 维护。 */
    private static volatile MinecraftServer currentServer;

    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private final Map<String, Integer> counts = new LinkedHashMap<>();

    private EventLog() {
    }

    public static void setCurrentServer(@Nullable MinecraftServer server) {
        currentServer = server;
    }

    public static synchronized EventLog get(MinecraftServer server) {
        return INSTANCES.computeIfAbsent(server, s -> new EventLog());
    }

    public static synchronized void onServerStopped(MinecraftServer server) {
        INSTANCES.remove(server);
        if (currentServer == server) {
            currentServer = null;
        }
    }

    /** 记录一条事件到当前运行中的服务器（无服务器时静默忽略）。 */
    public static void record(String type, String summary, Map<String, Object> data) {
        MinecraftServer server = currentServer;
        if (server == null) {
            return;
        }
        get(server).add(server.getTickCount(), type, summary, data);
    }

    public static Map<String, Object> data(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }

    public synchronized void add(long tick, String type, String summary, @Nullable Map<String, Object> data) {
        Entry entry = new Entry(tick, type, summary,
                data == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(data)));
        this.entries.addLast(entry);
        while (this.entries.size() > MAX_ENTRIES) {
            this.entries.removeFirst();
        }
        this.counts.merge(type, 1, Integer::sum);
    }

    public synchronized int count(String type) {
        if (type.equals("*")) {
            return this.total();
        }
        Integer value = this.counts.get(type);
        return value == null ? 0 : value;
    }

    public synchronized int total() {
        int sum = 0;
        for (int value : this.counts.values()) {
            sum += value;
        }
        return sum;
    }

    /** 统计 summary 中包含指定文本（忽略大小写）的事件条数。 */
    public synchronized int countContaining(String type, String text) {
        String needle = text.toLowerCase(Locale.ROOT);
        int n = 0;
        for (Entry entry : this.entries) {
            if (matches(entry, type, needle)) {
                n++;
            }
        }
        return n;
    }

    @Nullable
    public synchronized Entry last(String type, @Nullable String text) {
        String needle = text == null ? null : text.toLowerCase(Locale.ROOT);
        Entry found = null;
        for (Entry entry : this.entries) {
            if (matches(entry, type, needle)) {
                found = entry;
            }
        }
        return found;
    }

    public synchronized List<Entry> recent(String type, @Nullable String text, int max) {
        String needle = text == null ? null : text.toLowerCase(Locale.ROOT);
        List<Entry> out = new ArrayList<>();
        for (Entry entry : this.entries) {
            if (matches(entry, type, needle)) {
                out.add(entry);
            }
        }
        int from = Math.max(0, out.size() - Math.max(1, max));
        return new ArrayList<>(out.subList(from, out.size()));
    }

    public synchronized List<Entry> all() {
        return new ArrayList<>(this.entries);
    }

    public synchronized Map<String, Integer> countsSnapshot() {
        return new LinkedHashMap<>(this.counts);
    }

    public synchronized void clear() {
        this.entries.clear();
        this.counts.clear();
    }

    private static boolean matches(Entry entry, String type, @Nullable String lowerNeedle) {
        if (!type.equals("*") && !entry.type().equals(type)) {
            return false;
        }
        return lowerNeedle == null || entry.summary().toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }
}
