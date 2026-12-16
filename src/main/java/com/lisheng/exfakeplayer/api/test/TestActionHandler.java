package com.lisheng.exfakeplayer.api.test;

import com.lisheng.exfakeplayer.api.ActionResult;

import java.util.List;

/**
 * 自定义测试动作处理器（注册后可在脚本/命令中以 &lt;player&gt; &lt;name&gt; [args...] 调用）。
 */
@FunctionalInterface
public interface TestActionHandler {

    /**
     * @param context 调用上下文（假玩家、服务器、命令源）
     * @param args    动作参数（不含动作名）
     */
    ActionResult execute(TestContext context, List<String> args);
}
