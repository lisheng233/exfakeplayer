package com.lisheng.exfakeplayer.server.action;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 测试夹具与清理动作（P0-3）：
 * fixture platform/arena/player、cleanup entities/blocks。
 * 全部直接操作 ServerLevel / ServerPlayer，不依赖 OP 或外部命令。
 */
public final class FixtureActions {

    private static final int MAX_PLATFORM_RADIUS = 32;
    private static final long MAX_CLEANUP_VOLUME = 32768L;

    private final FakePlayerController controller;
    private final PlayerActions actions;

    FixtureActions(FakePlayerController controller, PlayerActions actions) {
        this.controller = controller;
        this.actions = actions;
    }

    private ServerPlayer player() {
        return this.controller.player();
    }

    /**
     * fixture platform &lt;radius&gt;：在假人脚下生成石头测试平台，并清空平台上方 3 格。
     */
    public ActionResult platform(int radius) {
        if (radius < 1 || radius > MAX_PLATFORM_RADIUS) {
            return ActionResult.failed("radius must be 1-" + MAX_PLATFORM_RADIUS);
        }
        ServerPlayer player = player();
        ServerLevel level = player.level();
        BlockPos center = player.blockPosition();
        int y = center.getY() - 1;
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int placed = 0;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                cursor.set(center.getX() + dx, y, center.getZ() + dz);
                if (!level.getBlockState(cursor).is(Blocks.STONE)) {
                    level.setBlockAndUpdate(cursor.immutable(), stone);
                    placed++;
                }
                for (int dy = 1; dy <= 3; dy++) {
                    cursor.set(center.getX() + dx, y + dy, center.getZ() + dz);
                    if (!level.getBlockState(cursor).isAir()) {
                        level.setBlockAndUpdate(cursor.immutable(), air);
                    }
                }
            }
        }
        this.controller.client().pump();
        return ActionResult.success("platform ready: center=" + center.getX() + "," + y + "," + center.getZ()
                + " radius=" + radius + " placed=" + placed);
    }

    /**
     * fixture arena [radius]：清天气/时间、设难度 NORMAL、关闭自然生成与天气/时间流逝、
     * 并在假人脚下创建隔离平台（默认半径 8）。
     */
    public ActionResult arena(int radius) {
        if (radius < 2 || radius > MAX_PLATFORM_RADIUS) {
            return ActionResult.failed("radius must be 2-" + MAX_PLATFORM_RADIUS);
        }
        ServerPlayer player = player();
        ServerLevel level = player.level();
        MinecraftServer server = this.controller.server();
        // 26.3：天气与时间改为 WeatherData / ClockManager 驱动；游戏规则改为类型化常量
        var weather = level.getWeatherData();
        weather.setRaining(false);
        weather.setThundering(false);
        weather.setRainTime(0);
        weather.setThunderTime(0);
        weather.setClearWeatherTime(6000);
        server.setDifficulty(Difficulty.NORMAL, true);
        GameRules rules = server.getGameRules();
        rules.set(GameRules.SPAWN_MOBS, false, server);
        rules.set(GameRules.ADVANCE_TIME, false, server);
        rules.set(GameRules.ADVANCE_WEATHER, false, server);
        rules.set(GameRules.MOB_GRIEFING, false, server);
        try {
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 1000");
        } catch (Throwable ignored) {
        }
        ActionResult platform = this.platform(radius);
        if (platform.isFailed()) {
            return platform;
        }
        return ActionResult.success("arena ready in " + level.dimension().identifier()
                + ": clear weather, day 1000, difficulty normal,"
                + " doMobSpawning=false, doDaylightCycle=false, doWeatherCycle=false; "
                + platform.message());
    }

    /**
     * fixture player：重置假人背包、效果、冷却、持久化数据、生命/饥饿，并回到出生点。
     */
    public ActionResult resetPlayer() {
        ServerPlayer player = player();
        ServerLevel level = player.level();
        int items = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            if (!player.getInventory().getItem(i).isEmpty()) {
                items++;
            }
        }
        player.getInventory().clearContent();
        player.getInventory().setSelectedSlot(0);
        int effects = player.getActiveEffects().size();
        for (MobEffectInstance effect : new ArrayList<>(player.getActiveEffects())) {
            player.removeEffect(effect.getEffect());
        }
        this.actions.clearCooldown(null);
        CompoundTag persistent = com.lisheng.exfakeplayer.server.PersistentData.of(player);
        int pdcKeys = persistent.keySet().size();
        for (String key : new ArrayList<>(persistent.keySet())) {
            persistent.remove(key);
        }
        player.stopUsingItem();
        if (player.isPassenger()) {
            player.stopRiding();
        }
        this.controller.keys().releaseAll();
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        player.getFoodData().setSaturation(5.0F);
        player.setAirSupply(player.getMaxAirSupply());
        player.clearFire();
        player.setRemainingFireTicks(0);
        player.resetFallDistance();
        BlockPos spawn = findSpawnStandPosition(level, level.getRespawnData().globalPos().pos());
        player.setDeltaMovement(Vec3.ZERO);
        player.connection.teleport(spawn.getX() + 0.5D, spawn.getY(), spawn.getZ() + 0.5D, 0.0F, 0.0F);
        this.controller.client().pump();
        return ActionResult.success("player reset: items=" + items + ", effects=" + effects
                + ", pdcKeys=" + pdcKeys + ", spawn=" + spawn.toShortString());
    }

    /**
     * fixture playerdata：断开连接、删除该 UUID 的 playerdata 文件后重新登录。
     * 用于需要“全新角色”（能力值/境界/绑定等归零）的确定性回归。
     */
    public ActionResult resetPlayerData() {
        ServerPlayer player = player();
        String name = this.controller.name();
        UUID uuid = this.controller.uuid();
        var level = player.level();
        var pos = player.position();
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        var mode = player.gameMode.getGameModeForPlayer();
        ActionResult removed = this.controller.manager().remove(name);
        if (!removed.isOk()) {
            return removed;
        }
        int deleted = 0;
        try {
            Path dir = this.controller.server().getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR);
            for (String suffix : new String[]{".dat", ".dat_old"}) {
                if (Files.deleteIfExists(dir.resolve(uuid.toString() + suffix))) {
                    deleted++;
                }
            }
        } catch (Throwable t) {
            return ActionResult.failed("playerdata reset failed after disconnect: " + t);
        }
        ActionResult spawned = this.controller.manager().spawn(name, level, pos, yaw, pitch, uuid);
        if (spawned.isFailed()) {
            return spawned;
        }
        FakePlayerController fresh = this.controller.manager().get(name);
        if (fresh != null && mode != null) {
            fresh.actions().setGameMode(mode.getName());
        }
        return ActionResult.success("playerdata reset + respawned: " + name
                + " (deleted " + deleted + " file(s)) at "
                + String.format(Locale.ROOT, "%.2f,%.2f,%.2f", pos.x, pos.y, pos.z));
    }

    private static BlockPos findSpawnStandPosition(ServerLevel level, BlockPos spawn) {
        BlockPos feet = spawn;
        for (int i = 0; i < 6; i++) {
            if (level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                    && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()) {
                return feet;
            }
            feet = feet.above();
        }
        return feet;
    }

    /**
     * cleanup entities tag:&lt;tag&gt; | type:&lt;entityId&gt; | @e[...]：
     * 移除匹配的实体（跳过玩家，防止误删假人/真人）。
     */
    public ActionResult cleanupEntities(String spec) {
        ServerPlayer player = player();
        ServerLevel level = player.level();
        String mode;
        String value;
        if (spec.startsWith("@")) {
            mode = "selector";
            value = spec;
        } else if (spec.regionMatches(true, 0, "tag:", 0, 4)) {
            mode = "tag";
            value = spec.substring(4);
        } else if (spec.regionMatches(true, 0, "type:", 0, 5)) {
            mode = "type";
            value = spec.substring(5);
        } else {
            return ActionResult.failed("usage: cleanup entities tag:<tag> | type:<entityId> | @e[...]");
        }
        if (value.isBlank()) {
            return ActionResult.failed("cleanup entities: empty " + mode + " value");
        }
        List<Entity> matches = new ArrayList<>();
        if (mode.equals("selector")) {
            try {
                CommandSourceStack source = player.createCommandSourceStack();
                StringReader reader = new StringReader(value);
                EntitySelector selector = new EntitySelectorParser(reader, true).parse();
                if (reader.canRead()) {
                    return ActionResult.failed("trailing characters after selector: '" + reader.getRemaining() + "'");
                }
                matches.addAll(selector.findEntities(source));
            } catch (CommandSyntaxException e) {
                return ActionResult.failed("invalid selector '" + value + "': " + e.getMessage());
            }
        } else {
            for (Entity entity : level.getAllEntities()) {
                if (entity == player) {
                    continue;
                }
                if (mode.equals("tag")) {
                    if (entity.entityTags().contains(value)) {
                        matches.add(entity);
                    }
                } else {
                    String type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
                    if (type.equals(normalizeId(value))) {
                        matches.add(entity);
                    }
                }
            }
        }
        int removed = 0;
        int skippedPlayers = 0;
        for (Entity entity : matches) {
            if (entity instanceof Player) {
                skippedPlayers++;
                continue;
            }
            entity.discard();
            removed++;
        }
        return ActionResult.success("removed " + removed + " entities (" + spec + ")"
                + (skippedPlayers > 0 ? ", skipped " + skippedPlayers + " player(s)" : ""));
    }

    /**
     * cleanup blocks &lt;x1 y1 z1&gt; &lt;x2 y2 z2&gt;：把区域内非空气方块清为空气。
     */
    public ActionResult cleanupBlocks(BlockPos a, BlockPos b) {
        ServerPlayer player = player();
        ServerLevel level = player.level();
        int minX = Math.min(a.getX(), b.getX());
        int minY = Math.min(a.getY(), b.getY());
        int minZ = Math.min(a.getZ(), b.getZ());
        int maxX = Math.max(a.getX(), b.getX());
        int maxY = Math.max(a.getY(), b.getY());
        int maxZ = Math.max(a.getZ(), b.getZ());
        long volume = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        if (volume > MAX_CLEANUP_VOLUME) {
            return ActionResult.failed("region too large (" + volume + " blocks, max " + MAX_CLEANUP_VOLUME + ")");
        }
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int changed = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    cursor.set(x, y, z);
                    if (!level.getBlockState(cursor).isAir()) {
                        level.setBlockAndUpdate(cursor.immutable(), air);
                        changed++;
                    }
                }
            }
        }
        this.controller.client().pump();
        return ActionResult.success("cleared " + changed + " blocks in "
                + new BlockPos(minX, minY, minZ).toShortString() + ".."
                + new BlockPos(maxX, maxY, maxZ).toShortString());
    }

    private static String normalizeId(String id) {
        return id.indexOf(':') >= 0 ? id.toLowerCase(Locale.ROOT) : "minecraft:" + id.toLowerCase(Locale.ROOT);
    }
}
