package com.lisheng.exfakeplayer;

import com.lisheng.exfakeplayer.command.ExFakePlayerCommand;
import com.lisheng.exfakeplayer.network.ExFakePlayerNetwork;
import com.lisheng.exfakeplayer.server.FakePlayerManager;
import com.lisheng.exfakeplayer.server.RenderRequests;
import com.lisheng.exfakeplayer.server.plugin.PluginManager;
import com.lisheng.exfakeplayer.server.script.ScriptManager;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * Ex Fake Player：真实假玩家测试框架（NeoForge 1.21.1）。
 */
@Mod(ExFakePlayerMod.MOD_ID)
public class ExFakePlayerMod {

    public static final String MOD_ID = "exfakeplayer";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ExFakePlayerMod(IEventBus modEventBus) {
        NeoForge.EVENT_BUS.register(this);
        ExFakePlayerNetwork.register(modEventBus);
        modEventBus.addListener(this::onCommonSetup);
        LOGGER.info("Ex Fake Player loaded");
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(PluginManager::bootstrap);
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        ExFakePlayerCommand.register(event.getDispatcher());
    }

    /**
     * 游戏总线在 ServerStartingEvent 阶段已经 start，插件注册事件在这里发布。
     */
    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        PluginManager.postPluginEvent();
    }

    @SubscribeEvent
    public void onServerTickPre(ServerTickEvent.Pre event) {
        FakePlayerManager.get(event.getServer()).tickPre();
    }

    @SubscribeEvent
    public void onServerTickPost(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        FakePlayerManager.get(server).tickPost();
        ScriptManager.get(server).tick();
        RenderRequests.tick(server);
    }

    @SubscribeEvent
    public void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer server = event.getServer();
        FakePlayerManager.onServerStopped(server);
        ScriptManager.onServerStopped(server);
        RenderRequests.reset();
    }
}
