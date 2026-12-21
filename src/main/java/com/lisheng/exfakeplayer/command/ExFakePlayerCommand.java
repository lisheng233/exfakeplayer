package com.lisheng.exfakeplayer.command;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.api.FakeKey;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.lisheng.exfakeplayer.server.FakePlayerManager;
import com.lisheng.exfakeplayer.server.action.ActionDispatcher;
import com.lisheng.exfakeplayer.server.action.SpawnOptions;
import com.lisheng.exfakeplayer.server.action.WorldTriggers;
import com.lisheng.exfakeplayer.server.event.EventLog;
import com.lisheng.exfakeplayer.server.script.ScriptManager;
import com.lisheng.exfakeplayer.server.script.ScriptParser;
import com.lisheng.exfakeplayer.server.script.ScriptRunner;
import com.lisheng.exfakeplayer.server.script.SnapshotStore;
import com.lisheng.exfakeplayer.server.tick.TickControl;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;
import java.util.List;

/**
 * /exfakeplayer（别名 /efp）命令树。
 */
public final class ExFakePlayerCommand {

    private static final SuggestionProvider<CommandSourceStack> FAKE_PLAYERS = (context, builder) -> {
        for (String name : FakePlayerManager.get(context.getSource().getServer()).names()) {
            builder.suggest(name);
        }
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> KEYS = (context, builder) -> {
        for (FakeKey key : FakeKey.values()) {
            builder.suggest(key.id());
        }
        return SharedSuggestionProvider.suggest(new String[]{"tap", "press", "hold", "down", "up"}, builder);
    };

    private ExFakePlayerCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralCommandNode<CommandSourceStack> node = dispatcher.register(build());
        dispatcher.register(Commands.literal("efp").redirect(node));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> build() {
        return Commands.literal("exfakeplayer")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .executes(ctx -> help(ctx.getSource()))
                .then(Commands.literal("help").executes(ctx -> help(ctx.getSource())))
                .then(Commands.literal("list").executes(ExFakePlayerCommand::list))
                // ---------------- tick 时间控制 / 事件日志 ----------------
                .then(Commands.literal("tick")
                        .executes(ctx -> feedback(ctx.getSource(), TickControl.handle(List.of("status"))))
                        .then(Commands.literal("freeze")
                                .executes(ctx -> feedback(ctx.getSource(), TickControl.handle(List.of("freeze")))))
                        .then(Commands.literal("unfreeze")
                                .executes(ctx -> feedback(ctx.getSource(), TickControl.handle(List.of("unfreeze")))))
                        .then(Commands.literal("step")
                                .then(Commands.argument("ticks", IntegerArgumentType.integer(1, 1000000))
                                        .executes(ctx -> feedback(ctx.getSource(), TickControl.handle(List.of("step",
                                                Integer.toString(IntegerArgumentType.getInteger(ctx, "ticks"))))))))
                        .then(Commands.literal("rate")
                                .then(Commands.argument("tps", FloatArgumentType.floatArg(1.0F, 10000.0F))
                                        .executes(ctx -> feedback(ctx.getSource(), TickControl.handle(List.of("rate",
                                                Float.toString(FloatArgumentType.getFloat(ctx, "tps"))))))))
                        .then(Commands.literal("sprint")
                                .executes(ctx -> feedback(ctx.getSource(), TickControl.handle(List.of("sprint")))))
                        .then(Commands.literal("unsprint")
                                .executes(ctx -> feedback(ctx.getSource(), TickControl.handle(List.of("unsprint")))))
                        .then(Commands.literal("stop")
                                .executes(ctx -> feedback(ctx.getSource(), TickControl.handle(List.of("stop")))))
                        .then(Commands.literal("status")
                                .executes(ctx -> feedback(ctx.getSource(), TickControl.handle(List.of("status"))))))
                .then(Commands.literal("events")
                        .executes(ctx -> events(ctx.getSource(), null, 30))
                        .then(Commands.literal("clear").executes(ctx -> {
                            EventLog.get(ctx.getSource().getServer()).clear();
                            return feedback(ctx.getSource(), ActionResult.success("cleared event log"));
                        }))
                        .then(Commands.literal("list")
                                .executes(ctx -> events(ctx.getSource(), null, 30))
                                .then(Commands.argument("type", StringArgumentType.word())
                                        .executes(ctx -> events(ctx.getSource(), StringArgumentType.getString(ctx, "type"), 30))))
                        .then(Commands.argument("type", StringArgumentType.word())
                                .executes(ctx -> events(ctx.getSource(), StringArgumentType.getString(ctx, "type"), 30))))
                // ---------------- trigger / snapshot ----------------
                .then(Commands.literal("trigger")
                        .then(Commands.argument("args", StringArgumentType.greedyString())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(new String[]{
                                        "randomtick ~ ~ ~ 1", "tiletick ~ ~ ~ auto 1", "blockevent ~ ~ ~ auto 0 0",
                                        "update ~ ~ ~ block", "removeentity @e[type=item]"}, b))
                                .executes(ExFakePlayerCommand::triggerCmd)))
                .then(Commands.literal("snapshot")
                        .then(Commands.literal("list").executes(ExFakePlayerCommand::snapshotList))
                        .then(Commands.literal("clear")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ExFakePlayerCommand::snapshotClear)))
                        .then(Commands.literal("save")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .then(Commands.argument("from", BlockPosArgument.blockPos())
                                                .then(Commands.argument("to", BlockPosArgument.blockPos())
                                                        .executes(ExFakePlayerCommand::snapshotSave))))))
                // ---------------- spawn / remove ----------------
                .then(Commands.literal("spawn")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(ctx -> spawn(ctx, ""))
                                .then(Commands.argument("options", StringArgumentType.greedyString())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(new String[]{
                                                "at ~ ~ ~", "facing 0 0", "in creative", "in survival",
                                                "in minecraft:the_nether"}, b))
                                        .executes(ctx -> spawn(ctx, StringArgumentType.getString(ctx, "options"))))))
                .then(Commands.literal("stop")
                        .then(playerArg().executes(ctx -> runAction(ctx, name(ctx), "stop", false))))
                .then(Commands.literal("remove")
                        .then(playerArg().executes(ctx -> remove(ctx, name(ctx)))))
                // ---------------- info ----------------
                .then(Commands.literal("info")
                        .then(playerArg().executes(ctx -> info(ctx, name(ctx)))))
                .then(Commands.literal("diag")
                        .then(playerArg().executes(ctx -> diag(ctx, name(ctx)))))
                .then(Commands.literal("recipecheck")
                        .then(playerArg().executes(ctx -> recipeCheck(ctx, name(ctx)))))
                .then(Commands.literal("pos")
                        .then(playerArg().executes(ctx -> pos(ctx, name(ctx)))))
                // ---------------- run（万能动作通道） ----------------
                .then(Commands.literal("run")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("action", StringArgumentType.greedyString())
                                        .executes(ctx -> runAction(ctx, name(ctx), StringArgumentType.getString(ctx, "action"), true)))))
                // ---------------- 常用动作快捷方式 ----------------
                .then(Commands.literal("key")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("mode", StringArgumentType.word()).suggests((c, b) ->
                                                SharedSuggestionProvider.suggest(new String[]{"tap", "press", "hold", "down", "up"}, b))
                                        .then(Commands.argument("key", StringArgumentType.word()).suggests(KEYS)
                                                .executes(ctx -> runAction(ctx, name(ctx),
                                                        "key " + StringArgumentType.getString(ctx, "mode") + " "
                                                                + StringArgumentType.getString(ctx, "key"), false))
                                                .then(Commands.argument("times", IntegerArgumentType.integer(1))
                                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                                "key " + StringArgumentType.getString(ctx, "mode") + " "
                                                                        + StringArgumentType.getString(ctx, "key") + " "
                                                                        + IntegerArgumentType.getInteger(ctx, "times"), false))
                                                        .then(Commands.argument("interval", IntegerArgumentType.integer(1))
                                                                .executes(ctx -> runAction(ctx, name(ctx),
                                                                        "key " + StringArgumentType.getString(ctx, "mode") + " "
                                                                                + StringArgumentType.getString(ctx, "key") + " "
                                                                                + IntegerArgumentType.getInteger(ctx, "times") + " "
                                                                                + IntegerArgumentType.getInteger(ctx, "interval"), false))))))))
                .then(Commands.literal("look")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("yaw", FloatArgumentType.floatArg(-360.0F, 360.0F))
                                        .then(Commands.argument("pitch", FloatArgumentType.floatArg(-90.0F, 90.0F))
                                                .executes(ctx -> runAction(ctx, name(ctx),
                                                        "look " + FloatArgumentType.getFloat(ctx, "yaw") + " "
                                                                + FloatArgumentType.getFloat(ctx, "pitch"), false))))))
                .then(Commands.literal("lookat")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("pos", Vec3Argument.vec3())
                                        .executes(ctx -> runAction(ctx, name(ctx), "lookat " + args(Vec3Argument.getVec3(ctx, "pos")), false)))))
                .then(Commands.literal("move")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("pos", Vec3Argument.vec3())
                                        .executes(ctx -> runAction(ctx, name(ctx), "move " + args(Vec3Argument.getVec3(ctx, "pos")), false)))))
                .then(Commands.literal("mine")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .executes(ctx -> runAction(ctx, name(ctx), "mine", false))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> runAction(ctx, name(ctx), "mine " + args(BlockPosArgument.getBlockPos(ctx, "pos")), false)))))
                .then(Commands.literal("use")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .executes(ctx -> runAction(ctx, name(ctx), "use", false))
                                .then(Commands.argument("holdTicks", IntegerArgumentType.integer(1))
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "use " + IntegerArgumentType.getInteger(ctx, "holdTicks"), false)))))
                .then(Commands.literal("attack")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .executes(ctx -> runAction(ctx, name(ctx), "attack", false))
                                .then(Commands.argument("entity", StringArgumentType.greedyString())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "attack " + StringArgumentType.getString(ctx, "entity"), false)))))
                .then(Commands.literal("interact")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .executes(ctx -> runAction(ctx, name(ctx), "interact", false))
                                .then(Commands.argument("entity", StringArgumentType.greedyString())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "interact " + StringArgumentType.getString(ctx, "entity"), false)))))
                .then(Commands.literal("interactat")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .executes(ctx -> runAction(ctx, name(ctx), "interactat", false))
                                .then(Commands.argument("entity", StringArgumentType.word())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "interactat " + StringArgumentType.getString(ctx, "entity"), false))
                                        .then(Commands.argument("rx", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("ry", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                        .then(Commands.argument("rz", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                                                                .executes(ctx -> runAction(ctx, name(ctx),
                                                                        "interactat " + StringArgumentType.getString(ctx, "entity")
                                                                                + " " + com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(ctx, "rx")
                                                                                + " " + com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(ctx, "ry")
                                                                                + " " + com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(ctx, "rz"),
                                                                        false))))))))
                .then(Commands.literal("drag")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("slots", StringArgumentType.word())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "drag " + StringArgumentType.getString(ctx, "slots"), false))
                                        .then(Commands.argument("mode", StringArgumentType.word())
                                                .suggests((c, b) -> SharedSuggestionProvider.suggest(
                                                        new String[]{"left", "right", "middle"}, b))
                                                .executes(ctx -> runAction(ctx, name(ctx),
                                                        "drag " + StringArgumentType.getString(ctx, "slots") + " "
                                                                + StringArgumentType.getString(ctx, "mode"), false))))))
                .then(Commands.literal("useon")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> runAction(ctx, name(ctx), "useon " + args(BlockPosArgument.getBlockPos(ctx, "pos")), false))
                                        .then(Commands.argument("face", StringArgumentType.word())
                                                .executes(ctx -> runAction(ctx, name(ctx), "useon "
                                                        + args(BlockPosArgument.getBlockPos(ctx, "pos")) + " "
                                                        + StringArgumentType.getString(ctx, "face"), false))))))
                .then(Commands.literal("slot")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("slot", IntegerArgumentType.integer(0, 8))
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "slot " + IntegerArgumentType.getInteger(ctx, "slot"), false)))))
                .then(Commands.literal("drop")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .executes(ctx -> runAction(ctx, name(ctx), "drop", false))
                                .then(Commands.literal("all")
                                        .executes(ctx -> runAction(ctx, name(ctx), "drop all", false)))
                                .then(Commands.literal("mainhand")
                                        .executes(ctx -> runAction(ctx, name(ctx), "drop mainhand", false))
                                        .then(Commands.literal("all")
                                                .executes(ctx -> runAction(ctx, name(ctx), "drop mainhand all", false))))
                                .then(Commands.literal("offhand")
                                        .executes(ctx -> runAction(ctx, name(ctx), "drop offhand", false))
                                        .then(Commands.literal("all")
                                                .executes(ctx -> runAction(ctx, name(ctx), "drop offhand all", false))))
                                .then(Commands.literal("slot")
                                        .then(Commands.argument("slot", IntegerArgumentType.integer(0, 40))
                                                .executes(ctx -> runAction(ctx, name(ctx),
                                                        "drop slot:" + IntegerArgumentType.getInteger(ctx, "slot"), false))
                                                .then(Commands.literal("all")
                                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                                "drop slot:" + IntegerArgumentType.getInteger(ctx, "slot") + " all", false)))))))
                .then(Commands.literal("swap")
                        .then(playerArg().executes(ctx -> runAction(ctx, name(ctx), "swap", false))))
                .then(Commands.literal("swing")
                        .then(playerArg().executes(ctx -> runAction(ctx, name(ctx), "swing", false))))
                .then(Commands.literal("chat")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("message", StringArgumentType.greedyString())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "chat " + StringArgumentType.getString(ctx, "message"), false)))))
                .then(Commands.literal("cmd")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("command", StringArgumentType.greedyString())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "cmd " + StringArgumentType.getString(ctx, "command"), false)))))
                // ---------------- GUI ----------------
                .then(Commands.literal("openmenu")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("menu", StringArgumentType.word())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "openmenu " + StringArgumentType.getString(ctx, "menu"), false)))))
                .then(Commands.literal("openblock")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "openblock " + args(BlockPosArgument.getBlockPos(ctx, "pos")), false)))))
                .then(Commands.literal("recipe")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.literal("shift")
                                        .then(Commands.argument("recipe", StringArgumentType.greedyString())
                                                .executes(ctx -> runAction(ctx, name(ctx),
                                                        "recipe " + StringArgumentType.getString(ctx, "recipe") + " true", false))))
                                .then(Commands.argument("recipe", StringArgumentType.greedyString())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "recipe " + StringArgumentType.getString(ctx, "recipe") + " false", false)))))
                .then(Commands.literal("click")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("slot", StringArgumentType.word())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "click " + StringArgumentType.getString(ctx, "slot"), false))
                                        .then(Commands.argument("mode", StringArgumentType.word())
                                                .executes(ctx -> runAction(ctx, name(ctx),
                                                        "click " + StringArgumentType.getString(ctx, "slot") + " "
                                                                + StringArgumentType.getString(ctx, "mode"), false))))))
                .then(Commands.literal("clickitem")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("mode", StringArgumentType.word())
                                        .then(Commands.argument("item", StringArgumentType.greedyString())
                                                .executes(ctx -> runAction(ctx, name(ctx),
                                                        "click find:" + StringArgumentType.getString(ctx, "item") + " "
                                                                + StringArgumentType.getString(ctx, "mode"), false))))))
                .then(Commands.literal("find")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("item", StringArgumentType.greedyString())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "find " + StringArgumentType.getString(ctx, "item"), false)))))
                .then(Commands.literal("close")
                        .then(playerArg().executes(ctx -> runAction(ctx, name(ctx), "close", false))))
                .then(Commands.literal("menu")
                        .then(playerArg().executes(ctx -> menu(ctx, name(ctx)))))
                // ---------------- 死亡 / 重生 ----------------
                // ---------------- 创造物品 / 游戏模式 ----------------
                .then(Commands.literal("gamemode")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .then(Commands.argument("mode", StringArgumentType.word())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(
                                                new String[]{"survival", "creative", "adventure", "spectator"}, b))
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "gamemode " + StringArgumentType.getString(ctx, "mode"), false)))))
                .then(Commands.literal("creative")
                        .then(Commands.literal("give")
                                .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                        .then(Commands.argument("item", StringArgumentType.greedyString())
                                                .executes(ctx -> runAction(ctx, name(ctx),
                                                        "creativegive " + StringArgumentType.getString(ctx, "item"), false)))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                        .then(Commands.argument("slot", IntegerArgumentType.integer(1, 45))
                                                .then(Commands.argument("item", StringArgumentType.greedyString())
                                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                                "creativeset " + IntegerArgumentType.getInteger(ctx, "slot") + " "
                                                                        + StringArgumentType.getString(ctx, "item"), false)))))))
                // ---------------- 载具 ----------------
                .then(Commands.literal("ride")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .executes(ctx -> runAction(ctx, name(ctx), "ride", false))
                                .then(Commands.argument("entity", StringArgumentType.greedyString())
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "ride " + StringArgumentType.getString(ctx, "entity"), false)))))
                .then(Commands.literal("dismount")
                        .then(playerArg().executes(ctx -> runAction(ctx, name(ctx), "dismount", true))))
                .then(Commands.literal("kill")
                        .then(playerArg().executes(ctx -> runAction(ctx, name(ctx), "kill", false))))
                .then(Commands.literal("respawn")
                        .then(playerArg().executes(ctx -> runAction(ctx, name(ctx), "respawn", false))))
                .then(Commands.literal("op")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .executes(ctx -> runAction(ctx, name(ctx), "op true", false))
                                .then(Commands.literal("false")
                                        .executes(ctx -> runAction(ctx, name(ctx), "op false", false)))))
                // ---------------- dump ----------------
                .then(Commands.literal("dump")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .executes(ctx -> dump(ctx, name(ctx), "full"))
                                .then(Commands.argument("kind", StringArgumentType.word())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(
                                                new String[]{"full", "nbt", "cap", "mem", "state", "history"}, b))
                                        .executes(ctx -> dump(ctx, name(ctx), StringArgumentType.getString(ctx, "kind"))))))
                // ---------------- 脚本 ----------------
                .then(Commands.literal("script")
                        .then(Commands.literal("run")
                                .then(Commands.argument("file", StringArgumentType.word())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(
                                                ScriptManager.get(c.getSource().getServer()).listScripts(), b))
                                        .executes(ctx -> scriptRun(ctx, StringArgumentType.getString(ctx, "file"), false, false))
                                        .then(Commands.literal("continue")
                                                .executes(ctx -> scriptRun(ctx, StringArgumentType.getString(ctx, "file"), true, false)))
                                        .then(Commands.literal("--json")
                                                .executes(ctx -> scriptRun(ctx, StringArgumentType.getString(ctx, "file"), false, true))
                                                .then(Commands.literal("continue")
                                                        .executes(ctx -> scriptRun(ctx, StringArgumentType.getString(ctx, "file"), true, true))))))
                        .then(Commands.literal("list").executes(ExFakePlayerCommand::scriptList))
                        .then(Commands.literal("status").executes(ExFakePlayerCommand::scriptStatus))
                        .then(Commands.literal("stop")
                                .then(Commands.argument("runId", StringArgumentType.word())
                                        .executes(ExFakePlayerCommand::scriptStop))))
                // ---------------- 自测 ----------------
                .then(Commands.literal("selftest").executes(ExFakePlayerCommand::selftest))
                // ---------------- 渲染导出（通过已连接的 runClient 客户端执行） ----------------
                .then(Commands.literal("render")
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS)
                                .executes(ctx -> runAction(ctx, name(ctx), "render " + name(ctx), true))
                                .then(Commands.argument("type", StringArgumentType.word())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(new String[]{"views", "obj"}, b))
                                        .executes(ctx -> runAction(ctx, name(ctx),
                                                "render " + name(ctx) + " " + StringArgumentType.getString(ctx, "type"), true))
                                        .then(Commands.argument("size", IntegerArgumentType.integer(64, 2048))
                                                .executes(ctx -> runAction(ctx, name(ctx),
                                                        "render " + name(ctx) + " " + StringArgumentType.getString(ctx, "type")
                                                                + " " + IntegerArgumentType.getInteger(ctx, "size"), true))))));
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> playerArg() {
        return Commands.argument("target", StringArgumentType.word()).suggests(FAKE_PLAYERS);
    }

    private static String name(CommandContext<CommandSourceStack> ctx) {
        return StringArgumentType.getString(ctx, "target");
    }

    private static String args(Vec3 vec) {
        return vec.x + " " + vec.y + " " + vec.z;
    }

    private static String args(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    // ------------------------------------------------------------------
    // 执行辅助
    // ------------------------------------------------------------------

    private static int triggerCmd(CommandContext<CommandSourceStack> ctx) {
        List<String> tokens = ScriptParser.tokenize(StringArgumentType.getString(ctx, "args"));
        return feedback(ctx.getSource(), WorldTriggers.handle(ctx.getSource().getLevel(), tokens));
    }

    private static int snapshotList(CommandContext<CommandSourceStack> ctx) {
        var names = SnapshotStore.names(ctx.getSource().getServer());
        return feedback(ctx.getSource(), ActionResult.success("snapshots: " + (names.isEmpty() ? "(none)" : names)));
    }

    private static int snapshotClear(CommandContext<CommandSourceStack> ctx) {
        String snapshotName = StringArgumentType.getString(ctx, "name");
        boolean removed = SnapshotStore.clear(ctx.getSource().getServer(), snapshotName);
        return feedback(ctx.getSource(), removed
                ? ActionResult.success("cleared snapshot '" + snapshotName + "'")
                : ActionResult.failed("snapshot not found: " + snapshotName));
    }

    private static int snapshotSave(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String snapshotName = StringArgumentType.getString(ctx, "name");
        try {
            BlockPos a = BlockPosArgument.getLoadedBlockPos(ctx, "from");
            BlockPos b = BlockPosArgument.getLoadedBlockPos(ctx, "to");
            int volume = SnapshotStore.save(source.getServer(), source.getLevel(), snapshotName, a, b);
            return feedback(source, ActionResult.success("saved snapshot '" + snapshotName + "' (" + volume + " blocks)"));
        } catch (IllegalArgumentException e) {
            return feedback(source, ActionResult.failed(e.getMessage()));
        }
    }

    private static int feedback(CommandSourceStack source, ActionResult result) {
        if (result.isOk()) {
            source.sendSuccess(() -> Component.literal("[efp] " + result.message()), false);
            return 1;
        }
        source.sendFailure(Component.literal("[efp] " + result.message()));
        return 0;
    }

    private static int spawn(CommandContext<CommandSourceStack> ctx, String optionsText) {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        List<String> tokens = ScriptParser.tokenize(optionsText);
        SpawnOptions options = SpawnOptions.parse(source.getServer(), tokens, source.getPosition());
        if (options.error != null) {
            source.sendFailure(Component.literal("[efp] " + options.error));
            return 0;
        }
        var level = options.level != null ? options.level : source.getLevel();
        Vec3 pos;
        if (options.pos != null) {
            pos = options.pos;
        } else if (level != source.getLevel()) {
            pos = Vec3.atBottomCenterOf(level.getRespawnData().globalPos().pos());
        } else {
            pos = source.getPosition();
        }
        float yaw = options.yaw != null ? options.yaw : source.getRotation().y;
        float pitch = options.pitch != null ? options.pitch : source.getRotation().x;
        ActionResult result = FakePlayerManager.get(source.getServer()).spawn(name, level, pos, yaw, pitch, null);
        if (result.isSuccess() && options.gameMode != null) {
            FakePlayerController controller = FakePlayerManager.get(source.getServer()).get(name);
            if (controller != null) {
                ActionResult gm = controller.actions().setGameMode(options.gameMode.getName());
                result = gm.isOk()
                        ? ActionResult.success(result.message() + " gamemode=" + options.gameMode.getName(), result.data())
                        : ActionResult.success(result.message() + " (gamemode not applied: " + gm.message() + ")", result.data());
            }
        }
        return feedback(source, result);
    }

    private static int events(CommandSourceStack source, @Nullable String type, int limit) {
        EventLog log = EventLog.get(source.getServer());
        if (type == null) {
            var counts = log.countsSnapshot();
            source.sendSuccess(() -> Component.literal("[efp] events total=" + log.total()
                    + (counts.isEmpty() ? " (use /efp events <type> or clearevents in scripts)" : " " + counts)), false);
        } else {
            source.sendSuccess(() -> Component.literal("[efp] event " + type + " count=" + log.count(type)), false);
        }
        for (EventLog.Entry entry : log.recent(type == null ? "*" : type, null, limit)) {
            source.sendSuccess(() -> Component.literal(" - [" + entry.tick() + "] " + entry.type()
                    + ": " + entry.summary()), false);
        }
        return 1;
    }

    private static int remove(CommandContext<CommandSourceStack> ctx, String target) {
        return feedback(ctx.getSource(), FakePlayerManager.get(ctx.getSource().getServer()).remove(target));
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        FakePlayerManager manager = FakePlayerManager.get(source.getServer());
        if (manager.all().isEmpty()) {
            source.sendSuccess(() -> Component.literal("[efp] no fake players"), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal("[efp] fake players (" + manager.all().size() + "):"), false);
        for (FakePlayerController controller : manager.all()) {
            source.sendSuccess(() -> Component.literal(" - " + controller.name()
                    + " @ " + controller.player().blockPosition().toShortString()
                    + " " + controller.player().level().dimension().identifier()
                    + " health=" + controller.player().getHealth()), false);
        }
        return manager.all().size();
    }

    private static int info(CommandContext<CommandSourceStack> ctx, String target) {
        CommandSourceStack source = ctx.getSource();
        FakePlayerController controller = FakePlayerManager.get(source.getServer()).get(target);
        if (controller == null) {
            source.sendFailure(Component.literal("[efp] no fake player named '" + target + "'"));
            return 0;
        }
        var snapshot = controller.actions().snapshot();
        source.sendSuccess(() -> Component.literal("[efp] " + controller.name() + ":"), false);
        snapshot.forEach((key, value) -> source.sendSuccess(() ->
                Component.literal(" - " + key + " = " + value), false));
        return 1;
    }

    private static int pos(CommandContext<CommandSourceStack> ctx, String target) {
        CommandSourceStack source = ctx.getSource();
        FakePlayerController controller = FakePlayerManager.get(source.getServer()).get(target);
        if (controller == null) {
            source.sendFailure(Component.literal("[efp] no fake player named '" + target + "'"));
            return 0;
        }
        var player = controller.player();
        source.sendSuccess(() -> Component.literal(String.format("[efp] %s @ %s %s (%.3f, %.3f, %.3f) yaw=%.1f pitch=%.1f",
                controller.name(), player.level().dimension().identifier(), player.blockPosition().toShortString(),
                player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot())), false);
        return 1;
    }

    private static int diag(CommandContext<CommandSourceStack> ctx, String target) {
        CommandSourceStack source = ctx.getSource();
        FakePlayerController controller = FakePlayerManager.get(source.getServer()).get(target);
        if (controller == null) {
            source.sendFailure(Component.literal("[efp] no fake player named '" + target + "'"));
            return 0;
        }
        for (String line : com.lisheng.exfakeplayer.server.ServerDiagnostics.describe(controller)) {
            source.sendSuccess(() -> Component.literal("[diag] " + line), false);
        }
        return 1;
    }

    private static int recipeCheck(CommandContext<CommandSourceStack> ctx, String target) {
        CommandSourceStack source = ctx.getSource();
        FakePlayerController controller = FakePlayerManager.get(source.getServer()).get(target);
        if (controller == null) {
            source.sendFailure(Component.literal("[efp] no fake player named '" + target + "'"));
            return 0;
        }
        for (String line : com.lisheng.exfakeplayer.server.ServerDiagnostics.recipeCheck(controller)) {
            source.sendSuccess(() -> Component.literal("[recipecheck] " + line), false);
        }
        return 1;
    }

    private static int runAction(CommandContext<CommandSourceStack> ctx, String target, String actionLine, boolean asyncFeedback) {
        CommandSourceStack source = ctx.getSource();
        FakePlayerController controller = FakePlayerManager.get(source.getServer()).get(target);
        if (controller == null) {
            source.sendFailure(Component.literal("[efp] no fake player named '" + target + "'"));
            return 0;
        }
        List<String> tokens = ScriptParser.tokenize(actionLine);
        if (tokens.isEmpty()) {
            source.sendFailure(Component.literal("[efp] empty action"));
            return 0;
        }
        String action = tokens.get(0);
        List<String> args = tokens.subList(1, tokens.size());
        ActionResult result = ActionDispatcher.execute(controller, action, args, asyncFeedback ? completed -> {
            if (completed.isOk()) {
                source.sendSuccess(() -> Component.literal("[efp] " + completed.message()), false);
            } else {
                source.sendFailure(Component.literal("[efp] " + completed.message()));
            }
        } : null);
        return feedback(source, result);
    }

    private static int dump(CommandContext<CommandSourceStack> ctx, String target, String kind) {
        CommandSourceStack source = ctx.getSource();
        FakePlayerController controller = FakePlayerManager.get(source.getServer()).get(target);
        if (controller == null) {
            source.sendFailure(Component.literal("[efp] no fake player named '" + target + "'"));
            return 0;
        }
        return feedback(source, controller.dump().dump(kind));
    }

    private static int menu(CommandContext<CommandSourceStack> ctx, String target) {
        CommandSourceStack source = ctx.getSource();
        FakePlayerController controller = FakePlayerManager.get(source.getServer()).get(target);
        if (controller == null) {
            source.sendFailure(Component.literal("[efp] no fake player named '" + target + "'"));
            return 0;
        }
        var snapshot = controller.actions().gui().menuSnapshot();
        source.sendSuccess(() -> Component.literal("[menu] " + snapshot.get("menu")
                + " slots=" + snapshot.get("slots") + " carried=" + snapshot.get("carried")), false);
        @SuppressWarnings("unchecked")
        var slots = (java.util.List<java.util.Map<String, Object>>) snapshot.get("nonEmptySlots");
        for (var slot : slots) {
            source.sendSuccess(() -> Component.literal("  " + slot), false);
        }
        return 1;
    }

    private static int help(CommandSourceStack source) {
        String[] lines = {
                "/efp spawn <name> [at x y z] [facing yaw pitch] [in <gamemode|dimension>]  生成真实假玩家",
                "/efp remove <name>               移除假玩家（保存数据并退出）",
                "/efp list | info <name> | pos <name> | menu <name>",
                "/efp tick [freeze|unfreeze|step <n>|rate <tps>|sprint|unsprint|stop|status]  时间控制（1.20.1 混入实现）",
                "/efp events [list|clear|<type>]  服务端事件日志（join/leave/hurt/death/block_break/block_place/use_block/pickup/chat/advancement/trade...）",
                "/efp key <name> <tap|press|hold|down|up> <key> [times] [interval]",
                "/efp key <name> <key> <once|continuous|interval <ticks>>   ActionPack 风格持续/周期动作（如 key name attack continuous / key name use interval 5）",
                "/efp stop <name>                 停止全部持续动作、按键、挖掘与物品使用",
                "/efp look <name> <yaw> <pitch> | lookat <name> <x y z> | move <name> <x y z>",
                "/efp mine <name> [pos]           完整破坏流程（按住-进度-破坏-STOP）",
                "/efp use <name> [holdTicks] | useon <name> <pos> [face] | attack/interact <name> [entity]",
                "/efp interactat <name> [entity] [rx ry rz]  带精确命中点的右键（马/羊角兽装备、盔甲架、船）",
                "/efp slot|drop|swap|swing <name> ...   drop 支持 [mainhand|offhand|slot:<0-40>] [all]",
                "/efp jump <name> | run <name> wakeup | run <name> packets clear|status",
                "/efp openmenu <name> <inventory|crafting> | openblock <name> <pos>",
                "/efp recipe <name> <id> [shift] | click <name> <slot|find:item|-999> [mode] | find <name> <item> | close <name>",
                "/efp drag <name> <slots e.g. 1-9> [left|right|middle]  GUI 拖拽分配",
                "/efp gamemode <name> <mode> | creative give|set ... | ride|dismount <name>",
                "/efp kill <name> | respawn <name>",
                "/efp chat <name> <msg> | cmd <name> <command>",
                "/efp dump <name> [full|nbt|cap|mem|state|history]",
                "/efp run <name> <action ...>      万能动作通道",
                "/efp 测试动作：useair [n] | sneak on|off|toggle | pdset <key> <value> | pdget <key> | cooldown clear [itemId|all]",
                "/efp 状态准备：blockdata merge <x y z> <snbt> | containerset <x y z> <slot> <item> [count] [snbt]",
                "/efp 夹具：fixture platform <r> | fixture arena [r] | fixture player | cleanup entities tag:<tag> | cleanup blocks <x1 y1 z1> <x2 y2 z2>",
                "/efp 视觉：assert render [player] <view> <baseline> <threshold>（需 runClient 在线；无基线自动记录）",
                "/efp 故障注入：random seed <n>|next <d> | net delay|reorder|clear|status | disconnect|reconnect",
                "/efp 扩展 SPI：ExFakePlayerTestPlugin（ExFakePlayerTestPluginEvent.registerListener(...) 或 ServiceLoader）",
                "/efp script run <file> [continue] [--json] | list | status | stop <runId>",
                "/efp script 控制流：if/elif/else、while、loop（运行时）、break/continue、include、fork <label>/join <label>、wait <n> fast、tick ...、clearevents",
                "/efp script 观测：capture <var> e:<selector> health|effect:<id> | block <pos> <nbtPath> | container <pos> <slot> | event <type> count|last",
                "/efp script 断言：assert event <type> [count <op> <n>] [contains <text>]；bot assert title|subtitle|actionbar|sound|particle|packet ...",
                "/efp selftest                     内置自动化验收脚本",
                "客户端命令：/efpclient render views <player> [size] [views] | render obj <player> | render list"
        };
        for (String line : lines) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    // ------------------------------------------------------------------
    // 脚本
    // ------------------------------------------------------------------

    private static int scriptRun(CommandContext<CommandSourceStack> ctx, String file,
                                 boolean continueOnError, boolean jsonOutput) {
        CommandSourceStack source = ctx.getSource();
        ScriptManager manager = ScriptManager.get(source.getServer());
        try {
            String content = manager.readScript(file);
            ScriptRunner runner = manager.run(file, content, source, !continueOnError, 24000);
            if (jsonOutput) {
                // 机器可读启动回执：runId/state/json/xml/log 路径；最终结果写入 runner.jsonFile()
                String ack = runner.toJson().toString();
                source.sendSuccess(() -> Component.literal(ack), false);
            } else {
                source.sendSuccess(() -> Component.literal("[efp] script started: " + runner.runId()
                        + " (" + file + "), log: " + runner.logFile()), false);
            }
            return 1;
        } catch (ScriptParser.ScriptException e) {
            source.sendFailure(Component.literal(jsonOutput
                    ? "{\"error\":\"parse error\",\"message\":\"" + e.getMessage().replace("\"", "'") + "\"}"
                    : "[efp] script parse error: " + e.getMessage()));
            return 0;
        } catch (Exception e) {
            source.sendFailure(Component.literal(jsonOutput
                    ? "{\"error\":\"script error\",\"message\":\"" + e.getMessage().replace("\"", "'") + "\"}"
                    : "[efp] script error: " + e.getMessage()));
            return 0;
        }
    }

    private static int scriptList(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        List<String> scripts = ScriptManager.get(source.getServer()).listScripts();
        if (scripts.isEmpty()) {
            source.sendSuccess(() -> Component.literal("[efp] no scripts in "
                    + ScriptManager.get(source.getServer()).baseDirectory()), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal("[efp] scripts in "
                + ScriptManager.get(source.getServer()).baseDirectory() + ":"), false);
        for (String script : scripts) {
            source.sendSuccess(() -> Component.literal(" - " + script), false);
        }
        return scripts.size();
    }

    private static int scriptStatus(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ScriptManager manager = ScriptManager.get(source.getServer());
        source.sendSuccess(() -> Component.literal("[efp] running scripts: " + manager.running().size()), false);
        for (ScriptRunner runner : manager.running()) {
            source.sendSuccess(() -> Component.literal(" - " + runner.runId() + " state=" + runner.state()
                    + " ok=" + runner.successCount() + " fail=" + runner.failureCount()), false);
        }
        var finished = manager.finished();
        int shown = Math.min(10, finished.size());
        if (shown > 0) {
            source.sendSuccess(() -> Component.literal("[efp] recent finished:"), false);
            for (int i = 0; i < shown; i++) {
                ScriptRunner runner = finished.get(i);
                source.sendSuccess(() -> Component.literal(" - " + runner.runId() + " " + runner.state()
                        + " ok=" + runner.successCount() + " fail=" + runner.failureCount()
                        + " (" + runner.finishReason() + ")"), false);
            }
        }
        return 1;
    }

    private static int scriptStop(CommandContext<CommandSourceStack> ctx) {
        String runId = StringArgumentType.getString(ctx, "runId");
        boolean stopped = ScriptManager.get(ctx.getSource().getServer()).stop(runId);
        if (stopped) {
            ctx.getSource().sendSuccess(() -> Component.literal("[efp] stopping " + runId), false);
            return 1;
        }
        ctx.getSource().sendFailure(Component.literal("[efp] no running script " + runId));
        return 0;
    }

    private static final String SELFTEST_SCRIPT = String.join("\n",
            "# Ex Fake Player 内置自测",
            "despawn selftest_bot",
            "spawn selftest_bot at 2 200 2",
            "wait 20",
            "server gamemode survival selftest_bot",
            "# 出生点保护区内需要 OP 才能破坏/交互方块",
            "selftest_bot op true",
            "server fill 0 199 0 4 199 4 minecraft:stone",
            "server setblock 2 200 0 minecraft:dirt",
            "selftest_bot move 2.5 200 2.5",
            "selftest_bot lookat 2.5 200.5 0.5",
            "wait 10",
            "selftest_bot assert alive",
            "# 完整破坏流程",
            "selftest_bot mine 2 200 0",
            "selftest_bot assert block 2 200 0 minecraft:air",
            "# 按键移动",
            "selftest_bot key hold forward 10",
            "# 2x2 背包合成：4 planks -> crafting_table",
            "server give selftest_bot minecraft:oak_planks 4",
            "selftest_bot click find:minecraft:oak_planks left",
            "selftest_bot click 1 right",
            "selftest_bot click 2 right",
            "selftest_bot click 3 right",
            "selftest_bot click 4 right",
            "selftest_bot click 0 shift",
            "selftest_bot assert inv minecraft:crafting_table 1",
            "# 脚本变量 / 表达式 / 循环变量 / 条件等待",
            "set acc 0",
            "loop 3 as i {",
            "    calc acc ${acc} + 2",
            "}",
            "assert var acc 6",
            "capture px selftest_bot x",
            "capture py selftest_bot y",
            "capture pz selftest_bot z",
            "selftest_bot assert pos ${px} ${py} ${pz} 0.2",
            "waituntil selftest_bot alive timeout 100",
            "server setblock 2 201 0 minecraft:stone",
            "waituntil block 2 201 0 minecraft:stone timeout 100",
            "# 创造物品包（无需 OP）",
            "selftest_bot gamemode creative",
            "selftest_bot creativegive minecraft:diamond_sword 1",
            "selftest_bot assert inv minecraft:diamond_sword 1",
            "selftest_bot creativegive minecraft:diamond_sword 1 {display:{Name:'{\"text\":\"SelftestSword\"}'}}",
            "selftest_bot creativeset 45 minecraft:shield 1",
            "selftest_bot assert inv minecraft:shield 1",
            "selftest_bot gamemode survival",
            "# 载具：上船 -> 划船 -> 下船",
            "server summon minecraft:boat 2 200 2 {Type:oak}",
            "wait 2",
            "selftest_bot ride",
            "selftest_bot assert riding minecraft:boat",
            "selftest_bot key hold forward 10",
            "selftest_bot assert riding",
            "selftest_bot dismount",
            "selftest_bot assert notriding",
            "# 状态 dump",
            "selftest_bot dump full",
            "selftest_bot dump cap",
            "selftest_bot dump mem",
            "# 死亡与重生（点击重生按钮）",
            "selftest_bot kill",
            "wait 5",
            "selftest_bot assert dead",
            "selftest_bot respawn",
            "selftest_bot assert alive",
            "say selftest finished",
            "log selftest complete"
    );

    private static int selftest(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ScriptManager manager = ScriptManager.get(source.getServer());
        try {
            ScriptRunner runner = manager.run("selftest", SELFTEST_SCRIPT, source, true, 6000);
            source.sendSuccess(() -> Component.literal("[efp] selftest started: " + runner.runId()
                    + " (log: " + runner.logFile() + ")"), false);
            return 1;
        } catch (ScriptParser.ScriptException e) {
            source.sendFailure(Component.literal("[efp] selftest parse error: " + e.getMessage()));
            return 0;
        }
    }
}
