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
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import org.slf4j.Logger;

/**
 * Ex Fake Player：真实假玩家测试框架（Minecraft 26.3 / Fabric）。
 */
public class ExFakePlayerMod implements ModInitializer {

    public static final String MOD_ID = "exfakeplayer";
    public static final Logger LOGGER = LogUtils.getLogger();

    @Override
    public void onInitialize() {
        // 服务端事件日志：join/leave/respawn/dimension/hurt/death/block_break/block_place/use_block/pickup/chat/advancement/...
        ServerEventLogger.register();
        ExFakePlayerNetwork.register();

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                ExFakePlayerCommand.register(dispatcher));

        // 插件注册：ServiceLoader + 自定义事件（服务器启动阶段发布一次，早于任何命令/脚本执行）
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            EventLog.setCurrentServer(server);
            PluginManager.bootstrap();
            PluginManager.postPluginEvent();
        });

        ServerTickEvents.START_SERVER_TICK.register(server -> {
            // tick 冻结且没有步进预算时：世界不 tick，假玩家也不驱动（脚本/命令仍在 END 阶段推进）
            if (TickControl.beginTick()) {
                FakePlayerManager.get(server).tickPre();
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (TickControl.tickActive()) {
                FakePlayerManager.get(server).tickPost();
            }
            ScriptManager.get(server).tick();
            RenderRequests.tick(server);
        });

        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            FakePlayerManager.onServerStopped(server);
            ScriptManager.onServerStopped(server);
            RenderRequests.reset();
            TickControl.reset();
            EventLog.onServerStopped(server);
            SnapshotStore.onServerStopped(server);
            FixtureActions.onServerStopped(server);
        });

        LOGGER.info("Ex Fake Player loaded (Minecraft 26.3 / Fabric)");
    }
}
