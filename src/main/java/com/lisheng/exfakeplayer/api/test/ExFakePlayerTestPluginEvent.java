package com.lisheng.exfakeplayer.api.test;

import net.minecraftforge.fml.common.eventhandler.Event;

import java.util.Objects;

/**
 * 插件注册事件：服务器启动阶段（FMLServerStartingEvent）在 Forge 主事件总线发布一次。
 */
public class ExFakePlayerTestPluginEvent extends Event {

    public interface Registrar {
        void register(ExFakePlayerTestPlugin plugin);
    }

    private final Registrar registrar;

    public ExFakePlayerTestPluginEvent(Registrar registrar) {
        this.registrar = Objects.requireNonNull(registrar, "registrar");
    }

    public void register(ExFakePlayerTestPlugin plugin) {
        this.registrar.register(plugin);
    }
}
