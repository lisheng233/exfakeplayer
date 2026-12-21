package com.lisheng.exfakeplayer.api.test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 插件注册入口（由框架在加载插件时创建）。
 * 动作/断言/夹具名大小写不敏感；capture 前缀同样不区分大小写。
 * 内置动作/断言/夹具优先，插件建议使用带前缀的名字（如 mymod:heal）避免冲突。
 */
public final class TestExtensions {

    private final Map<String, TestActionHandler> actions = new LinkedHashMap<>();
    private final Map<String, TestAssertHandler> assertions = new LinkedHashMap<>();
    private final Map<String, TestCaptureHandler> captures = new LinkedHashMap<>();
    private final Map<String, TestFixtureHandler> fixtures = new LinkedHashMap<>();

    public TestExtensions action(String name, TestActionHandler handler) {
        register(actions, name, handler, "action");
        return this;
    }

    public TestExtensions assertion(String name, TestAssertHandler handler) {
        register(assertions, name, handler, "assertion");
        return this;
    }

    /**
     * 注册 capture 前缀（如 "demo:"）。匹配后 key 为字段去掉前缀的剩余部分。
     */
    public TestExtensions capture(String prefix, TestCaptureHandler handler) {
        register(captures, prefix, handler, "capture prefix");
        return this;
    }

    public TestExtensions fixture(String name, TestFixtureHandler handler) {
        register(fixtures, name, handler, "fixture");
        return this;
    }

    public Map<String, TestActionHandler> actions() {
        return Collections.unmodifiableMap(actions);
    }

    public Map<String, TestAssertHandler> assertions() {
        return Collections.unmodifiableMap(assertions);
    }

    public Map<String, TestCaptureHandler> captures() {
        return Collections.unmodifiableMap(captures);
    }

    public Map<String, TestFixtureHandler> fixtures() {
        return Collections.unmodifiableMap(fixtures);
    }

    private static <T> void register(Map<String, T> map, String name, T handler, String kind) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException(kind + " name must not be blank");
        }
        if (handler == null) {
            throw new IllegalArgumentException(kind + " '" + name + "' handler must not be null");
        }
        String key = name.toLowerCase(Locale.ROOT);
        if (map.putIfAbsent(key, handler) != null) {
            throw new IllegalArgumentException("duplicate " + kind + " '" + name + "'");
        }
    }
}
