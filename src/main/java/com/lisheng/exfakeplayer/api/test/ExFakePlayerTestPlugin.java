package com.lisheng.exfakeplayer.api.test;

/**
 * 测试扩展插件接口：模组可实现该接口并通过 ServiceLoader 或 {@link ExFakePlayerTestPluginEvent} 注册。
 */
public interface ExFakePlayerTestPlugin {

    String id();

    void register(TestExtensions extensions);
}
