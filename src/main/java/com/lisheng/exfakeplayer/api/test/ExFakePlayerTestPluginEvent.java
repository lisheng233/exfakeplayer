package com.lisheng.exfakeplayer.api.test;

import net.minecraftforge.eventbus.api.Event;

import java.util.Objects;

/**
 * 插件注册事件：在服务器启动阶段（{@code ServerStartingEvent}，FORGE 总线已 start）
 * 由 Ex Fake Player 在 {@code MinecraftForge.EVENT_BUS} 上发布一次。
 * 此时所有模组的构造与 @EventBusSubscriber 注册都已完成，早于任何命令/脚本执行。
 *
 * <pre>{@code
 * @Mod.EventBusSubscriber(modid = "mymod", bus = Mod.EventBusSubscriber.Bus.FORGE)
 * public final class MyEvents {
 *     @SubscribeEvent
 *     public static void onTestPlugins(ExFakePlayerTestPluginEvent event) {
 *         event.register(new MyTestPlugin());
 *     }
 * }
 * }</pre>
 */
public class ExFakePlayerTestPluginEvent extends Event {

    @FunctionalInterface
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
