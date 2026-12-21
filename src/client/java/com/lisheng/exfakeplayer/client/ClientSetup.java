package com.lisheng.exfakeplayer.client;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.network.ExFakePlayerNetwork;
import com.lisheng.exfakeplayer.util.ExFileUtils;
import com.lisheng.exfakeplayer.util.TextUtil;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * 客户端命令 /efpclient、客户端自动化（自动连接 / 渲染任务队列）与远程渲染请求处理。
 *
 * <p>在 {@code ExFakePlayerClient}（client 入口）中注册。</p>
 */
public final class ClientSetup {

    private record RenderJob(String playerName, int size, List<String> views, boolean objOnly, int requestId) {
    }

    private record CompareJob(String playerName, int size, String view, String baseline, int requestId) {
    }

    private static final Deque<RenderJob> JOBS = new ArrayDeque<>();
    private static final Deque<CompareJob> COMPARE_JOBS = new ArrayDeque<>();
    private static int jobsCompleted;
    private static boolean autoTestQueued;
    private static int clientTicks;
    private static int mainMenuTicks;
    private static boolean autoConnectAttempted;

    private static final SuggestionProvider<FabricClientCommandSource> PLAYER_NAMES = (context, builder) -> {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) {
            for (AbstractClientPlayer player : mc.level.players()) {
                builder.suggest(player.getGameProfile().name());
            }
        }
        return builder.buildFuture();
    };

    private ClientSetup() {
    }

    static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(ClientSetup::onClientTick);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) ->
                dispatcher.register(ClientCommands.literal("efpclient")
                        .then(ClientCommands.literal("render")
                                .then(ClientCommands.literal("views")
                                        .then(ClientCommands.argument("player", StringArgumentType.word()).suggests(PLAYER_NAMES)
                                                .executes(ctx -> enqueueViews(ctx, "front,left,back,top,iso", 512))
                                                .then(ClientCommands.argument("size", IntegerArgumentType.integer(64, 2048))
                                                        .executes(ctx -> enqueueViews(ctx, "front,left,back,top,iso",
                                                                IntegerArgumentType.getInteger(ctx, "size")))
                                                        .then(ClientCommands.argument("views", StringArgumentType.word())
                                                                .executes(ctx -> enqueueViews(ctx, StringArgumentType.getString(ctx, "views"),
                                                                        IntegerArgumentType.getInteger(ctx, "size")))))))
                                .then(ClientCommands.literal("obj")
                                        .then(ClientCommands.argument("player", StringArgumentType.word()).suggests(PLAYER_NAMES)
                                                .executes(ClientSetup::enqueueObj)))
                                .then(ClientCommands.literal("list").executes(ClientSetup::listPlayers)))));

        ClientPlayNetworking.registerGlobalReceiver(ExFakePlayerNetwork.RenderRequestPacket.TYPE,
                (payload, context) -> context.client().execute(() -> handleRemoteRender(payload)));
        ClientPlayNetworking.registerGlobalReceiver(ExFakePlayerNetwork.CompareRequestPacket.TYPE,
                (payload, context) -> context.client().execute(() -> handleRemoteCompare(payload)));
    }

    /**
     * 客户端自动化：
     * - -Dexfakeplayer.clienttest.autoconnect=host:port：主菜单稳定后（约 20 秒）自动连接；
     * - -Dexfakeplayer.clienttest.player=&lt;name&gt;：进入世界后自动渲染视图 + OBJ，
     *   可用 -Dexfakeplayer.clienttest.exit=true 渲染后退出（CI 用）。
     */
    private static void onClientTick(Minecraft mc) {
        String autoConnect = System.getProperty("exfakeplayer.clienttest.autoconnect");
        if (autoConnect != null && !autoConnect.isBlank() && !autoConnectAttempted && mc.level == null) {
            mainMenuTicks++;
            if (mainMenuTicks >= 400 && mc.gui.screen() != null) {
                autoConnectAttempted = true;
                try {
                    ServerAddress address = ServerAddress.parseString(autoConnect);
                    ServerData data = new ServerData("efp-test", autoConnect, ServerData.Type.OTHER);
                    ConnectScreen.startConnecting(mc.gui.screen(), mc, address, data, false, null);
                    ExFakePlayerMod.LOGGER.info("[clienttest] auto-connecting to {}", autoConnect);
                } catch (Throwable t) {
                    ExFakePlayerMod.LOGGER.error("[clienttest] auto-connect failed", t);
                }
            }
        }
        String playerName = System.getProperty("exfakeplayer.clienttest.player");
        if (playerName == null || playerName.isBlank()) {
            drainJobs();
            return;
        }
        if (mc.level == null || mc.player == null) {
            return;
        }
        clientTicks++;
        if (!autoTestQueued && clientTicks >= 60) {
            autoTestQueued = true;
            JOBS.add(new RenderJob(playerName, 512, List.of("front", "left", "back", "top", "iso"), false, 0));
            JOBS.add(new RenderJob(playerName, 0, List.of(), true, 0));
            ExFakePlayerMod.LOGGER.info("[clienttest] queued render jobs for {}", playerName);
        }
        drainJobs();
        if (autoTestQueued && jobsCompleted >= 2 && clientTicks >= 100) {
            ExFakePlayerMod.LOGGER.info("[clienttest] render jobs completed, exiting client");
            if (Boolean.getBoolean("exfakeplayer.clienttest.exit")) {
                mc.stop();
            }
            autoTestQueued = false;
            jobsCompleted = Integer.MIN_VALUE;
        }
    }

    /** 在客户端主线程上执行排队的渲染/比较任务。 */
    private static void drainJobs() {
        RenderJob job;
        while ((job = JOBS.poll()) != null) {
            runJob(job);
            jobsCompleted++;
        }
        CompareJob compareJob;
        while ((compareJob = COMPARE_JOBS.poll()) != null) {
            CompareRenderer.run(compareJob.playerName(), compareJob.size(), compareJob.view(),
                    compareJob.baseline(), compareJob.requestId());
        }
    }

    // ------------------------------------------------------------------

    /**
     * 服务端远程渲染请求（已切换到客户端主线程）。
     */
    public static void handleRemoteRender(ExFakePlayerNetwork.RenderRequestPacket message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            sendToServer(new ExFakePlayerNetwork.RenderResultPacket(
                    message.requestId(), false, "client is not in a world", List.of()));
            return;
        }
        boolean objOnly = "obj".equalsIgnoreCase(message.renderType());
        List<String> viewList = parseViews(message.views());
        if (!objOnly && viewList.isEmpty()) {
            viewList = List.of("front", "left", "back", "top", "iso");
        }
        int size = Math.max(64, Math.min(2048, message.size() <= 0 ? 512 : message.size()));
        JOBS.add(new RenderJob(message.playerName(), size, viewList, objOnly, message.requestId()));
        ExFakePlayerMod.LOGGER.info("[efp] remote render request #{}: {} {} size={} views={}",
                message.requestId(), message.playerName(), message.renderType(), size, viewList);
    }

    /**
     * 服务端视觉比较请求（已切换到客户端主线程）。
     */
    public static void handleRemoteCompare(ExFakePlayerNetwork.CompareRequestPacket message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            sendToServer(new ExFakePlayerNetwork.CompareResultPacket(
                    message.requestId(), false, "client is not in a world",
                    0.0D, "", "", "", false));
            return;
        }
        int size = Math.max(64, Math.min(2048, message.size() <= 0 ? 512 : message.size()));
        COMPARE_JOBS.add(new CompareJob(message.playerName(), size, message.view(),
                message.baseline(), message.requestId()));
        ExFakePlayerMod.LOGGER.info("[efp] remote compare request #{}: {} view={} baseline={} size={}",
                message.requestId(), message.playerName(), message.view(), message.baseline(), size);
    }

    static void sendToServer(ExFakePlayerNetwork.RenderResultPacket packet) {
        try {
            ClientPlayNetworking.send(packet);
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.warn("Could not send render result #{}", packet.requestId(), t);
        }
    }

    static void sendToServer(ExFakePlayerNetwork.CompareResultPacket packet) {
        try {
            ClientPlayNetworking.send(packet);
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.warn("Could not send compare result #{}", packet.requestId(), t);
        }
    }

    private static List<String> parseViews(String views) {
        List<String> viewList = new ArrayList<>();
        if (views == null) {
            return viewList;
        }
        for (String view : views.split(",")) {
            String trimmed = view.trim().toLowerCase(Locale.ROOT);
            if (trimmed.equals("front") || trimmed.equals("back") || trimmed.equals("left")
                    || trimmed.equals("right") || trimmed.equals("top") || trimmed.equals("iso")
                    || trimmed.equals("side")) {
                viewList.add(trimmed.equals("side") ? "left" : trimmed);
            }
        }
        return viewList;
    }

    private static int enqueueViews(CommandContext<FabricClientCommandSource> ctx, String views, int size) {
        String playerName = StringArgumentType.getString(ctx, "player");
        List<String> viewList = parseViews(views);
        if (viewList.isEmpty()) {
            notifyPlayer("§c[efp] no valid views (use front,back,left,right,top,iso)");
            return 0;
        }
        JOBS.add(new RenderJob(playerName, size, viewList, false, 0));
        notifyPlayer("§a[efp] 已排队视图渲染: " + playerName + " size=" + size + " views=" + viewList);
        return 1;
    }

    private static int enqueueObj(CommandContext<FabricClientCommandSource> ctx) {
        String playerName = StringArgumentType.getString(ctx, "player");
        JOBS.add(new RenderJob(playerName, 0, List.of(), true, 0));
        notifyPlayer("§a[efp] 已排队 OBJ 导出: " + playerName);
        return 1;
    }

    private static int listPlayers(CommandContext<FabricClientCommandSource> ctx) {
        Minecraft mc = Minecraft.getInstance();
        StringBuilder sb = new StringBuilder("[efp] client players: ");
        if (mc.level != null) {
            for (AbstractClientPlayer player : mc.level.players()) {
                sb.append(player.getGameProfile().name()).append(' ');
            }
        }
        notifyPlayer(sb.toString());
        return 1;
    }

    private static void runJob(RenderJob job) {
        Minecraft mc = Minecraft.getInstance();
        AbstractClientPlayer target = resolvePlayer(job.playerName());
        if (target == null) {
            String message = "player not found on client: " + job.playerName();
            notifyPlayer("§c[efp] " + message);
            sendResult(job, false, message, List.of());
            jobsCompleted++;
            return;
        }
        Path outDir = Path.of(mc.gameDirectory.getAbsolutePath(), "exfakeplayer", "renders",
                TextUtil.safeFileName(job.playerName()) + "_" + TextUtil.timestamp());
        try {
            ExFileUtils.ensureDir(outDir);
            if (job.objOnly()) {
                // OBJ 导出只读取模型多边形与皮肤像素，同步完成
                ObjExporter.ExportResult result = ObjExporter.export(target, outDir);
                notifyPlayer("§a[efp] OBJ 导出完成: " + result.obj() + " (" + result.faces() + " faces)");
                sendResult(job, true, "OBJ exported: " + result.obj() + " (" + result.faces() + " faces)",
                        List.of(result.obj().toString(), result.mtl().toString(), result.skin().toString()));
                jobsCompleted++;
            } else {
                // 26.3：离屏渲染 + 像素回读是异步的（回读回调在后续帧的 executePendingTasks 中触发）
                ViewRenderer.renderViews(target, job.size(), job.views(), outDir, (files, error) -> {
                    if (error != null) {
                        ExFakePlayerMod.LOGGER.error("Render job failed for {}", job.playerName(), error);
                        notifyPlayer("§c[efp] 渲染失败: " + error);
                        sendResult(job, false, "render failed: " + error, List.of());
                    } else {
                        StringBuilder sb = new StringBuilder("§a[efp] 视图渲染完成 (" + files.size() + " 张): " + outDir);
                        for (Path file : files) {
                            sb.append(" | ").append(file.getFileName());
                        }
                        notifyPlayer(sb.toString());
                        sendResult(job, true, "rendered " + files.size() + " views into " + outDir,
                                files.stream().map(Path::toString).toList());
                    }
                    jobsCompleted++;
                });
            }
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.error("Render job failed for {}", job.playerName(), t);
            notifyPlayer("§c[efp] 渲染失败: " + t);
            sendResult(job, false, "render failed: " + t, List.of());
            jobsCompleted++;
        }
    }

    private static void sendResult(RenderJob job, boolean success, String message, List<String> files) {
        if (job.requestId() <= 0) {
            return;
        }
        sendToServer(new ExFakePlayerNetwork.RenderResultPacket(job.requestId(), success, message, files));
    }

    /**
     * 优先使用客户端世界中的真实玩家实体，找不到时构造离线 RemotePlayer 作为渲染替身。
     */
    static AbstractClientPlayer resolvePlayer(String name) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return null;
        }
        for (AbstractClientPlayer player : mc.level.players()) {
            if (player.getGameProfile().name().equalsIgnoreCase(name)) {
                return player;
            }
        }
        if (mc.getConnection() != null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(name);
            if (info != null) {
                RemotePlayer remote = new RemotePlayer(mc.level, info.getProfile());
                remote.setPos(0.0D, mc.level.getSeaLevel() + 10.0D, 0.0D);
                remote.setYRot(0.0F);
                return remote;
            }
        }
        GameProfile profile = new GameProfile(com.lisheng.exfakeplayer.server.FakePlayerManager.offlineUuid(name), name);
        RemotePlayer remote = new RemotePlayer(mc.level, profile);
        remote.setPos(0.0D, mc.level.getSeaLevel() + 10.0D, 0.0D);
        remote.setYRot(0.0F);
        return remote;
    }

    static void notifyPlayer(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.sendSystemMessage(Component.literal(message));
        }
        ExFakePlayerMod.LOGGER.info(message);
    }
}
