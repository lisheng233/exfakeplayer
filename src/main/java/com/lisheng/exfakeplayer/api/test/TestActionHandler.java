package com.lisheng.exfakeplayer.api.test;

import com.lisheng.exfakeplayer.api.ActionResult;

import java.util.List;

public interface TestActionHandler {
    ActionResult execute(TestContext context, List<String> args);
}
