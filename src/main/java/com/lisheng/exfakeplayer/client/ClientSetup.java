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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * 客户端命令 /efpclient 与离屏渲染队列（在渲染线程执行 GL 操作）。
 * 同时接收服务端（脚本/命令）发来的远程渲染请求，完成后回传结果。
 */
@Mod.EventBusSubscriber(modid = ExFakePlayerMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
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

    private static final SuggestionProvider<CommandSourceStack> PLAYER_NAMES = (context, builder) -> {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) {
            for (var player : mc.level.players()) {
                builder.suggest(player.getGameProfile().getName());
            }
        }
        return builder.buildFuture();
    };

    private ClientSetup() {
    }

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("efpclient")
                .then(Commands.literal("render")
                        .then(Commands.literal("views")
                                .then(Commands.argument("player", StringArgumentType.word()).suggests(PLAYER_NAMES)
                                        .executes(ctx -> enqueueViews(ctx, "front,left,back,top,iso", 512))
                                        .then(Commands.argument("size", IntegerArgumentType.integer(64, 2048))
                                                .executes(ctx -> enqueueViews(ctx, "front,left,back,top,iso",
                                                        IntegerArgumentType.getInteger(ctx, "size")))
                                                .then(Commands.argument("views", StringArgumentType.word())
                                                        .executes(ctx -> enqueueViews(ctx, StringArgumentType.getString(ctx, "views"),
                                                                IntegerArgumentType.getInteger(ctx, "size")))))))
                        .then(Commands.literal("obj")
                                .then(Commands.argument("player", StringArgumentType.word()).suggests(PLAYER_NAMES)
                                        .executes(ClientSetup::enqueueObj)))
                        .then(Commands.literal("list").executes(ClientSetup::listPlayers))));
    }

    @SubscribeEvent
    public static void onRenderStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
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

    /**
     * 客户端自动化：
     * - -Dexfakeplayer.clienttest.autoconnect=host:port：主菜单稳定后（20 秒）自动连接，
     *   避免在客户端启动早期（资源加载/主循环未稳定时）发起连接导致 FML 握手超时；
     * - -Dexfakeplayer.clienttest.player=<name>：进入世界后自动渲染三视图 + OBJ，
     *   可用 -Dexfakeplayer.clienttest.exit=true 渲染后退出（CI 用）。
     */
    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        String autoConnect = System.getProperty("exfakeplayer.clienttest.autoconnect");
        if (autoConnect != null && !autoConnect.isBlank() && !autoConnectAttempted && mc.level == null) {
            mainMenuTicks++;
            if (mainMenuTicks >= 400 && mc.screen != null) {
                autoConnectAttempted = true;
                try {
                    ServerAddress address = ServerAddress.parseString(autoConnect);
                    ServerData data = new ServerData("efp-test", autoConnect, false);
                    ConnectScreen.startConnecting(mc.screen, mc, address, data, false);
                    ExFakePlayerMod.LOGGER.info("[clienttest] auto-connecting to {}", autoConnect);
                } catch (Throwable t) {
                    ExFakePlayerMod.LOGGER.error("[clienttest] auto-connect failed", t);
                }
            }
        }
        String playerName = System.getProperty("exfakeplayer.clienttest.player");
        if (playerName == null || playerName.isBlank()) {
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
        if (autoTestQueued && jobsCompleted >= 2 && clientTicks >= 100) {
            ExFakePlayerMod.LOGGER.info("[clienttest] render jobs completed, exiting client");
            if (Boolean.getBoolean("exfakeplayer.clienttest.exit")) {
                mc.stop();
            }
            autoTestQueued = false;
            jobsCompleted = Integer.MIN_VALUE;
        }
    }

    // ------------------------------------------------------------------

    /**
     * 服务端远程渲染请求（网络线程已切换到客户端主线程）。
     */
    public static void handleRemoteRender(ExFakePlayerNetwork.RenderRequestPacket message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            ExFakePlayerNetwork.sendToServer(new ExFakePlayerNetwork.RenderResultPacket(
                    message.requestId(), false, "client is not in a world", List.of()));
            return;
        }
        boolean objOnly = "obj".equalsIgnoreCase(message.type());
        List<String> viewList = parseViews(message.views());
        if (!objOnly && viewList.isEmpty()) {
            viewList = List.of("front", "left", "back", "top", "iso");
        }
        int size = Math.max(64, Math.min(2048, message.size() <= 0 ? 512 : message.size()));
        JOBS.add(new RenderJob(message.playerName(), size, viewList, objOnly, message.requestId()));
        ExFakePlayerMod.LOGGER.info("[efp] remote render request #{}: {} {} size={} views={}",
                message.requestId(), message.playerName(), message.type(), size, viewList);
    }

    /**
     * 服务端视觉比较请求（网络线程已切换到客户端主线程）。
     */
    public static void handleRemoteCompare(ExFakePlayerNetwork.CompareRequestPacket message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            ExFakePlayerNetwork.sendToServer(new ExFakePlayerNetwork.CompareResultPacket(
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

    private static int enqueueViews(CommandContext<CommandSourceStack> ctx, String views, int size) {
        String playerName = StringArgumentType.getString(ctx, "player");
        List<String> viewList = parseViews(views);
        if (viewList.isEmpty()) {
            notifyPlayer("§c[efp] no valid views (use front,back,left,right,top,iso)");
            return 0;
        }
        JOBS.add(new RenderJob(playerName, size, viewList, false, 0));
        notifyPlayer("§a[efp] 已排队三视图渲染: " + playerName + " size=" + size + " views=" + viewList);
        return 1;
    }

    private static int enqueueObj(CommandContext<CommandSourceStack> ctx) {
        String playerName = StringArgumentType.getString(ctx, "player");
        JOBS.add(new RenderJob(playerName, 0, List.of(), true, 0));
        notifyPlayer("§a[efp] 已排队 OBJ 导出: " + playerName);
        return 1;
    }

    private static int listPlayers(CommandContext<CommandSourceStack> ctx) {
        Minecraft mc = Minecraft.getInstance();
        StringBuilder sb = new StringBuilder("[efp] client players: ");
        if (mc.level != null) {
            for (var player : mc.level.players()) {
                sb.append(player.getGameProfile().getName()).append(' ');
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
            return;
        }
        Path outDir = Path.of(mc.gameDirectory.getAbsolutePath(), "exfakeplayer", "renders",
                TextUtil.safeFileName(job.playerName()) + "_" + TextUtil.timestamp());
        try {
            ExFileUtils.ensureDir(outDir);
            if (job.objOnly()) {
                ObjExporter.ExportResult result = ObjExporter.export(target, outDir);
                notifyPlayer("§a[efp] OBJ 导出完成: " + result.obj() + " (" + result.faces() + " faces)");
                sendResult(job, true, "OBJ exported: " + result.obj() + " (" + result.faces() + " faces)",
                        List.of(result.obj().toString(), result.mtl().toString(), result.skin().toString()));
            } else {
                List<Path> files = ViewRenderer.renderViews(target, job.size(), job.views(), outDir);
                StringBuilder sb = new StringBuilder("§a[efp] 三视图渲染完成 (" + files.size() + " 张): " + outDir);
                for (Path file : files) {
                    sb.append(" | ").append(file.getFileName());
                }
                notifyPlayer(sb.toString());
                sendResult(job, true, "rendered " + files.size() + " views into " + outDir,
                        files.stream().map(Path::toString).toList());
            }
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.error("Render job failed for {}", job.playerName(), t);
            notifyPlayer("§c[efp] 渲染失败: " + t);
            sendResult(job, false, "render failed: " + t, List.of());
        }
    }

    private static void sendResult(RenderJob job, boolean success, String message, List<String> files) {
        if (job.requestId() <= 0) {
            return;
        }
        try {
            ExFakePlayerNetwork.sendToServer(new ExFakePlayerNetwork.RenderResultPacket(
                    job.requestId(), success, message, files));
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.warn("Could not send render result #{}", job.requestId(), t);
        }
    }

    /**
     * 优先使用客户端世界中的真实玩家实体（皮肤/动作已完成同步），
     * 找不到时构造离线 RemotePlayer 作为渲染替身。
     */
    static AbstractClientPlayer resolvePlayer(String name) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return null;
        }
        for (AbstractClientPlayer player : mc.level.players()) {
            if (player.getGameProfile().getName().equalsIgnoreCase(name)) {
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
            mc.player.displayClientMessage(Component.literal(message), false);
        }
        ExFakePlayerMod.LOGGER.info(message);
    }
}
