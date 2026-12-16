package com.lisheng.exfakeplayer.api.test;

import com.lisheng.exfakeplayer.api.ActionResult;

import java.util.List;

/**
 * 自定义测试夹具处理器（脚本：&lt;player&gt; fixture &lt;name&gt; [args...]）。
 */
@FunctionalInterface
public interface TestFixtureHandler {

    ActionResult apply(TestContext context, List<String> args);
}
