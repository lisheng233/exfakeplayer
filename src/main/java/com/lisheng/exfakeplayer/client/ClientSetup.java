package com.lisheng.exfakeplayer.client;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.network.NetworkHandler;
import com.lisheng.exfakeplayer.util.TextUtil;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerAddress;
import net.minecraft.client.multiplayer.GuiConnecting;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import javax.annotation.Nullable;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/** 客户端命令 /efpclient、离屏渲染队列与自动加入/自测。 */
public final class ClientSetup {

    private static final class RenderJob {
        final String playerName; final int size; final List<String> views; final boolean objOnly; final int requestId;
        RenderJob(String playerName, int size, List<String> views, boolean objOnly, int requestId) {
            this.playerName = playerName; this.size = size; this.views = views; this.objOnly = objOnly; this.requestId = requestId;
        }
    }

    private static final class CompareJob {
        final String playerName; final int size; final String view; final String baseline; final int requestId;
        CompareJob(String playerName, int size, String view, String baseline, int requestId) {
            this.playerName = playerName; this.size = size; this.view = view; this.baseline = baseline; this.requestId = requestId;
        }
    }

    private static final Deque<RenderJob> JOBS = new ArrayDeque<RenderJob>();
    private static final Deque<CompareJob> COMPARE_JOBS = new ArrayDeque<CompareJob>();
    private static int jobsCompleted;
    private static boolean autoTestQueued;
    private static int clientTicks;
    private static int mainMenuTicks;
    private static boolean autoConnectAttempted;

    private ClientSetup() {
    }

    public static void register() {
        MinecraftForge.EVENT_BUS.register(ClientSetup.class);
        net.minecraftforge.client.ClientCommandHandler.instance.registerCommand(new CommandEfpClient());
    }

    public static void handleRemoteRender(NetworkHandler.RenderRequestMessage message) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null) {
            NetworkHandler.sendToServer(new NetworkHandler.RenderResultMessage(message.requestId, false, "client is not in a world", new ArrayList<String>()));
            return;
        }
        boolean objOnly = "obj".equalsIgnoreCase(message.renderType);
        List<String> viewList = parseViews(message.views);
        if (!objOnly && viewList.isEmpty()) {
            viewList = new ArrayList<String>();
            viewList.add("front"); viewList.add("left"); viewList.add("back"); viewList.add("top"); viewList.add("iso");
        }
        int size = Math.max(64, Math.min(2048, message.size <= 0 ? 512 : message.size));
        JOBS.add(new RenderJob(message.playerName, size, viewList, objOnly, message.requestId));
        ExFakePlayerMod.logger.info("[efp] remote render request #{}: {} {} size={} views={}",
                message.requestId, message.playerName, message.renderType, size, viewList);
    }

    public static void handleRemoteCompare(NetworkHandler.CompareRequestMessage message) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null) {
            NetworkHandler.sendToServer(new NetworkHandler.CompareResultMessage(message.requestId, false,
                    "client is not in a world", 0.0D, "", "", "", false));
            return;
        }
        int size = Math.max(64, Math.min(2048, message.size <= 0 ? 512 : message.size));
        COMPARE_JOBS.add(new CompareJob(message.playerName, size, message.view, message.baseline, message.requestId));
        ExFakePlayerMod.logger.info("[efp] remote compare request #{}: {} view={} baseline={} size={}",
                message.requestId, message.playerName, message.view, message.baseline, size);
    }

    private static List<String> parseViews(String views) {
        List<String> list = new ArrayList<String>();
        if (views == null) {
            return list;
        }
        for (String view : views.split(",")) {
            String t = view.trim().toLowerCase(Locale.ROOT);
            if (t.equals("side")) t = "left";
            if (t.equals("front") || t.equals("back") || t.equals("left") || t.equals("right")
                    || t.equals("top") || t.equals("iso")) {
                list.add(t);
            }
        }
        return list;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        String autoConnect = System.getProperty("exfakeplayer.clienttest.autoconnect");
        if (autoConnect != null && !autoConnect.isEmpty() && !autoConnectAttempted && mc.world == null) {
            mainMenuTicks++;
            if (mainMenuTicks >= 200 && mc.currentScreen instanceof GuiMainMenu) {
                autoConnectAttempted = true;
                try {
                    ServerData data = new ServerData("efp-test", autoConnect, false);
                    mc.displayGuiScreen(new GuiConnecting(mc.currentScreen, mc, data));
                    ExFakePlayerMod.logger.info("[clienttest] auto-connecting to {}", autoConnect);
                } catch (Throwable t) {
                    ExFakePlayerMod.logger.error("[clienttest] auto-connect failed", t);
                }
            }
        }
        // 渲染任务（1.12.2 允许在主线程直接做离屏 GL 渲染）
        RenderJob job;
        while ((job = JOBS.poll()) != null) {
            runJob(job);
            jobsCompleted++;
        }
        CompareJob compareJob;
        while ((compareJob = COMPARE_JOBS.poll()) != null) {
            CompareRenderer.run(compareJob.playerName, compareJob.size, compareJob.view, compareJob.baseline, compareJob.requestId);
            jobsCompleted++;
        }
        String playerName = System.getProperty("exfakeplayer.clienttest.player");
        if (playerName == null || playerName.isEmpty()) {
            return;
        }
        if (mc.world == null || mc.player == null) {
            return;
        }
        clientTicks++;
        if (!autoTestQueued && clientTicks >= 60) {
            autoTestQueued = true;
            JOBS.add(new RenderJob(playerName, 512, parseViews("front,left,back,top,iso"), false, 0));
            JOBS.add(new RenderJob(playerName, 0, new ArrayList<String>(), true, 0));
            ExFakePlayerMod.logger.info("[clienttest] queued render jobs for {}", playerName);
        }
        if (autoTestQueued && jobsCompleted >= 2 && clientTicks >= 100) {
            ExFakePlayerMod.logger.info("[clienttest] render jobs completed, exiting client");
            if (Boolean.getBoolean("exfakeplayer.clienttest.exit")) {
                mc.shutdown();
            }
            autoTestQueued = false;
            jobsCompleted = Integer.MIN_VALUE;
        }
    }

    private static void runJob(RenderJob job) {
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayer target = resolvePlayer(job.playerName);
        if (target == null) {
            sendResult(job, false, "player not found on client: " + job.playerName, new ArrayList<String>());
            return;
        }
        Path outDir = new java.io.File(mc.mcDataDir, "exfakeplayer" + java.io.File.separator + "renders"
                + java.io.File.separator + TextUtil.safeFileName(job.playerName) + "_" + TextUtil.timestamp()).toPath();
        try {
            com.lisheng.exfakeplayer.util.ExFileUtils.ensureDir(outDir);
            if (job.objOnly) {
                ObjExporter.ExportResult result = ObjExporter.export(target, outDir);
                notifyPlayer("§a[efp] OBJ 导出完成: " + result.obj + " (" + result.faces + " faces)");
                List<String> files = new ArrayList<String>();
                files.add(result.obj.toString()); files.add(result.mtl.toString()); files.add(result.skin.toString());
                sendResult(job, true, "OBJ exported: " + result.obj + " (" + result.faces + " faces)", files);
            } else {
                List<Path> files = ViewRenderer.renderViews(target, job.size, job.views, outDir);
                notifyPlayer("§a[efp] 三视图渲染完成 (" + files.size() + " 张): " + outDir);
                List<String> paths = new ArrayList<String>();
                for (Path file : files) paths.add(file.toString());
                sendResult(job, true, "rendered " + files.size() + " views into " + outDir, paths);
            }
        } catch (Throwable t) {
            ExFakePlayerMod.logger.error("Render job failed for " + job.playerName, t);
            sendResult(job, false, "render failed: " + t, new ArrayList<String>());
        }
    }

    private static void sendResult(RenderJob job, boolean success, String message, List<String> files) {
        if (job.requestId <= 0) {
            return;
        }
        try {
            NetworkHandler.sendToServer(new NetworkHandler.RenderResultMessage(job.requestId, success, message, files));
        } catch (Throwable t) {
            ExFakePlayerMod.logger.warn("Could not send render result #" + job.requestId, t);
        }
    }

    @Nullable
    static EntityPlayer resolvePlayer(String name) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null) {
            return null;
        }
        for (EntityPlayer player : mc.world.playerEntities) {
            if (player.getName().equalsIgnoreCase(name)) {
                return player;
            }
        }
        GameProfile profile = new GameProfile(
                com.lisheng.exfakeplayer.server.FakePlayerManager.offlineUuid(name), name);
        EntityOtherPlayerMP remote = new EntityOtherPlayerMP(mc.world, profile);
        remote.setPosition(0.0D, mc.world.getSeaLevel() + 10.0D, 0.0D);
        return remote;
    }

    static void notifyPlayer(String message) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.player != null) {
            mc.player.sendMessage(new TextComponentString(message));
        }
        ExFakePlayerMod.logger.info(message);
    }

    /** /efpclient render views <player> [size] [views] | obj <player> | list */
    public static final class CommandEfpClient extends CommandBase {
        @Override
        public String getName() {
            return "efpclient";
        }

        @Override
        public int getRequiredPermissionLevel() {
            return 0;
        }

        @Override
        public String getUsage(ICommandSender sender) {
            return "/efpclient render views <player> [size] [views] | obj <player> | list";
        }

        @Override
        public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
            if (args.length >= 3 && args[0].equalsIgnoreCase("render") && args[1].equalsIgnoreCase("views")) {
                String player = args[2];
                int size = args.length > 3 ? Integer.parseInt(args[3]) : 512;
                String views = args.length > 4 ? args[4] : "front,left,back,top,iso";
                JOBS.add(new RenderJob(player, Math.max(64, Math.min(2048, size)), parseViews(views), false, 0));
                notifyPlayer("§a[efp] 已排队三视图渲染: " + player);
            } else if (args.length >= 3 && args[0].equalsIgnoreCase("render") && args[1].equalsIgnoreCase("obj")) {
                JOBS.add(new RenderJob(args[2], 0, new ArrayList<String>(), true, 0));
                notifyPlayer("§a[efp] 已排队 OBJ 导出: " + args[2]);
            } else if (args.length >= 2 && args[0].equalsIgnoreCase("render") && args[1].equalsIgnoreCase("list")) {
                StringBuilder sb = new StringBuilder("[efp] client players: ");
                Minecraft mc = Minecraft.getMinecraft();
                if (mc.world != null) {
                    for (EntityPlayer p : mc.world.playerEntities) {
                        sb.append(p.getName()).append(' ');
                    }
                }
                notifyPlayer(sb.toString());
            } else {
                notifyPlayer(getUsage(sender));
            }
        }
    }
}
