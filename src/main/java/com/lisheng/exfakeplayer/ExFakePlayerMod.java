package com.lisheng.exfakeplayer;

import com.lisheng.exfakeplayer.command.ExFakePlayerCommand;
import com.lisheng.exfakeplayer.network.ExFakePlayerNetwork;
import com.lisheng.exfakeplayer.server.FakePlayerManager;
import com.lisheng.exfakeplayer.server.RenderRequests;
import com.lisheng.exfakeplayer.server.script.ScriptManager;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.common.MinecraftForge;
import org.slf4j.Logger;

/**
 * Ex Fake Player：真实假玩家测试框架。
 */
@Mod(ExFakePlayerMod.MOD_ID)
public class ExFakePlayerMod {

    public static final String MOD_ID = "exfakeplayer";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ExFakePlayerMod() {
        MinecraftForge.EVENT_BUS.register(this);
        ExFakePlayerNetwork.register();
        LOGGER.info("Ex Fake Player loaded");
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        ExFakePlayerCommand.register(event.getDispatcher());
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        MinecraftServer server = event.getServer();
        if (event.phase == TickEvent.Phase.START) {
            FakePlayerManager.get(server).tickPre();
        } else {
            FakePlayerManager.get(server).tickPost();
            ScriptManager.get(server).tick();
            RenderRequests.tick(server);
        }
    }

    @SubscribeEvent
    public void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer server = event.getServer();
        FakePlayerManager.onServerStopped(server);
        ScriptManager.onServerStopped(server);
        RenderRequests.reset();
    }
}
