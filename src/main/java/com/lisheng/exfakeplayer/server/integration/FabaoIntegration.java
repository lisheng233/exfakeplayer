package com.lisheng.exfakeplayer.server.integration;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.server.FakePlayerController;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * fabaokuozhan（法宝）联调集成：通过反射调用其服务端公开 API（不编译依赖该模组）。
 * 对应客户端 TreasureActionPacket 的 bind/unbind 动作的服务端业务方法。
 */
public final class FabaoIntegration {

    private static final String MANAGER_CLASS = "net.mcreator.fabaokuozhan.treasure.BoundTreasureManager";

    private FabaoIntegration() {
    }

    public static ActionResult bind(FakePlayerController controller) {
        return invokeResult("bindWithBlood", controller, "fabaobind");
    }

    public static ActionResult unbind(FakePlayerController controller) {
        return invokeResult("unbind", controller, "fabaounbind");
    }

    private static ActionResult invokeResult(String methodName, FakePlayerController controller, String action) {
        try {
            Class<?> manager = Class.forName(MANAGER_CLASS);
            Method method = manager.getMethod(methodName, net.minecraft.server.level.ServerPlayer.class);
            Object result = method.invoke(null, controller.player());
            return toAction(result);
        } catch (ClassNotFoundException e) {
            return ActionResult.failed("fabaokuozhan mod not loaded");
        } catch (InvocationTargetException e) {
            return ActionResult.failed(action + " error: " + e.getCause());
        } catch (Throwable t) {
            return ActionResult.failed(action + " error: " + t);
        }
    }

    /**
     * 读取本命法宝状态（BoundTreasureManager.get -> BoundTreasureData public 字段）。
     */
    public static ActionResult status(FakePlayerController controller) {
        try {
            Class<?> manager = Class.forName(MANAGER_CLASS);
            Object data = manager.getMethod("get", net.minecraft.server.level.ServerPlayer.class)
                    .invoke(null, controller.player());
            if (data == null) {
                return ActionResult.success("no bound treasure");
            }
            Map<String, Object> map = new LinkedHashMap<>();
            for (String field : new String[]{"defId", "itemId", "stage", "growth", "affinity", "broken", "boundAt"}) {
                try {
                    map.put(field, data.getClass().getField(field).get(data));
                } catch (Throwable ignored) {
                }
            }
            String summary = "bound treasure: " + map.get("defId") + " item=" + map.get("itemId")
                    + " stage=" + map.get("stage") + " growth=" + map.get("growth")
                    + " affinity=" + map.get("affinity") + " broken=" + map.get("broken");
            return ActionResult.success(summary, map);
        } catch (ClassNotFoundException e) {
            return ActionResult.failed("fabaokuozhan mod not loaded");
        } catch (Throwable t) {
            return ActionResult.failed("fabaostatus error: " + t);
        }
    }

    private static ActionResult toAction(Object result) {
        try {
            Method ok = result.getClass().getMethod("ok");
            Method message = result.getClass().getMethod("message");
            boolean success = (Boolean) ok.invoke(result);
            String msg = String.valueOf(message.invoke(result));
            return success ? ActionResult.success(msg) : ActionResult.failed(msg);
        } catch (Throwable t) {
            return ActionResult.failed("unexpected bind result: " + result);
        }
    }
}
