package com.lisheng.exfakeplayer.api.test;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 插件注册的扩展点集合（action / assertion / capture 前缀 / fixture）。
 */
public final class TestExtensions {

    private final Map<String, TestActionHandler> actions = new LinkedHashMap<String, TestActionHandler>();
    private final Map<String, TestAssertHandler> assertions = new LinkedHashMap<String, TestAssertHandler>();
    private final Map<String, TestCaptureHandler> captures = new LinkedHashMap<String, TestCaptureHandler>();
    private final Map<String, TestFixtureHandler> fixtures = new LinkedHashMap<String, TestFixtureHandler>();

    public TestExtensions action(String name, TestActionHandler handler) {
        this.actions.put(name.toLowerCase(), handler);
        return this;
    }

    public TestExtensions assertion(String name, TestAssertHandler handler) {
        this.assertions.put(name.toLowerCase(), handler);
        return this;
    }

    public TestExtensions capture(String prefix, TestCaptureHandler handler) {
        this.captures.put(prefix.toLowerCase(), handler);
        return this;
    }

    public TestExtensions fixture(String name, TestFixtureHandler handler) {
        this.fixtures.put(name.toLowerCase(), handler);
        return this;
    }

    public Map<String, TestActionHandler> actions() {
        return actions;
    }

    public Map<String, TestAssertHandler> assertions() {
        return assertions;
    }

    public Map<String, TestCaptureHandler> captures() {
        return captures;
    }

    public Map<String, TestFixtureHandler> fixtures() {
        return fixtures;
    }
}
