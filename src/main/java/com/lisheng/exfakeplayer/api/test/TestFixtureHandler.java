package com.lisheng.exfakeplayer.api.test;

import com.lisheng.exfakeplayer.api.ActionResult;

import java.util.List;

public interface TestFixtureHandler {
    ActionResult apply(TestContext context, List<String> args);
}
