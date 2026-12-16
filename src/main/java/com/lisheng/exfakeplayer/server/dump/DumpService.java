package com.lisheng.exfakeplayer.server.dump;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.lisheng.exfakeplayer.util.ExFileUtils;
import com.lisheng.exfakeplayer.util.TextUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.common.util.LazyOptional;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * dump 服务：玩家完整状态（NBT/属性/效果/背包/菜单/动作历史）、
 * 全部 Forge capability 实现、JVM 内存与运行时对象字段树。
 */
public final class DumpService {

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .serializeNulls()
            .create();

    private final FakePlayerController controller;

    public DumpService(FakePlayerController controller) {
        this.controller = controller;
    }

    public Path dumpsDirectory() {
        MinecraftServer server = this.controller.server();
        return Path.of(server.getServerDirectory().getAbsolutePath(), "exfakeplayer", "dumps");
    }

    public ActionResult dump(String kind) {
        ServerPlayer player = this.controller.player();
        String normalized = kind == null ? "full" : kind.toLowerCase();
        JsonObject root = new JsonObject();
        root.addProperty("dumpedAt", System.currentTimeMillis());
        root.addProperty("serverTick", this.controller.server().getTickCount());
        root.addProperty("kind", normalized);
        root.add("identity", this.identity(player));

        CompoundTag nbt = new CompoundTag();
        player.saveWithoutId(nbt);

        JsonObject sections = new JsonObject();
        switch (normalized) {
            case "nbt":
                sections.add("nbt", NbtJson.toJson(nbt));
                break;
            case "cap", "capability", "capabilities":
                sections.add("capabilities", this.dumpCapabilities(player));
                break;
            case "mem", "memory":
                sections.add("memory", this.dumpMemory(player));
                break;
            case "state":
                sections.add("state", GSON.toJsonTree(this.controller.actions().snapshot()));
                sections.add("menu", GSON.toJsonTree(this.controller.actions().gui().menuSnapshot()));
                break;
            case "history":
                sections.add("history", this.historyJson());
                break;
            case "full":
            default:
                sections.add("nbt", NbtJson.toJson(nbt));
                sections.add("state", GSON.toJsonTree(this.controller.actions().snapshot()));
                sections.add("menu", GSON.toJsonTree(this.controller.actions().gui().menuSnapshot()));
                sections.add("capabilities", this.dumpCapabilities(player));
                sections.add("memory", this.dumpMemory(player));
                sections.add("history", this.historyJson());
                sections.add("client", this.clientJson());
                break;
        }
        root.add("data", sections);

        String baseName = TextUtil.safeFileName(player.getGameProfile().getName()) + "_"
                + TextUtil.timestamp() + "_" + normalized;
        Path dir = ExFileUtils.ensureDir(this.dumpsDirectory());
        Path jsonFile = ExFileUtils.writeString(dir.resolve(baseName + ".json"), GSON.toJson(root));
        Path snbtFile = null;
        if ("full".equals(normalized) || "nbt".equals(normalized)) {
            snbtFile = ExFileUtils.writeString(dir.resolve(baseName + ".snbt"), nbt.toString());
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("json", jsonFile.toString());
        if (snbtFile != null) {
            data.put("snbt", snbtFile.toString());
        }
        return ActionResult.success("dumped " + normalized + " -> " + jsonFile, data);
    }

    public JsonObject identity(ServerPlayer player) {
        JsonObject json = new JsonObject();
        json.addProperty("name", player.getGameProfile().getName());
        json.addProperty("uuid", player.getStringUUID());
        json.addProperty("entityId", player.getId());
        json.addProperty("dimension", player.level().dimension().location().toString());
        json.addProperty("x", player.getX());
        json.addProperty("y", player.getY());
        json.addProperty("z", player.getZ());
        json.addProperty("yaw", player.getYRot());
        json.addProperty("pitch", player.getXRot());
        json.addProperty("alive", player.isAlive());
        json.addProperty("health", player.getHealth());
        json.addProperty("maxHealth", player.getMaxHealth());
        json.addProperty("absorption", player.getAbsorptionAmount());
        json.addProperty("food", player.getFoodData().getFoodLevel());
        json.addProperty("saturation", player.getFoodData().getSaturationLevel());
        json.addProperty("xpLevel", player.experienceLevel);
        json.addProperty("xpProgress", player.experienceProgress);
        json.addProperty("gameMode", player.gameMode.getGameModeForPlayer().getName());
        json.addProperty("selectedSlot", player.getInventory().selected);
        json.addProperty("onGround", player.onGround());
        json.addProperty("sneaking", player.isShiftKeyDown());
        json.addProperty("sprinting", player.isSprinting());
        json.addProperty("swimming", player.isSwimming());
        json.addProperty("fallFlying", player.isFallFlying());
        json.addProperty("deathTime", player.deathTime);
        JsonObject pos = new JsonObject();
        pos.addProperty("x", player.blockPosition().getX());
        pos.addProperty("y", player.blockPosition().getY());
        pos.addProperty("z", player.blockPosition().getZ());
        json.add("blockPos", pos);
        JsonObject attributes = new JsonObject();
        for (var attributeInstance : player.getAttributes().getSyncableAttributes()) {
            attributes.addProperty(attributeInstance.getAttribute().getDescriptionId(), attributeInstance.getValue());
        }
        json.add("attributes", attributes);
        JsonArray effects = new JsonArray();
        for (MobEffectInstance effect : player.getActiveEffects()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("effect", BuiltInRegistries.MOB_EFFECT.getKey(effect.getEffect()).toString());
            entry.addProperty("amplifier", effect.getAmplifier());
            entry.addProperty("duration", effect.getDuration());
            effects.add(entry);
        }
        json.add("effects", effects);
        JsonArray tags = new JsonArray();
        player.getTags().forEach(tags::add);
        json.add("tags", tags);
        JsonObject inventory = new JsonObject();
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var stack = inv.getItem(i);
            if (!stack.isEmpty()) {
                JsonObject entry = new JsonObject();
                entry.addProperty("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
                entry.addProperty("count", stack.getCount());
                if (stack.hasTag()) {
                    entry.add("nbt", NbtJson.toJson(stack.getTag()));
                }
                inventory.add(Integer.toString(i), entry);
            }
        }
        json.add("inventory", inventory);
        return json;
    }

    /**
     * 反射枚举 Forge CapabilityManager 中注册的所有 capability，
     * 逐一查询玩家身上是否存在实现并序列化其字段。
     */
    public JsonObject dumpCapabilities(ServerPlayer player) {
        JsonObject result = new JsonObject();
        IdentityHashMap<String, Capability<?>> providers;
        try {
            Field field = CapabilityManager.class.getDeclaredField("providers");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            IdentityHashMap<String, Capability<?>> map =
                    (IdentityHashMap<String, Capability<?>>) field.get(CapabilityManager.INSTANCE);
            providers = map;
        } catch (Throwable t) {
            result.addProperty("error", "cannot access CapabilityManager.providers: " + t);
            return result;
        }
        result.addProperty("registeredCapabilities", providers.size());
        JsonObject present = new JsonObject();
        JsonArray missing = new JsonArray();
        for (Map.Entry<String, Capability<?>> entry : providers.entrySet()) {
            String capabilityName = entry.getKey();
            try {
                //noinspection unchecked,rawtypes
                LazyOptional<Object> optional = (LazyOptional<Object>) player.getCapability((Capability) entry.getValue(), null);
                if (optional.isPresent()) {
                    Object instance = optional.orElse(null);
                    JsonElement serialized;
                    try {
                        serialized = ReflectJson.serialize(instance, 6);
                    } catch (Throwable t) {
                        serialized = new com.google.gson.JsonPrimitive("<serialize error: " + t + ">");
                    }
                    JsonObject holder = new JsonObject();
                    holder.addProperty("class", instance == null ? "null" : instance.getClass().getName());
                    holder.add("data", serialized);
                    present.add(capabilityName, holder);
                } else {
                    missing.add(capabilityName);
                }
            } catch (Throwable t) {
                JsonObject holder = new JsonObject();
                holder.addProperty("error", String.valueOf(t));
                present.add(capabilityName, holder);
            }
        }
        result.add("present", present);
        result.add("missing", missing);
        return result;
    }

    /**
     * JVM 内存统计 + 玩家对象字段树（浅层）。
     */
    public JsonObject dumpMemory(ServerPlayer player) {
        JsonObject json = new JsonObject();
        Runtime runtime = Runtime.getRuntime();
        JsonObject runtimeJson = new JsonObject();
        runtimeJson.addProperty("usedBytes", runtime.totalMemory() - runtime.freeMemory());
        runtimeJson.addProperty("totalBytes", runtime.totalMemory());
        runtimeJson.addProperty("freeBytes", runtime.freeMemory());
        runtimeJson.addProperty("maxBytes", runtime.maxMemory());
        runtimeJson.addProperty("availableProcessors", runtime.availableProcessors());
        json.add("runtime", runtimeJson);

        try {
            MemoryMXBean memoryMXBean = ManagementFactory.getMemoryMXBean();
            json.add("heap", usageJson(memoryMXBean.getHeapMemoryUsage()));
            json.add("nonHeap", usageJson(memoryMXBean.getNonHeapMemoryUsage()));
            JsonArray pools = new JsonArray();
            for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
                JsonObject poolJson = new JsonObject();
                poolJson.addProperty("name", pool.getName());
                poolJson.addProperty("type", pool.getType().name());
                poolJson.add("usage", usageJson(pool.getUsage()));
                pools.add(poolJson);
            }
            json.add("pools", pools);
            JsonArray gcs = new JsonArray();
            for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
                JsonObject gcJson = new JsonObject();
                gcJson.addProperty("name", gc.getName());
                gcJson.addProperty("collectionCount", gc.getCollectionCount());
                gcJson.addProperty("collectionTimeMs", gc.getCollectionTime());
                gcs.add(gcJson);
            }
            json.add("gc", gcs);
            JsonObject threads = new JsonObject();
            threads.addProperty("threadCount", ManagementFactory.getThreadMXBean().getThreadCount());
            threads.addProperty("peakThreadCount", ManagementFactory.getThreadMXBean().getPeakThreadCount());
            json.add("threads", threads);
            JsonObject classLoading = new JsonObject();
            classLoading.addProperty("loadedClassCount", ManagementFactory.getClassLoadingMXBean().getLoadedClassCount());
            classLoading.addProperty("totalLoadedClassCount", ManagementFactory.getClassLoadingMXBean().getTotalLoadedClassCount());
            json.add("classLoading", classLoading);
            json.addProperty("uptimeMs", ManagementFactory.getRuntimeMXBean().getUptime());
        } catch (Throwable t) {
            json.addProperty("mxBeanError", String.valueOf(t));
        }

        JsonObject playerObject = new JsonObject();
        playerObject.addProperty("class", player.getClass().getName());
        playerObject.addProperty("identityHash", System.identityHashCode(player));
        playerObject.add("fields", ReflectJson.serialize(player, 2));
        json.add("playerObject", playerObject);
        return json;
    }

    private JsonObject clientJson() {
        JsonObject json = new JsonObject();
        var client = this.controller.client();
        json.addProperty("receivedPackets", client.receivedPackets());
        json.add("packetTypes", GSON.toJsonTree(client.packetTypeCounts()));
        json.addProperty("ackedTeleports", client.ackedTeleports());
        json.addProperty("selectedSlot", client.selectedSlot());
        json.addProperty("disconnected", client.isDisconnected());
        json.addProperty("currentScreen", String.valueOf(client.currentScreen()));
        json.add("recentScreens", GSON.toJsonTree(client.recentScreens()));
        json.addProperty("chatTail", client.chatTail(30));
        return json;
    }

    private JsonArray historyJson() {
        JsonArray array = new JsonArray();
        var it = this.controller.history().iterator();
        int skip = Math.max(0, this.controller.history().size() - 50);
        int index = 0;
        while (it.hasNext()) {
            var entry = it.next();
            if (index++ < skip) {
                continue;
            }
            JsonObject json = new JsonObject();
            json.addProperty("tick", entry.tick());
            json.addProperty("action", entry.action());
            json.addProperty("status", entry.result().status().name());
            json.addProperty("message", entry.result().message());
            array.add(json);
        }
        return array;
    }

    private static JsonObject usageJson(MemoryUsage usage) {
        JsonObject json = new JsonObject();
        json.addProperty("init", usage.getInit());
        json.addProperty("used", usage.getUsed());
        json.addProperty("committed", usage.getCommitted());
        json.addProperty("max", usage.getMax());
        return json;
    }
}
