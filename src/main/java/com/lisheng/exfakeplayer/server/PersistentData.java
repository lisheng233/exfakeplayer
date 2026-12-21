package com.lisheng.exfakeplayer.server;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;

/**
 * 玩家/实体级的持久化 NBT（等价于 Forge/NeoForge 的 {@code getPersistentData()}）：
 * 以 Fabric Data Attachment 的形式挂在实体上，随存档持久化并在死亡后保留。
 */
public final class PersistentData {

    public static final AttachmentType<CompoundTag> TYPE = AttachmentRegistry.<CompoundTag>builder()
            .initializer(CompoundTag::new)
            .persistent(CompoundTag.CODEC)
            .copyOnDeath()
            .buildAndRegister(Identifier.fromNamespaceAndPath(ExFakePlayerMod.MOD_ID, "persistent_data"));

    private PersistentData() {
    }

    /** 取得实体上的持久化 NBT 容器（按需创建）。 */
    public static CompoundTag of(Entity entity) {
        return entity.getAttachedOrCreate(TYPE);
    }

    /** 实体是否挂有持久化 NBT。 */
    public static boolean has(Entity entity) {
        return entity.hasAttached(TYPE);
    }
}
