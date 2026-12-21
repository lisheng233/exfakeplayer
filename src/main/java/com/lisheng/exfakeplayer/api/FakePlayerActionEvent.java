package com.lisheng.exfakeplayer.api;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 每次假玩家动作执行后触发（Fabric 版：自行分发，不依赖事件总线）。
 * 可用于外部监听/日志/断言。
 *
 * <p>其它模组在 mod 初始化阶段调用 {@link #registerListener(Listener)} 订阅。</p>
 */
public class FakePlayerActionEvent {

    /** 监听器接口。 */
    @FunctionalInterface
    public interface Listener {
        void onAction(FakePlayerActionEvent event);
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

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

    /** 订阅动作事件（任意时刻可调用，线程安全）。 */
    public static void registerListener(Listener listener) {
        if (listener != null) {
            LISTENERS.add(listener);
        }
    }

    /** 发布事件（由框架在动作执行后调用）。 */
    public static void post(FakePlayerActionEvent event) {
        for (Listener listener : LISTENERS) {
            listener.onAction(event);
        }
    }
}
