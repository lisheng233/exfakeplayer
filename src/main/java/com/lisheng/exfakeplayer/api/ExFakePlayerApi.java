package com.lisheng.exfakeplayer.api;

import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.lisheng.exfakeplayer.server.FakePlayerManager;
import com.lisheng.exfakeplayer.server.script.ScriptManager;
import com.lisheng.exfakeplayer.server.script.ScriptParser;
import com.lisheng.exfakeplayer.server.script.ScriptRunner;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Ex Fake Player 的静态 API 入口。 */
public final class ExFakePlayerApi {

    private ExFakePlayerApi() {
    }

    public static ActionResult spawn(MinecraftServer server, String name, WorldServer level, double x, double y, double z) {
        return FakePlayerManager.get(server).spawn(name, level, x, y, z, 0.0F, 0.0F, null);
    }

    public static ActionResult spawn(MinecraftServer server, String name, WorldServer level, double x, double y, double z,
                                     float yaw, float pitch, @Nullable UUID uuid) {
        return FakePlayerManager.get(server).spawn(name, level, x, y, z, yaw, pitch, uuid);
    }

    public static ActionResult remove(MinecraftServer server, String name) {
        return FakePlayerManager.get(server).remove(name);
    }

    public static Optional<FakePlayerHandle> get(MinecraftServer server, String name) {
        FakePlayerController controller = FakePlayerManager.get(server).get(name);
        return controller == null ? Optional.<FakePlayerHandle>empty() : Optional.of(new FakePlayerHandle(controller));
    }

    public static List<FakePlayerHandle> list(MinecraftServer server) {
        List<FakePlayerHandle> handles = new ArrayList<FakePlayerHandle>();
        for (FakePlayerController controller : FakePlayerManager.get(server).all()) {
            handles.add(new FakePlayerHandle(controller));
        }
        return handles;
    }

    public static ScriptRunner runScript(MinecraftServer server, String scriptName, String source,
                                         @Nullable ICommandSender initiator, boolean failFast) throws ScriptParser.ScriptException {
        return ScriptManager.get(server).run(scriptName, source, initiator, failFast, 24000);
    }
}
