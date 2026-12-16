package com.lisheng.exfakeplayer.server.dump;

import net.minecraft.core.Registry;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 反射访问 NeoForge 1.21 的 Data Attachment：
 * 按名称查找玩家身上的 attachment 实现并读取字段/Getter。
 * 用于脚本 capture cap:&lt;nameContains&gt;.&lt;field&gt; 与 dump。
 */
public final class CapabilityAccess {

    private CapabilityAccess() {
    }

    private static Registry<AttachmentType<?>> registry(ServerPlayer player) {
        return NeoForgeRegistries.ATTACHMENT_TYPES;
    }

    /**
     * 列出所有已注册的 attachment 类型（registry key -> 数据类）。
     */
    public static List<String> names(ServerPlayer player) {
        List<String> names = new ArrayList<>();
        try {
            for (Map.Entry<net.minecraft.resources.ResourceKey<AttachmentType<?>>, AttachmentType<?>> entry
                    : registry(player).entrySet()) {
                AttachmentType<?> type = entry.getValue();
                Object value = player.getExistingDataOrNull(type);
                names.add(entry.getKey().location() + (value == null ? "" : " -> " + value.getClass().getName()));
            }
        } catch (Throwable ignored) {
        }
        return names;
    }

    /**
     * 按名称包含关系查找玩家身上已附加的 attachment 实现。
     * 匹配规则：registry key、数据类型类名、其实现接口名任一包含 needle。
     */
    @Nullable
    public static Object findImplementation(ServerPlayer player, String nameContains) {
        String needle = nameContains.toLowerCase(Locale.ROOT);
        try {
            for (Map.Entry<net.minecraft.resources.ResourceKey<AttachmentType<?>>, AttachmentType<?>> entry
                    : registry(player).entrySet()) {
                AttachmentType<?> type = entry.getValue();
                Object value = player.getExistingDataOrNull(type);
                if (value == null) {
                    continue;
                }
                if (entry.getKey().location().toString().toLowerCase(Locale.ROOT).contains(needle)
                        || value.getClass().getName().toLowerCase(Locale.ROOT).contains(needle)
                        || implementsNamed(value.getClass(), needle)) {
                    return value;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean implementsNamed(Class<?> clazz, String needleLower) {
        for (Class<?> type = clazz; type != null && type != Object.class; type = type.getSuperclass()) {
            for (Class<?> iface : type.getInterfaces()) {
                if (iface.getName().toLowerCase(Locale.ROOT).contains(needleLower)) {
                    return true;
                }
            }
        }
        return false;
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
