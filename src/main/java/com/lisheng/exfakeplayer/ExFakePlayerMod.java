package com.lisheng.exfakeplayer;

import com.lisheng.exfakeplayer.command.CommandEfp;
import com.lisheng.exfakeplayer.network.NetworkHandler;
import com.lisheng.exfakeplayer.server.FakePlayerManager;
import com.lisheng.exfakeplayer.server.RenderRequests;
import com.lisheng.exfakeplayer.server.action.FixtureActions;
import com.lisheng.exfakeplayer.server.event.EventLog;
import com.lisheng.exfakeplayer.server.plugin.PluginManager;
import com.lisheng.exfakeplayer.server.script.ScriptManager;
import com.lisheng.exfakeplayer.server.script.SnapshotStore;
import com.lisheng.exfakeplayer.server.tick.TickControl;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.Logger;

/**
 * Ex Fake Player：真实假玩家测试框架（Minecraft 1.12.2 / Forge 14.23.5.2860）。
 */
@Mod(modid = ExFakePlayerMod.MOD_ID, name = "Ex Fake Player", version = "1.12.2-0.3.0",
        acceptedMinecraftVersions = "[1.12.2]", acceptableRemoteVersions = "*")
public class ExFakePlayerMod {

    public static final String MOD_ID = "exfakeplayer";
    public static Logger logger;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        logger = event.getModLog();
        NetworkHandler.register();
        MinecraftForge.EVENT_BUS.register(this);
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        if (net.minecraftforge.fml.common.FMLCommonHandler.instance().getSide().isClient()) {
            com.lisheng.exfakeplayer.client.ClientSetup.register();
        }
        logger.info("Ex Fake Player loaded (1.12.2)");
    }

    @Mod.EventHandler
    public void onServerStarting(FMLServerStartingEvent event) {
        PluginManager.bootstrap();
        PluginManager.postPluginEvent();
        event.registerServerCommand(new CommandEfp());
    }

    @Mod.EventHandler
    public void onServerStopped(FMLServerStoppedEvent event) {
        MinecraftServer server = net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server != null) {
            FakePlayerManager.onServerStopped(server);
            ScriptManager.onServerStopped(server);
            EventLog.onServerStopped(server);
            SnapshotStore.onServerStopped(server);
            FixtureActions.onServerStopped(server);
        }
        RenderRequests.reset();
        TickControl.reset();
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        MinecraftServer server = net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server == null) {
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            if (TickControl.beginTick()) {
                FakePlayerManager.get(server).tickPre();
            }
        } else {
            if (TickControl.tickActive()) {
                FakePlayerManager.get(server).tickPost();
            }
            ScriptManager.get(server).tick();
            RenderRequests.tick(server);
        }
    }
}
