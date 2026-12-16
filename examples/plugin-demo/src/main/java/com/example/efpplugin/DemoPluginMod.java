package com.example.efpplugin;

import net.minecraftforge.fml.common.Mod;

/**
 * 示例插件 mod 入口。插件注册见 {@link DemoPluginEvents}（@EventBusSubscriber）
 * 与 META-INF/services（ServiceLoader），框架按插件 id 自动去重。
 */
@Mod(DemoPluginMod.MOD_ID)
public final class DemoPluginMod {

    public static final String MOD_ID = "efp_plugin_demo";
}
