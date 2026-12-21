package com.lisheng.exfakeplayer.api;

import net.minecraftforge.fml.common.eventhandler.Event;

/**
 * 每次假玩家动作执行后触发（Forge 主事件总线）。
 */
public class FakePlayerActionEvent extends Event {

    private final String playerName;
    private final String action;
    private final ActionResult result;

    public FakePlayerActionEvent(String playerName, String action, ActionResult result) {
        this.playerName = playerName;
        this.action = action;
        this.result = result;
    }

    public String getPlayerName() {
        return playerName;
    }

    public String getAction() {
        return action;
    }

    public ActionResult getActionResult() {
        return result;
    }
}
