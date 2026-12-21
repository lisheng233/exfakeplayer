package com.lisheng.exfakeplayer.command;

import com.google.gson.Gson;
import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.lisheng.exfakeplayer.server.FakePlayerManager;
import com.lisheng.exfakeplayer.server.action.ActionDispatcher;
import com.lisheng.exfakeplayer.server.script.ScriptManager;
import com.lisheng.exfakeplayer.server.script.ScriptRunner;
import com.lisheng.exfakeplayer.server.script.SnapshotStore;
import com.lisheng.exfakeplayer.server.action.WorldTriggers;
import com.lisheng.exfakeplayer.server.event.EventLog;
import com.lisheng.exfakeplayer.server.tick.TickControl;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** /exfakeplayer（别名 /efp）命令（1.12.2 扁平命令树）。 */
public final class CommandEfp extends CommandBase {

    private static final List<String> ACTIONS = Arrays.asList(
            "key", "look", "lookat", "move", "teleport", "goto", "mine", "place", "useon", "use", "attack",
            "interact", "interactat", "slot", "drop", "swap", "swapoffhand", "swing", "chat", "say", "cmd", "command",
            "openmenu", "openinv", "openblock", "recipe", "click", "drag", "find", "close", "button", "pdset", "pdget",
            "useair", "sneak", "blockdata", "containerset", "cooldown", "random", "net", "disconnect", "reconnect",
            "fixture", "cleanup", "rename", "editbook", "sign", "beacon", "trade", "pickitem", "gamemode",
            "creativegive", "creativeset", "ride", "dismount", "vehiclemove", "paddle", "render", "kill", "respawn",
            "dump", "assert", "op", "stop", "jump", "wakeup", "packets", "follow", "collect");

    @Override
    public String getName() {
        return "exfakeplayer";
    }

    @Override
    public String getUsage(ICommandSender sender) {
        return "/efp help";
    }

    @Override
    public List<String> getAliases() {
        return Arrays.asList("efp");
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 2;
    }

    @Override
    public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            help(sender);
            return;
        }
        String sub = args[0].toLowerCase();
        try {
            if (sub.equals("list")) {
                list(server, sender);
            } else if (sub.equals("spawn")) {
                spawn(server, sender, args);
            } else if (sub.equals("remove") || sub.equals("despawn")) {
                if (args.length < 2) {
                    reply(sender, "[efp] usage: remove <name>");
                    return;
                }
                feedback(sender, FakePlayerManager.get(server).remove(args[1]));
            } else if (sub.equals("info") || sub.equals("pos")) {
                info(server, sender, args);
            } else if (sub.equals("run")) {
                if (args.length < 3) {
                    reply(sender, "[efp] usage: run <target> <action...>");
                    return;
                }
                runAction(server, sender, args[1], rest(args, 2), true);
            } else if (sub.equals("script")) {
                script(server, sender, args);
            } else if (sub.equals("tick")) {
                feedback(sender, TickControl.handle(Arrays.asList(rest(args, 1))));
            } else if (sub.equals("events")) {
                events(server, sender, args);
            } else if (sub.equals("trigger")) {
                BlockPos sp = sender.getPosition();
                feedback(sender, WorldTriggers.handle(sender.getEntityWorld(),
                        new net.minecraft.util.math.Vec3d(sp.getX() + 0.5D, sp.getY() + 0.5D, sp.getZ() + 0.5D),
                        Arrays.asList(rest(args, 1))));
            } else if (sub.equals("snapshot")) {
                snapshot(server, sender, args);
            } else if (ACTIONS.contains(sub) && args.length >= 2) {
                // /efp <action> <target> <args...>：把动作名重新拼回参数，走与 /efp run 相同的分发
                String[] direct = new String[args.length - 1];
                direct[0] = sub;
                System.arraycopy(args, 2, direct, 1, args.length - 2);
                runAction(server, sender, args[1], direct, true);
            } else {
                reply(sender, "[efp] unknown subcommand '" + args[0] + "' (see /efp help)");
            }
        } catch (Throwable t) {
            reply(sender, "[efp] error: " + t);
        }
    }

    private static String[] rest(String[] args, int from) {
        return Arrays.copyOfRange(args, from, args.length);
    }

    private static void events(MinecraftServer server, ICommandSender sender, String[] args) {
        EventLog log = EventLog.get(server);
        if (args.length >= 2 && args[1].equalsIgnoreCase("clear")) {
            log.clear();
            reply(sender, "[efp] cleared event log");
            return;
        }
        if (args.length >= 2) {
            String type = args[1];
            reply(sender, "[efp] event " + type + " count=" + log.count(type));
            for (EventLog.Entry entry : log.recent(type, null, 30)) {
                reply(sender, " - [" + entry.tick + "] " + entry.type + ": " + entry.summary);
            }
            return;
        }
        reply(sender, "[efp] events total=" + log.total()
                + (log.countsSnapshot().isEmpty() ? "" : " " + log.countsSnapshot()));
        for (EventLog.Entry entry : log.recent("*", null, 30)) {
            reply(sender, " - [" + entry.tick + "] " + entry.type + ": " + entry.summary);
        }
    }

    private static void snapshot(MinecraftServer server, ICommandSender sender, String[] args) {
        if (args.length < 2) {
            reply(sender, "[efp] usage: snapshot save <name> <x1 y1 z1> <x2 y2 z2> | snapshot clear <name> | snapshot list");
            return;
        }
        String sub = args[1].toLowerCase();
        if (sub.equals("list")) {
            reply(sender, "[efp] snapshots: " + SnapshotStore.names(server));
            return;
        }
        if (sub.equals("clear") && args.length >= 3) {
            boolean removed = SnapshotStore.clear(server, args[2]);
            reply(sender, removed ? "[efp] cleared snapshot '" + args[2] + "'" : "[efp] snapshot not found: " + args[2]);
            return;
        }
        if (sub.equals("save") && args.length >= 9) {
            try {
                String name = args[2];
                BlockPos a = new BlockPos(Integer.parseInt(args[3]), Integer.parseInt(args[4]), Integer.parseInt(args[5]));
                BlockPos b = new BlockPos(Integer.parseInt(args[6]), Integer.parseInt(args[7]), Integer.parseInt(args[8]));
                int volume = SnapshotStore.save(server, sender.getEntityWorld(), name, a, b);
                reply(sender, "[efp] saved snapshot '" + name + "' (" + volume + " blocks)");
            } catch (IllegalArgumentException e) {
                reply(sender, "[efp] " + e.getMessage());
            }
            return;
        }
        reply(sender, "[efp] usage: snapshot save <name> <x1 y1 z1> <x2 y2 z2> | snapshot clear <name> | snapshot list");
    }

    private static void reply(ICommandSender sender, String text) {
        sender.sendMessage(new TextComponentString(text));
    }

    private static void help(ICommandSender sender) {
        reply(sender, "[efp] Ex Fake Player commands:");
        reply(sender, " /efp spawn <name> [x y z] | remove <name> | list | info <name>");
        reply(sender, " /efp run <target> <action...>");
        reply(sender, " /efp <action> <target> <args...>   (e.g. /efp move bot1 10 65 10)");
        reply(sender, " /efp script run <file> [continue] [--json] | script list | script status | script stop <runId>");
        reply(sender, " /efp dump <target> [full|nbt|mem|state|history|cap]");
        reply(sender, " /efp render <target> [views|obj] [size] [views]");
        reply(sender, " /efp tick [freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status]");
        reply(sender, " /efp events [clear|<type>] | trigger <...> | snapshot save|clear|list ...");
    }

    private static void feedback(ICommandSender sender, ActionResult result) {
        reply(sender, "[efp] " + result.message());
    }

    private static void list(MinecraftServer server, ICommandSender sender) {
        FakePlayerManager manager = FakePlayerManager.get(server);
        if (manager.all().isEmpty()) {
            reply(sender, "[efp] no fake players");
            return;
        }
        reply(sender, "[efp] fake players (" + manager.all().size() + "):");
        for (FakePlayerController controller : manager.all()) {
            EntityPlayerMP p = controller.player();
            reply(sender, " - " + controller.name() + " @ " + p.getPosition() + " dim=" + p.dimension
                    + " health=" + p.getHealth());
        }
    }

    private static void spawn(MinecraftServer server, ICommandSender sender, String[] args) {
        if (args.length < 2) {
            reply(sender, "[efp] usage: spawn <name> [x y z]");
            return;
        }
        String name = args[1];
        double x, y, z;
        float yaw = 0.0F, pitch = 0.0F;
        if (args.length >= 5) {
            x = Double.parseDouble(args[2]);
            y = Double.parseDouble(args[3]);
            z = Double.parseDouble(args[4]);
        } else if (sender instanceof EntityPlayerMP) {
            EntityPlayerMP p = (EntityPlayerMP) sender;
            x = p.posX; y = p.posY; z = p.posZ; yaw = p.rotationYaw; pitch = p.rotationPitch;
        } else {
            WorldServer world = server.getWorld(0);
            BlockPos sp = world.getSpawnPoint();
            x = sp.getX() + 0.5D; y = world.getTopSolidOrLiquidBlock(sp).getY() + 0.1D; z = sp.getZ() + 0.5D;
        }
        WorldServer level = sender instanceof EntityPlayerMP ? ((EntityPlayerMP) sender).getServerWorld() : server.getWorld(0);
        feedback(sender, FakePlayerManager.get(server).spawn(name, level, x, y, z, yaw, pitch, null));
    }

    private static void info(MinecraftServer server, ICommandSender sender, String[] args) {
        if (args.length < 2) {
            reply(sender, "[efp] usage: info <name>");
            return;
        }
        FakePlayerController controller = FakePlayerManager.get(server).get(args[1]);
        if (controller == null) {
            reply(sender, "[efp] no fake player named '" + args[1] + "'");
            return;
        }
        EntityPlayerMP p = controller.player();
        reply(sender, String.format(java.util.Locale.ROOT, "[efp] %s @ dim=%d (%.3f, %.3f, %.3f) yaw=%.1f pitch=%.1f health=%.1f",
                controller.name(), p.dimension, p.posX, p.posY, p.posZ, p.rotationYaw, p.rotationPitch, p.getHealth()));
        for (Map.Entry<String, Object> entry : controller.snapshot().entrySet()) {
            reply(sender, " - " + entry.getKey() + " = " + entry.getValue());
        }
    }

    private static void runAction(final MinecraftServer server, final ICommandSender sender, final String target,
                                  final String[] rawArgs, final boolean asyncFeedback) {
        if (!server.isCallingFromMinecraftThread()) {
            // RCON 等非主线程调用：数据包处理器内部走 PacketThreadUtil.checkThreadAndEnqueue，直接调用会抛 ThreadQuickExitException。
            // 统一切到主线程执行。
            server.addScheduledTask(new Runnable() {
                @Override
                public void run() {
                    runAction(server, sender, target, rawArgs, asyncFeedback);
                }
            });
            reply(sender, "[efp] queued action on server thread");
            return;
        }
        FakePlayerController controller = FakePlayerManager.get(server).get(target);
        if (controller == null) {
            reply(sender, "[efp] no fake player named '" + target + "'");
            return;
        }
        List<String> tokens = com.lisheng.exfakeplayer.server.script.ScriptParser.tokenize(String.join(" ", rawArgs));
        if (tokens.isEmpty()) {
            reply(sender, "[efp] empty action");
            return;
        }
        String action = tokens.get(0);
        List<String> actionArgs = tokens.subList(1, tokens.size());
        final ICommandSender feedbackTarget = sender;
        ActionResult result = ActionDispatcher.execute(controller, action, actionArgs,
                asyncFeedback ? new com.lisheng.exfakeplayer.server.action.PlayerActions.Completion() {
                    @Override
                    public void onComplete(ActionResult completed) {
                        reply(feedbackTarget, "[efp] " + completed.message());
                    }
                } : null);
        feedback(sender, result);
    }

    private static void script(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
        ScriptManager manager = ScriptManager.get(server);
        if (args.length < 2) {
            reply(sender, "[efp] usage: script run <file> [continue] [--json] | script list | script status | script stop <runId>");
            return;
        }
        String sub = args[1].toLowerCase();
        if (sub.equals("list")) {
            reply(sender, "[efp] scripts: " + manager.listScripts());
            return;
        }
        if (sub.equals("status")) {
            reply(sender, "[efp] running: " + manager.running().size() + ", finished: " + manager.finished().size());
            for (ScriptRunner runner : manager.running()) {
                reply(sender, " - " + runner.runId() + " " + runner.state() + " ok=" + runner.successCount() + " fail=" + runner.failureCount());
            }
            return;
        }
        if (sub.equals("stop")) {
            if (args.length < 3) {
                reply(sender, "[efp] usage: script stop <runId>");
                return;
            }
            reply(sender, "[efp] stop " + args[2] + ": " + manager.stop(args[2]));
            return;
        }
        if (sub.equals("run")) {
            if (args.length < 3) {
                reply(sender, "[efp] usage: script run <file> [continue] [--json]");
                return;
            }
            String file = args[2];
            boolean failFast = true;
            boolean json = false;
            for (int i = 3; i < args.length; i++) {
                if (args[i].equalsIgnoreCase("continue")) failFast = false;
                if (args[i].equalsIgnoreCase("--json")) json = true;
            }
            String source;
            try {
                source = manager.readScript(file);
            } catch (Exception e) {
                reply(sender, "[efp] " + e.getMessage());
                return;
            }
            ScriptRunner runner;
            try {
                final ScriptRunner[] holder = new ScriptRunner[1];
                final boolean failFastFlag = failFast;
                synchronized (manager) {
                    runner = manager.run(file, source, sender, failFastFlag, 24000);
                }
            } catch (Exception e) {
                reply(sender, "[efp] script parse error: " + e.getMessage());
                return;
            }
            if (json) {
                Map<String, String> ack = new LinkedHashMap<String, String>();
                ack.put("runId", runner.runId());
                ack.put("json", runner.jsonFile().toAbsolutePath().toString());
                reply(sender, new Gson().toJson(ack));
            } else {
                reply(sender, "[efp] started " + runner.runId());
            }
            return;
        }
        reply(sender, "[efp] unknown script subcommand: " + sub);
    }

    @Override
    public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args, @Nullable BlockPos targetPos) {
        List<String> out = new ArrayList<String>();
        if (args.length == 1) {
            for (String s : new String[]{"help", "list", "spawn", "remove", "info", "run", "script", "dump", "render"}) {
                out.add(s);
            }
            out.addAll(ACTIONS);
        } else if (args.length == 2) {
            if (args[0].equalsIgnoreCase("script") || args[0].equalsIgnoreCase("remove") || args[0].equalsIgnoreCase("info")) {
                if (args[0].equalsIgnoreCase("script")) {
                    out.addAll(Arrays.asList("run", "list", "status", "stop"));
                } else {
                    out.addAll(FakePlayerManager.get(server).names());
                }
            } else if (args[0].equalsIgnoreCase("spawn")) {
                // no suggestions
            } else {
                out.addAll(FakePlayerManager.get(server).names());
            }
        } else if (args.length == 3 && args[0].equalsIgnoreCase("script") && args[1].equalsIgnoreCase("run")) {
            out.addAll(ScriptManager.get(server).listScripts());
        } else if (args.length == 2 && args[0].equalsIgnoreCase("script")) {
            out.addAll(Arrays.asList("run", "list", "status", "stop"));
        }
        return out;
    }

    @Override
    public boolean isUsernameIndex(String[] args, int index) {
        return false;
    }
}
