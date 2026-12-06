package com.lisheng.exfakeplayer.server.dump;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.ShortTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

public final class NbtJson {
    private NbtJson() {
    }

    public static JsonElement toJson(Tag tag) {
        if (tag == null) {
            return JsonNull.INSTANCE;
        }
        switch (tag.getId()) {
            case Tag.TAG_BYTE:
                return new JsonPrimitive(((ByteTag) tag).getAsByte());
            case Tag.TAG_SHORT:
                return new JsonPrimitive(((ShortTag) tag).getAsShort());
            case Tag.TAG_INT:
                return new JsonPrimitive(((IntTag) tag).getAsInt());
            case Tag.TAG_LONG:
                return new JsonPrimitive(((LongTag) tag).getAsLong());
            case Tag.TAG_FLOAT:
                return new JsonPrimitive(((FloatTag) tag).getAsFloat());
            case Tag.TAG_DOUBLE:
                return new JsonPrimitive(((DoubleTag) tag).getAsDouble());
            case Tag.TAG_BYTE_ARRAY: {
                JsonArray array = new JsonArray();
                for (byte b : ((ByteArrayTag) tag).getAsByteArray()) {
                    array.add(b);
                }
                return array;
            }
            case Tag.TAG_STRING:
                return new JsonPrimitive(((StringTag) tag).getAsString());
            case Tag.TAG_LIST: {
                JsonArray array = new JsonArray();
                ListTag list = (ListTag) tag;
                for (int i = 0; i < list.size(); i++) {
                    array.add(toJson(list.get(i)));
                }
                return array;
            }
            case Tag.TAG_COMPOUND: {
                JsonObject object = new JsonObject();
                CompoundTag compound = (CompoundTag) tag;
                for (String key : compound.getAllKeys()) {
                    object.add(key, toJson(compound.get(key)));
                }
                return object;
            }
            case Tag.TAG_INT_ARRAY: {
                JsonArray array = new JsonArray();
                for (int v : ((IntArrayTag) tag).getAsIntArray()) {
                    array.add(v);
                }
                return array;
            }
            case Tag.TAG_LONG_ARRAY: {
                JsonArray array = new JsonArray();
                for (long v : ((LongArrayTag) tag).getAsLongArray()) {
                    array.add(v);
                }
                return array;
            }
            default:
                return JsonNull.INSTANCE;
        }
    }
}
