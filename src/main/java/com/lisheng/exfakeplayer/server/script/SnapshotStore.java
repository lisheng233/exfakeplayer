package com.lisheng.exfakeplayer.server.script;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import org.jspecify.annotations.Nullable;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 区域方块快照（{@code snapshot save} / {@code assert snapshot}）：
 * 记录指定长方体区域内每个位置的方块状态与方块实体 NBT（{@code saveWithFullMetadata}），
 * 之后逐位置比较并统计差异（支持 {@code same} 与 {@code diff <n>}）。
 */
public final class SnapshotStore {

    public static final int MAX_VOLUME = 262144; // 64 x 64 x 64

    public record CompareResult(int volume, int diffs, List<String> samples) {
        public boolean same() {
            return diffs == 0;
        }
    }

    private record Snapshot(BlockPos origin, int sizeX, int sizeY, int sizeZ,
                            BlockState[] states, @Nullable CompoundTag[] blockEntities) {
    }

    private static final Map<MinecraftServer, Map<String, Snapshot>> STORES = new IdentityHashMap<>();

    private SnapshotStore() {
    }

    private static Map<String, Snapshot> store(MinecraftServer server) {
        return STORES.computeIfAbsent(server, s -> new LinkedHashMap<>());
    }

    public static synchronized void onServerStopped(MinecraftServer server) {
        STORES.remove(server);
    }

    /** 保存区域快照，返回方块数量。 */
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
            throw new IllegalArgumentException("snapshot region too large (" + volume + " blocks, max " + MAX_VOLUME + ")");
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
        store(server).put(name, new Snapshot(new BlockPos(minX, minY, minZ), sx, sy, sz, states, blockEntities));
        return (int) volume;
    }

    @Nullable
    public static synchronized CompareResult compare(MinecraftServer server, ServerLevel level, String name) {
        Snapshot snapshot = store(server).get(name);
        if (snapshot == null) {
            return null;
        }
        int diffs = 0;
        List<String> samples = new ArrayList<>();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int idx = 0;
        for (int x = 0; x < snapshot.sizeX(); x++) {
            for (int y = 0; y < snapshot.sizeY(); y++) {
                for (int z = 0; z < snapshot.sizeZ(); z++) {
                    cursor.set(snapshot.origin().getX() + x, snapshot.origin().getY() + y, snapshot.origin().getZ() + z);
                    BlockState savedState = snapshot.states()[idx];
                    BlockState currentState = level.getBlockState(cursor);
                    if (currentState != savedState) {
                        diffs++;
                        if (samples.size() < 8) {
                            samples.add(cursor.toShortString() + ": " + describe(savedState) + " -> " + describe(currentState));
                        }
                    } else {
                        CompoundTag savedTag = snapshot.blockEntities()[idx];
                        BlockEntity be = level.getBlockEntity(cursor);
                        CompoundTag currentTag = be == null ? null : be.saveWithFullMetadata(level.registryAccess());
                        if (!Objects.equals(savedTag, currentTag)) {
                            diffs++;
                            if (samples.size() < 8) {
                                samples.add(cursor.toShortString() + ": block entity NBT changed ("
                                        + describe(currentState) + ")");
                            }
                        }
                    }
                    idx++;
                }
            }
        }
        return new CompareResult(idx, diffs, samples);
    }

    public static synchronized boolean clear(MinecraftServer server, String name) {
        return store(server).remove(name) != null;
    }

    public static synchronized Set<String> names(MinecraftServer server) {
        return Set.copyOf(store(server).keySet());
    }

    private static String describe(BlockState state) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        var props = state.getProperties();
        if (props.isEmpty()) {
            return id;
        }
        StringBuilder sb = new StringBuilder(id).append('[');
        boolean first = true;
        for (var prop : props) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(prop.getName()).append('=').append(propertyValue(state, prop));
        }
        return sb.append(']').toString();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static String propertyValue(BlockState state, net.minecraft.world.level.block.state.properties.Property prop) {
        return String.valueOf(state.getValue(prop));
    }
}
