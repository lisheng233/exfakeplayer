package com.example.efpplugin;

import com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPluginEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 通过 Forge 事件注册测试插件（与 ServiceLoader 双路径，框架按 id 去重）。
 */
@Mod.EventBusSubscriber(modid = DemoPluginMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class DemoPluginEvents {

    private DemoPluginEvents() {
    }

    @SubscribeEvent
    public static void onTestPlugins(ExFakePlayerTestPluginEvent event) {
        event.register(new DemoTestPlugin());
    }
}
