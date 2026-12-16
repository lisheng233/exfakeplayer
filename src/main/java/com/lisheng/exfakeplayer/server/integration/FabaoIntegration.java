package com.lisheng.exfakeplayer.server.integration;

import com.lisheng.exfakeplayer.api.ActionResult;
import net.minecraft.server.level.ServerPlayer;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * fabaokuozhan（法宝）联调集成：通过反射调用其服务端公开 API（不编译依赖该模组）。
 * 由 {@link FabaoTestPlugin} 通过测试扩展 SPI 暴露给脚本/命令。
 */
public final class FabaoIntegration {

    private static final String[] MANAGER_CLASSES = {
            "com.lisheng.fabaokuozhan.treasure.BoundTreasureManager",
            "net.mcreator.fabaokuozhan.treasure.BoundTreasureManager"
    };
    private static final String[] BOUND_FIELDS =
            {"defId", "itemId", "stage", "growth", "affinity", "broken", "boundAt"};

    private FabaoIntegration() {
    }

    private static Class<?> managerClass() throws ClassNotFoundException {
        for (String name : MANAGER_CLASSES) {
            try {
                return Class.forName(name);
            } catch (ClassNotFoundException ignored) {
            }
        }
        throw new ClassNotFoundException(MANAGER_CLASSES[0]);
    }

    public static ActionResult bind(ServerPlayer player) {
        return invokeResult("bindWithBlood", player, "fabaobind");
    }

    public static ActionResult unbind(ServerPlayer player) {
        try {
            // 幂等：未绑定时直接视为成功（测试脚本可以无条件先解绑）
            Object data = managerClass()
                    .getMethod("get", ServerPlayer.class)
                    .invoke(null, player);
            if (data == null) {
                return ActionResult.success("no bound treasure");
            }
        } catch (ClassNotFoundException e) {
            return ActionResult.failed("fabaokuozhan mod not loaded");
        } catch (Throwable t) {
            return ActionResult.failed("fabaounbind error: " + t);
        }
        return invokeResult("unbind", player, "fabaounbind");
    }

    private static ActionResult invokeResult(String methodName, ServerPlayer player, String action) {
        try {
            Class<?> manager = managerClass();
            Method method = manager.getMethod(methodName, ServerPlayer.class);
            Object result = method.invoke(null, player);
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
    public static ActionResult status(ServerPlayer player) {
        try {
            Map<String, Object> map = readBoundFields(player);
            if (map.isEmpty()) {
                return ActionResult.success("no bound treasure");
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

    /**
     * 读取本命法宝数据字段（未绑定返回空 map）。
     */
    public static Map<String, Object> readBoundFields(ServerPlayer player) throws Throwable {
        Class<?> manager = managerClass();
        Object data = manager.getMethod("get", ServerPlayer.class).invoke(null, player);
        Map<String, Object> map = new LinkedHashMap<>();
        if (data == null) {
            return map;
        }
        for (String field : BOUND_FIELDS) {
            try {
                map.put(field, data.getClass().getField(field).get(data));
            } catch (Throwable ignored) {
            }
        }
        return map;
    }

    /**
     * capture 提供器：fabao:&lt;key&gt;。
     */
    public static String capture(ServerPlayer player, String key) throws Throwable {
        Map<String, Object> map = readBoundFields(player);
        return switch (key.toLowerCase(Locale.ROOT)) {
            case "bound" -> map.isEmpty() ? "0" : "1";
            case "defid" -> String.valueOf(map.getOrDefault("defId", ""));
            case "item", "itemid" -> String.valueOf(map.getOrDefault("itemId", ""));
            case "stage" -> String.valueOf(map.getOrDefault("stage", 0));
            case "growth" -> String.valueOf(map.getOrDefault("growth", 0));
            case "affinity" -> String.valueOf(map.getOrDefault("affinity", 0));
            case "broken" -> String.valueOf(map.getOrDefault("broken", 0));
            case "boundat" -> String.valueOf(map.getOrDefault("boundAt", ""));
            default -> throw new IllegalArgumentException("unknown fabao capture key: " + key
                    + " (use bound|defId|itemId|stage|growth|affinity|broken|boundAt)");
        };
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
