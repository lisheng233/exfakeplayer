package com.lisheng.exfakeplayer.api.test;

/**
 * 自定义 capture 提供器（脚本：capture &lt;var&gt; &lt;player&gt; &lt;prefix&gt;&lt;key&gt;）。
 * 例如注册前缀 "demo:" 后，capture hp bot demo:health 会调用 key="health"。
 */
@FunctionalInterface
public interface TestCaptureHandler {

    /**
     * @param context 读取上下文（player 必定存在）
     * @param key     前缀之后的键（原样保留，含大小写以外的内容）
     * @return 变量值的字符串形式（不能为 null；抛异常会被记录为脚本失败）
     */
    String capture(TestContext context, String key);
}
