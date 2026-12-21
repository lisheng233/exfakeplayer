package com.lisheng.exfakeplayer.api.test;

import com.lisheng.exfakeplayer.api.ActionResult;

import java.util.List;

public interface TestAssertHandler {
    ActionResult assertValue(TestContext context, List<String> args);
}
