package com.lisheng.exfakeplayer.api.test;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 插件注册事件（Fabric 版）：在服务器启动阶段（{@code SERVER_STARTING}）发布一次。
 * 此时所有模组的 {@code onInitialize} 都已完成，早于任何命令/脚本执行。
 *
 * <p>其它模组在自己的 {@code ModInitializer} 中订阅：</p>
 *
 * <pre>{@code
 * ExFakePlayerTestPluginEvent.registerListener(event -> event.register(new MyTestPlugin()));
 * }</pre>
 */
public class ExFakePlayerTestPluginEvent {

    @FunctionalInterface
    public interface Registrar {
        void register(ExFakePlayerTestPlugin plugin);
    }

    /** 事件监听器接口。 */
    @FunctionalInterface
    public interface Listener {
        void onPluginEvent(ExFakePlayerTestPluginEvent event);
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private final Registrar registrar;

    public ExFakePlayerTestPluginEvent(Registrar registrar) {
        this.registrar = Objects.requireNonNull(registrar, "registrar");
    }

    public void register(ExFakePlayerTestPlugin plugin) {
        this.registrar.register(plugin);
    }

    /** 订阅插件注册事件（任意时刻可调用，线程安全）。 */
    public static void registerListener(Listener listener) {
        if (listener != null) {
            LISTENERS.add(listener);
        }
    }

    /** 发布事件（由框架在服务器启动阶段调用一次）。 */
    public static void post(Registrar registrar) {
        ExFakePlayerTestPluginEvent event = new ExFakePlayerTestPluginEvent(registrar);
        for (Listener listener : LISTENERS) {
            listener.onPluginEvent(event);
        }
    }
}
