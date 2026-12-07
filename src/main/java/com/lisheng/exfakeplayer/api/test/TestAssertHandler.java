package com.lisheng.exfakeplayer.api.test;

import com.lisheng.exfakeplayer.api.ActionResult;

import java.util.List;

/**
 * 自定义断言处理器（脚本：assert &lt;name&gt; [args...]）。
 */
@FunctionalInterface
public interface TestAssertHandler {

    /**
     * @param context 断言上下文（player 通常为 null，可用 server/level/source）
     * @param args    断言参数（不含断言名）
     */
    ActionResult evaluate(TestContext context, List<String> args);
}
