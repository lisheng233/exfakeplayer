package com.lisheng.exfakeplayer.server.action;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import org.jspecify.annotations.Nullable;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 场景模板（{@code fixture save} / {@code fixture paste}）：把长方体区域的方块状态与方块实体 NBT
 * 保存到内存，之后可粘贴到任意位置（默认原位置），用于“搭一次场景、多次还原”。
 */
public final class RegionTemplates {

    public static final int MAX_VOLUME = 262144; // 64 x 64 x 64

    public record PasteResult(BlockPos origin, int volume) {
    }

    private record Template(BlockPos origin, int sizeX, int sizeY, int sizeZ,
                            BlockState[] states, @Nullable CompoundTag[] blockEntities) {
    }

    private static final Map<MinecraftServer, Map<String, Template>> STORES = new IdentityHashMap<>();

    private RegionTemplates() {
    }

    private static Map<String, Template> store(MinecraftServer server) {
        return STORES.computeIfAbsent(server, s -> new LinkedHashMap<>());
    }

    public static synchronized void onServerStopped(MinecraftServer server) {
        STORES.remove(server);
    }

    /** 保存区域模板，返回方块数量。 */
    public static synchronized int save(MinecraftServer server, ServerLevel level, String name, BlockPos a, BlockPos b) {
        int minX = Math.min(a.getX(), b.getX());
        int minY = Math.min(a.getY(), b.getY());
        int minZ = Math.min(a.getZ(), b.getZ());
        int maxX = Math.max(a.getX(), b.getX());
        int maxY = Math.max(a.getY(), b.getY());
        int maxZ = Math.max(a.getZ(), b.getZ());
        int sx = maxX - minX + 1;
        int sy = maxY - minY + 1;
        int sz = maxZ - minZ + 1;
        long volume = (long) sx * sy * sz;
        if (volume > MAX_VOLUME) {
            throw new IllegalArgumentException("template region too large (" + volume + " blocks, max " + MAX_VOLUME + ")");
        }
        BlockState[] states = new BlockState[(int) volume];
        CompoundTag[] blockEntities = new CompoundTag[(int) volume];
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int idx = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    cursor.set(x, y, z);
                    states[idx] = level.getBlockState(cursor);
                    BlockEntity be = level.getBlockEntity(cursor);
                    blockEntities[idx] = be == null ? null : be.saveWithFullMetadata(level.registryAccess());
                    idx++;
                }
            }
        }
        store(server).put(name, new Template(new BlockPos(minX, minY, minZ), sx, sy, sz, states, blockEntities));
        return (int) volume;
    }

    /** 粘贴模板（min 角落对齐到 {@code at}，为空则回到保存时的原位置）。 */
    public static synchronized PasteResult paste(MinecraftServer server, ServerLevel level, String name, @Nullable BlockPos at) {
        Template template = store(server).get(name);
        if (template == null) {
            throw new IllegalArgumentException("template not found: " + name + " (saved: " + store(server).keySet() + ")");
        }
        BlockPos origin = at != null ? at : template.origin();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int idx = 0;
        int placed = 0;
        for (int dx = 0; dx < template.sizeX(); dx++) {
            for (int dy = 0; dy < template.sizeY(); dy++) {
                for (int dz = 0; dz < template.sizeZ(); dz++) {
                    cursor.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    BlockState state = template.states()[idx];
                    if (level.getBlockState(cursor) != state) {
                        level.setBlock(cursor, state, Block.UPDATE_CLIENTS);
                    }
                    CompoundTag savedTag = template.blockEntities()[idx];
                    if (savedTag != null) {
                        BlockEntity be = level.getBlockEntity(cursor);
                        if (be != null) {
                            CompoundTag copy = savedTag.copy();
                            copy.putInt("x", cursor.getX());
                            copy.putInt("y", cursor.getY());
                            copy.putInt("z", cursor.getZ());
                            be.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
                                    net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), copy));
                            be.setChanged();
                        }
                    }
                    placed++;
                    idx++;
                }
            }
        }
        return new PasteResult(origin.immutable(), placed);
    }

    public static synchronized boolean clear(MinecraftServer server, String name) {
        return store(server).remove(name) != null;
    }

    public static synchronized Set<String> names(MinecraftServer server) {
        return Set.copyOf(store(server).keySet());
    }
}
