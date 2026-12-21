package com.lisheng.exfakeplayer;

import com.lisheng.exfakeplayer.command.ExFakePlayerCommand;
import com.lisheng.exfakeplayer.network.ExFakePlayerNetwork;
import com.lisheng.exfakeplayer.server.FakePlayerManager;
import com.lisheng.exfakeplayer.server.RenderRequests;
import com.lisheng.exfakeplayer.server.plugin.PluginManager;
import com.lisheng.exfakeplayer.server.script.ScriptManager;
import com.mojang.logging.LogUtils;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;

/**
 * Ex Fake Player：真实假玩家测试框架（Minecraft 26.3 / Fabric）。
 */
public class ExFakePlayerMod implements ModInitializer {

    public static final String MOD_ID = "exfakeplayer";
    public static final Logger LOGGER = LogUtils.getLogger();

    @Override
    public void onInitialize() {
        ExFakePlayerNetwork.register();

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                ExFakePlayerCommand.register(dispatcher));

        // 插件注册：ServiceLoader + 自定义事件（服务器启动阶段发布一次，早于任何命令/脚本执行）
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            PluginManager.bootstrap();
            PluginManager.postPluginEvent();
        });

        ServerTickEvents.START_SERVER_TICK.register(server -> FakePlayerManager.get(server).tickPre());

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            FakePlayerManager.get(server).tickPost();
            ScriptManager.get(server).tick();
            RenderRequests.tick(server);
        });

        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            FakePlayerManager.onServerStopped(server);
            ScriptManager.onServerStopped(server);
            RenderRequests.reset();
        });

        LOGGER.info("Ex Fake Player loaded (Minecraft 26.3 / Fabric)");
    }
}
