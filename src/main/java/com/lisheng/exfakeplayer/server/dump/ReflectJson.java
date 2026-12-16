package com.lisheng.exfakeplayer.server.dump;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 通用反射序列化器，用于 dump capability 实现和玩家运行时对象字段树。
 * 带有深度、节点数与循环引用保护，对已知的大型/服务端对象输出引用标记。
 */
public final class ReflectJson {

    private static final int MAX_NODES = 4000;
    private static final int MAX_FIELDS_PER_OBJECT = 96;

    private final IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
    private int nodes;

    public static JsonElement serialize(Object object, int maxDepth) {
        return new ReflectJson().doSerialize(object, maxDepth, 0);
    }

    private JsonElement doSerialize(Object object, int maxDepth, int depth) {
        if (object == null) {
            return JsonNull.INSTANCE;
        }
        if (++this.nodes > MAX_NODES) {
            return ref("node-limit", object);
        }
        if (depth > maxDepth) {
            return ref("depth-limit", object);
        }

        if (object instanceof Number number) {
            return new JsonPrimitive(number);
        }
        if (object instanceof Boolean bool) {
            return new JsonPrimitive(bool);
        }
        if (object instanceof Character character) {
            return new JsonPrimitive(character);
        }
        if (object instanceof String string) {
            return new JsonPrimitive(string);
        }
        if (object instanceof Enum<?> e) {
            return new JsonPrimitive(e.name());
        }
        if (object instanceof ResourceLocation location) {
            return new JsonPrimitive(location.toString());
        }
        if (object instanceof Component component) {
            return new JsonPrimitive(component.getString());
        }
        if (object instanceof Tag tag) {
            return NbtJson.toJson(tag);
        }
        if (object instanceof ItemStack stack) {
            JsonObject json = new JsonObject();
            json.addProperty("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            json.addProperty("count", stack.getCount());
            json.addProperty("damage", stack.getDamageValue());
            var customData = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
            if (customData != null) {
                json.add("nbt", NbtJson.toJson(customData.copyTag()));
            }
            return json;
        }
        if (object instanceof Entity entity) {
            JsonObject json = new JsonObject();
            json.addProperty("entity", entity.getType().toString());
            json.addProperty("uuid", entity.getStringUUID());
            json.addProperty("name", entity.getName().getString());
            return json;
        }
        if (object instanceof BlockPos || object instanceof Vec3 || object instanceof Direction
                || object instanceof ResourceKey<?>) {
            return new JsonPrimitive(object.toString());
        }
        if (shouldReference(object)) {
            return ref("large-object", object);
        }
        if (object instanceof Optional<?> optional) {
            return optional.map(value -> this.doSerialize(value, maxDepth, depth + 1)).orElse(JsonNull.INSTANCE);
        }
        if (this.seen.put(object, Boolean.TRUE) != null) {
            return ref("cycle", object);
        }

        if (object instanceof Collection<?> collection) {
            JsonArray array = new JsonArray();
            for (Object element : collection) {
                array.add(this.doSerialize(element, maxDepth, depth + 1));
            }
            return array;
        }
        if (object instanceof Map<?, ?> map) {
            JsonObject json = new JsonObject();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (json.has(key)) {
                    key = key + "#" + System.identityHashCode(entry.getKey());
                }
                json.add(key, this.doSerialize(entry.getValue(), maxDepth, depth + 1));
            }
            return json;
        }
        if (object.getClass().isArray()) {
            JsonArray array = new JsonArray();
            int length = Array.getLength(object);
            for (int i = 0; i < length; i++) {
                array.add(this.doSerialize(Array.get(object, i), maxDepth, depth + 1));
            }
            return array;
        }
        if (isRegistryObject(object)) {
            JsonObject json = new JsonObject();
            json.addProperty("type", object.getClass().getSimpleName());
            String id = registryId(object);
            if (id != null) {
                json.addProperty("id", id);
            }
            return json;
        }

        JsonObject json = new JsonObject();
        json.addProperty("_class", object.getClass().getName());
        int fields = 0;
        for (Class<?> clazz = object.getClass(); clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            List<Field> declared = new ArrayList<>();
            for (Field field : clazz.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                    continue;
                }
                declared.add(field);
            }
            for (Field field : declared) {
                if (fields++ >= MAX_FIELDS_PER_OBJECT) {
                    json.addProperty("_truncated", true);
                    return json;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(object);
                    json.add(field.getName(), this.doSerialize(value, maxDepth, depth + 1));
                } catch (Throwable t) {
                    json.addProperty(field.getName(), "<inaccessible: " + t.getClass().getSimpleName() + ">");
                }
            }
        }
        return json;
    }

    private static boolean shouldReference(Object object) {
        return object instanceof Level
                || object instanceof MinecraftServer
                || object instanceof Thread
                || object instanceof ClassLoader
                || object instanceof io.netty.channel.Channel;
    }

    private static boolean isRegistryObject(Object object) {
        return object instanceof net.minecraft.world.level.block.Block
                || object instanceof net.minecraft.world.level.block.state.BlockState
                || object instanceof net.minecraft.world.item.Item
                || object instanceof net.minecraft.world.entity.EntityType<?>
                || object instanceof net.minecraft.world.effect.MobEffect
                || object instanceof net.minecraft.world.entity.ai.attributes.Attribute;
    }

    private static String registryId(Object object) {
        try {
            if (object instanceof net.minecraft.world.level.block.state.BlockState state) {
                return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            }
            if (object instanceof net.minecraft.world.level.block.Block block) {
                return BuiltInRegistries.BLOCK.getKey(block).toString();
            }
            if (object instanceof net.minecraft.world.item.Item item) {
                return BuiltInRegistries.ITEM.getKey(item).toString();
            }
            if (object instanceof net.minecraft.world.entity.EntityType<?> type) {
                return BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
            }
            if (object instanceof net.minecraft.world.effect.MobEffect effect) {
                return BuiltInRegistries.MOB_EFFECT.getKey(effect).toString();
            }
            if (object instanceof net.minecraft.world.entity.ai.attributes.Attribute attribute) {
                return BuiltInRegistries.ATTRIBUTE.getKey(attribute).toString();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static JsonObject ref(String reason, Object object) {
        JsonObject json = new JsonObject();
        json.addProperty("_ref", reason);
        json.addProperty("_class", object.getClass().getName());
        json.addProperty("_identity", System.identityHashCode(object));
        return json;
    }
}
