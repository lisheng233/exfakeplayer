package com.lisheng.exfakeplayer.api;

import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.lisheng.exfakeplayer.server.FakePlayerManager;
import com.lisheng.exfakeplayer.server.script.ScriptManager;
import com.lisheng.exfakeplayer.server.script.ScriptParser;
import com.lisheng.exfakeplayer.server.script.ScriptRunner;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Ex Fake Player 的静态 API 入口。
 *
 * <pre>{@code
 * ActionResult r = ExFakePlayerApi.spawn(server, "bot1", overworld, Vec3(0,65,0));
 * ExFakePlayerApi.get(server, "bot1").ifPresent(bot -> {
 *     bot.look(0, 0);
 *     bot.holdKey(FakeKey.FORWARD, 40);
 *     bot.execute("mine 10 63 5", result -> LOGGER.info("mine: {}", result.message()));
 *     bot.dump("cap");
 * });
 * }</pre>
 */
public final class ExFakePlayerApi {

    private ExFakePlayerApi() {
    }

    public static ActionResult spawn(MinecraftServer server, String name, ServerLevel level, Vec3 pos) {
        return FakePlayerManager.get(server).spawn(name, level, pos, 0.0F, 0.0F, null);
    }

    public static ActionResult spawn(MinecraftServer server, String name, ServerLevel level, Vec3 pos,
                                     float yaw, float pitch, @Nullable UUID uuid) {
        return FakePlayerManager.get(server).spawn(name, level, pos, yaw, pitch, uuid);
    }

    public static ActionResult remove(MinecraftServer server, String name) {
        return FakePlayerManager.get(server).remove(name);
    }

    public static Optional<FakePlayerHandle> get(MinecraftServer server, String name) {
        FakePlayerController controller = FakePlayerManager.get(server).get(name);
        return controller == null ? Optional.empty() : Optional.of(new FakePlayerHandle(controller));
    }

    public static List<FakePlayerHandle> list(MinecraftServer server) {
        return FakePlayerManager.get(server).all().stream().map(FakePlayerHandle::new).toList();
    }

    public static ScriptRunner runScript(MinecraftServer server, String scriptName, String source,
                                         @Nullable CommandSourceStack initiator, boolean failFast) throws ScriptParser.ScriptException {
        return ScriptManager.get(server).run(scriptName, source, initiator, failFast, 24000);
    }
}
