package com.lisheng.exfakeplayer.server;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.network.ExFakePlayerNetwork;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 服务端渲染请求管理：把“服务端脚本/命令要求导出渲染”的请求发给已连接的
 * 真实客户端（runClient），等待客户端回传结果，并处理超时。
 */
public final class RenderRequests {

    private record Pending(String target, String type, long deadlineTick,
                           @Nullable Consumer<ActionResult> callback,
                           @Nullable String view, @Nullable String baseline, double threshold) {
    }

    private static final Map<Integer, Pending> PENDING = new HashMap<>();
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);
    private static final int TIMEOUT_TICKS = 20 * 20;

    private RenderRequests() {
    }

    /**
     * 请求渲染。target 为客户端可见的玩家名（通常是假玩家名）。
     * views 可为空或逗号分隔的视图列表（front,left,back,top,iso）。
     */
    public static ActionResult request(MinecraftServer server, String target, @Nullable String type,
                                       int size, @Nullable String views,
                                       @Nullable Consumer<ActionResult> callback) {
        String normalizedType = type == null ? "views" : type.toLowerCase(Locale.ROOT);
        if (!normalizedType.equals("views") && !normalizedType.equals("obj")) {
            return ActionResult.failed("render type must be views or obj, got: " + type);
        }
        List<ServerPlayer> clients = realClients(server);
        if (clients.isEmpty()) {
            return ActionResult.failed("no real client connected (start runClient with EFP_CLIENT_AUTOJOIN=1 and join this server)");
        }
        int sizeClamped = Math.max(64, Math.min(2048, size <= 0 ? 512 : size));
        int requestId = NEXT_ID.getAndIncrement();
        PENDING.put(requestId, new Pending(target, normalizedType,
                server.getTickCount() + TIMEOUT_TICKS, callback, null, null, 0.0D));
        ExFakePlayerNetwork.RenderRequestPacket packet = new ExFakePlayerNetwork.RenderRequestPacket(
                requestId, target, normalizedType, sizeClamped, views == null ? "" : views);
        ServerPlayer receiver = clients.get(0);
        ExFakePlayerNetwork.sendToPlayer(receiver, packet);
        return ActionResult.started("render request #" + requestId + " -> " + receiver.getGameProfile().getName()
                + " (" + target + " " + normalizedType + " size=" + sizeClamped
                + (views == null || views.isBlank() ? "" : " views=" + views) + ")");
    }

    private static List<ServerPlayer> realClients(MinecraftServer server) {
        FakePlayerManager fakes = FakePlayerManager.get(server);
        List<ServerPlayer> clients = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (fakes.get(player.getGameProfile().getName()) == null && !player.hasDisconnected()) {
                clients.add(player);
            }
        }
        return clients;
    }

    /**
     * 请求客户端渲染单视图并与基线比较（基线不存在时自动记录）。
     */
    public static ActionResult compare(MinecraftServer server, String target, String view, String baseline,
                                       double threshold, int size,
                                       @Nullable Consumer<ActionResult> callback) {
        String normalizedView = view == null ? "" : view.toLowerCase(Locale.ROOT);
        if (!List.of("front", "back", "left", "right", "top", "iso").contains(normalizedView)) {
            return ActionResult.failed("render view must be front|back|left|right|top|iso, got: " + view);
        }
        if (baseline == null || baseline.isBlank()) {
            return ActionResult.failed("baseline name must not be blank");
        }
        List<ServerPlayer> clients = realClients(server);
        if (clients.isEmpty()) {
            return ActionResult.failed("no real client connected (start runClient with EFP_CLIENT_AUTOJOIN=1 and join this server)");
        }
        int sizeClamped = Math.max(64, Math.min(2048, size <= 0 ? 512 : size));
        int requestId = NEXT_ID.getAndIncrement();
        PENDING.put(requestId, new Pending(target, "compare",
                server.getTickCount() + TIMEOUT_TICKS, callback, normalizedView, baseline, threshold));
        ServerPlayer receiver = clients.get(0);
        ExFakePlayerNetwork.sendToPlayer(receiver, new ExFakePlayerNetwork.CompareRequestPacket(
                requestId, target, normalizedView, baseline, threshold, sizeClamped));
        return ActionResult.started("compare request #" + requestId + " -> "
                + receiver.getGameProfile().getName() + " (" + target
                + " view=" + normalizedView + " baseline=" + baseline + ")");
    }

    /**
     * 客户端视觉比较结果回传（网络线程已切回主线程）。
     */
    public static void onCompareResult(ExFakePlayerNetwork.CompareResultPacket result) {
        Pending pending = PENDING.remove(result.requestId());
        if (pending == null) {
            return;
        }
        ActionResult actionResult;
        if (!result.success()) {
            actionResult = ActionResult.failed("client compare failed: " + result.message());
        } else if (result.baselineCreated()) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("view", pending.view());
            data.put("baseline", pending.baseline());
            data.put("baselineCreated", true);
            data.put("actualPath", result.actualPath());
            data.put("baselinePath", result.baselinePath());
            actionResult = ActionResult.success("render baseline recorded: " + pending.baseline()
                    + "/" + pending.view() + " -> " + result.baselinePath(), data);
        } else {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("actual", result.difference());
            data.put("expected", pending.threshold());
            data.put("op", "<=");
            data.put("view", pending.view());
            data.put("baseline", pending.baseline());
            data.put("actualPath", result.actualPath());
            data.put("baselinePath", result.baselinePath());
            if (result.diffPath() != null && !result.diffPath().isBlank()) {
                data.put("diffPath", result.diffPath());
            }
            boolean ok = result.difference() <= pending.threshold();
            String summary = String.format(Locale.ROOT, "render view=%s baseline=%s diff=%.6f (%s %.6f)",
                    pending.view(), pending.baseline(), result.difference(),
                    ok ? "<=" : ">", pending.threshold());
            actionResult = ok
                    ? ActionResult.success(summary, data)
                    : ActionResult.failed(summary + " actual=" + result.actualPath()
                            + (result.diffPath() == null || result.diffPath().isBlank()
                            ? "" : " diff=" + result.diffPath()), data);
        }
        com.lisheng.exfakeplayer.ExFakePlayerMod.LOGGER.info("[render] compare #{} ({} {}): {}",
                result.requestId(), pending.target(), pending.view(), actionResult.message());
        if (pending.callback() != null) {
            pending.callback().accept(actionResult);
        }
    }

    /**
     * 客户端渲染结果回传（网络线程已切回主线程）。
     */
    public static void onResult(ExFakePlayerNetwork.RenderResultPacket result) {
        Pending pending = PENDING.remove(result.requestId());
        if (pending == null) {
            return;
        }
        ActionResult actionResult;
        if (result.success()) {
            Map<String, Object> data = new java.util.LinkedHashMap<>();
            data.put("files", result.files());
            actionResult = ActionResult.success("client render done: " + result.message(), data);
        } else {
            actionResult = ActionResult.failed("client render failed: " + result.message());
        }
        com.lisheng.exfakeplayer.ExFakePlayerMod.LOGGER.info("[render] #{} ({} {}): {}",
                result.requestId(), pending.target(), pending.type(), actionResult.message());
        if (pending.callback() != null) {
            pending.callback().accept(actionResult);
        }
    }

    /**
     * 每 tick 检查超时（客户端断开/卡死时不至于永久等待）。
     */
    public static void tick(MinecraftServer server) {
        if (PENDING.isEmpty()) {
            return;
        }
        long now = server.getTickCount();
        List<Integer> expired = new ArrayList<>();
        for (Map.Entry<Integer, Pending> entry : PENDING.entrySet()) {
            if (now > entry.getValue().deadlineTick()) {
                expired.add(entry.getKey());
            }
        }
        for (int requestId : expired) {
            Pending pending = PENDING.remove(requestId);
            if (pending != null && pending.callback() != null) {
                pending.callback().accept(ActionResult.failed(
                        "render request #" + requestId + " timed out (client did not respond; target="
                                + pending.target() + " " + pending.type() + ")"));
            }
        }
    }

    public static void reset() {
        if (!PENDING.isEmpty()) {
            for (Map.Entry<Integer, Pending> entry : PENDING.entrySet()) {
                if (entry.getValue().callback() != null) {
                    entry.getValue().callback().accept(ActionResult.failed(
                            "render request #" + entry.getKey() + " aborted (server stopped)"));
                }
            }
            PENDING.clear();
        }
    }
}
