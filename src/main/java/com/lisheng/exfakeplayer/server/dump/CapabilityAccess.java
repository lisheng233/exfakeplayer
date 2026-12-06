package com.lisheng.exfakeplayer.server.dump;

import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.common.util.LazyOptional;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 反射访问 Forge capability：按名称查找玩家身上的 capability 实现并读取字段/Getter。
 * 用于脚本 capture cap:&lt;nameContains&gt;.&lt;field&gt; 与 dump。
 */
public final class CapabilityAccess {

    private CapabilityAccess() {
    }

    @SuppressWarnings("unchecked")
    public static IdentityHashMap<String, Capability<?>> providers() {
        try {
            Field field = CapabilityManager.class.getDeclaredField("providers");
            field.setAccessible(true);
            return (IdentityHashMap<String, Capability<?>>) field.get(CapabilityManager.INSTANCE);
        } catch (Throwable t) {
            return new IdentityHashMap<>();
        }
    }

    public static List<String> names() {
        return new ArrayList<>(providers().keySet());
    }

    /**
     * 按名称包含关系查找玩家身上已挂载的 capability 实现。
     */
    @Nullable
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object findImplementation(ServerPlayer player, String nameContains) {
        String needle = nameContains.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, Capability<?>> entry : providers().entrySet()) {
            if (!entry.getKey().toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            try {
                LazyOptional<Object> optional = (LazyOptional<Object>) player.getCapability((Capability) entry.getValue(), null);
                if (optional.isPresent()) {
                    Object impl = optional.orElse(null);
                    if (impl != null) {
                        return impl;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /**
     * 读取实现对象的字段：优先 getXxx()/isXxx() Getter，然后按字段名（含父类）反射。
     */
    public static String readValue(Object impl, String fieldName) {
        String capitalized = Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
        for (String methodName : new String[]{"get" + capitalized, "is" + capitalized, fieldName}) {
            try {
                Method method = impl.getClass().getMethod(methodName);
                method.setAccessible(true);
                return format(method.invoke(impl));
            } catch (NoSuchMethodException ignored) {
            } catch (Throwable t) {
                throw new IllegalArgumentException("error calling " + methodName + "(): " + t);
            }
        }
        for (Class<?> clazz = impl.getClass(); clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            try {
                Field field = clazz.getDeclaredField(fieldName);
                field.setAccessible(true);
                return format(field.get(impl));
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable t) {
                throw new IllegalArgumentException("error reading field " + fieldName + ": " + t);
            }
        }
        throw new IllegalArgumentException("no getter or field '" + fieldName + "' on " + impl.getClass().getName());
    }

    private static String format(@Nullable Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Number number) {
            double d = number.doubleValue();
            if (Math.abs(d - Math.rint(d)) < 1e-9D && Math.abs(d) < 9.0E15D) {
                return Long.toString((long) Math.rint(d));
            }
            return String.format(Locale.ROOT, "%.4f", d);
        }
        if (value instanceof Enum<?> e) {
            return e.name();
        }
        return String.valueOf(value);
    }
}
