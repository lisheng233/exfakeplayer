package com.lisheng.exfakeplayer.api.test;

/**
 * Ex Fake Player 测试扩展插件。
 *
 * <p>加载方式（任一或同时）：
 * <ul>
 *   <li>Forge 事件：监听 {@link ExFakePlayerTestPluginEvent}（MinecraftForge.EVENT_BUS），
 *       调用 {@code event.register(new MyPlugin())}；</li>
 *   <li>ServiceLoader：在 jar 内提供
 *       {@code META-INF/services/com.lisheng.exfakeplayer.api.test.ExFakePlayerTestPlugin}，
 *       内容为实现类的全限定名（需要 public 无参构造器）。</li>
 * </ul>
 * 同一个 id 只会加载一次（ServiceLoader 与事件重复注册时自动去重）。
 */
public interface ExFakePlayerTestPlugin {

    /**
     * 唯一插件 id（用于去重与日志）。
     */
    String id();

    /**
     * 注册动作/断言/capture/夹具。
     */
    void register(TestExtensions extensions);
}
