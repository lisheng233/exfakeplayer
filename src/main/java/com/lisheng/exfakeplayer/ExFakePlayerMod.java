package com.lisheng.exfakeplayer;

import com.lisheng.exfakeplayer.command.ExFakePlayerCommand;
import com.lisheng.exfakeplayer.network.ExFakePlayerNetwork;
import com.lisheng.exfakeplayer.server.FakePlayerManager;
import com.lisheng.exfakeplayer.server.RenderRequests;
import com.lisheng.exfakeplayer.server.action.FixtureActions;
import com.lisheng.exfakeplayer.server.event.EventLog;
import com.lisheng.exfakeplayer.server.event.ServerEventLogger;
import com.lisheng.exfakeplayer.server.plugin.PluginManager;
import com.lisheng.exfakeplayer.server.script.ScriptManager;
import com.lisheng.exfakeplayer.server.script.SnapshotStore;
import com.lisheng.exfakeplayer.server.tick.TickControl;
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
        // 服务端事件日志：join/leave/hurt/death/block_break/block_place/use_block/pickup/chat/advancement/trade...
        NeoForge.EVENT_BUS.register(ServerEventLogger.class);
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
        // tick 冻结且没有步进预算时：世界不 tick，假玩家也不驱动（脚本/命令仍在 Post 阶段推进）
        if (TickControl.beginTick()) {
            FakePlayerManager.get(event.getServer()).tickPre();
        }
    }

    @SubscribeEvent
    public void onServerTickPost(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (TickControl.tickActive()) {
            FakePlayerManager.get(server).tickPost();
        }
        ScriptManager.get(server).tick();
        RenderRequests.tick(server);
    }

    @SubscribeEvent
    public void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer server = event.getServer();
        FakePlayerManager.onServerStopped(server);
        ScriptManager.onServerStopped(server);
        RenderRequests.reset();
        TickControl.reset();
        EventLog.onServerStopped(server);
        SnapshotStore.onServerStopped(server);
        FixtureActions.onServerStopped(server);
    }
}
