package com.lisheng.exfakeplayer.server;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.mojang.authlib.GameProfile;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 虚拟玩家注册表与生命周期管理。
 *
 * 每个虚拟玩家都是一个真实的 ServerPlayer：通过 PlayerList#placeNewPlayer 完成完整登录流程，
 * 进入 level.players、触发 PlayerLoggedInEvent、拥有 stats/advancements/capabilities，
 * 并且所有操作都通过真实数据包处理路径（ServerGamePacketListenerImpl）执行。
 */
public final class FakePlayerManager {

    private static final Map<MinecraftServer, FakePlayerManager> INSTANCES = new IdentityHashMap<>();

    private final MinecraftServer server;
    private final Map<String, FakePlayerController> players = new LinkedHashMap<>();

    private FakePlayerManager(MinecraftServer server) {
        this.server = server;
    }

    public static synchronized FakePlayerManager get(MinecraftServer server) {
        return INSTANCES.computeIfAbsent(server, FakePlayerManager::new);
    }

    public static synchronized void onServerStopped(MinecraftServer server) {
        FakePlayerManager manager = INSTANCES.remove(server);
        if (manager != null) {
            manager.shutdown();
        }
    }

    public MinecraftServer server() {
        return server;
    }

    // ------------------------------------------------------------------
    // 生命周期
    // ------------------------------------------------------------------

    public ActionResult spawn(String name, @Nullable ServerLevel level, Vec3 pos, float yaw, float pitch, @Nullable UUID uuid) {
        if (name == null || !name.matches("[a-zA-Z0-9_]{1,16}")) {
            return ActionResult.failed("invalid player name (1-16 chars, letters/digits/underscore)");
        }
        if (this.players.containsKey(name.toLowerCase(Locale.ROOT))) {
            return ActionResult.failed("fake player '" + name + "' already exists");
        }
        if (this.server.getPlayerList().getPlayerByName(name) != null) {
            return ActionResult.failed("a player named '" + name + "' is already online");
        }
        ServerLevel targetLevel = level == null ? this.server.overworld() : level;
        UUID targetUuid = uuid == null ? offlineUuid(name) : uuid;
        GameProfile profile = new GameProfile(targetUuid, name);
        try {
            ServerPlayer player = new ServerPlayer(this.server, targetLevel, profile, ClientInformation.createDefault());
            // 26.3：与原版登录流程（PrepareSpawnTask#spawn）一致，在 placeNewPlayer 之前加载 playerdata
            // （原版 Fabric 的 placeNewPlayer 不负责读档；不加载的话重连/重登后背包等数据会丢失）。
            try {
                this.server.getPlayerList().loadPlayerData(new net.minecraft.server.players.NameAndId(targetUuid, name))
                        .ifPresent(tag -> {
                            try (net.minecraft.util.ProblemReporter.ScopedCollector reporter =
                                         new net.minecraft.util.ProblemReporter.ScopedCollector(player.problemPath(), com.lisheng.exfakeplayer.ExFakePlayerMod.LOGGER)) {
                                player.load(net.minecraft.world.level.storage.TagValueInput.create(
                                        reporter, this.server.registryAccess(), tag));
                            }
                        });
            } catch (Throwable t) {
                com.lisheng.exfakeplayer.ExFakePlayerMod.LOGGER.warn("Failed to load playerdata for fake player {}: {}", name, t);
            }
            player.setPos(pos.x, pos.y, pos.z);
            player.setYRot(yaw);
            player.setXRot(pitch);
            player.setYHeadRot(yaw);
            player.setYBodyRot(yaw);

            Connection connection = new Connection(PacketFlow.SERVERBOUND);
            SimulatedClient client = new SimulatedClient(connection);
            this.server.getPlayerList().placeNewPlayer(connection, player,
                    new CommonListenerCookie(profile, 0, ClientInformation.createDefault(), false));

            ServerPlayer joined = this.server.getPlayerList().getPlayerByName(name);
            if (joined == null) {
                return ActionResult.failed("player joined but was not registered in player list (check server log)");
            }
            client.bindPlayer(joined);
            client.pump();

            // 将玩家放到请求的位置（playerdata 可能覆盖过初始坐标），并处理传送确认
            joined.connection.teleport(pos.x, pos.y, pos.z, yaw, pitch);
            client.pump();
            joined.level().getChunkSource().move(joined);

            FakePlayerController controller = new FakePlayerController(this, this.server, joined, client, name, targetUuid);
            this.players.put(name.toLowerCase(Locale.ROOT), controller);
            return ActionResult.success("spawned fake player " + name, Map.of(
                    "uuid", targetUuid.toString(),
                    "entityId", joined.getId(),
                    "dimension", joined.level().dimension().identifier().toString(),
                    "pos", String.format("%.2f,%.2f,%.2f", joined.getX(), joined.getY(), joined.getZ())));
        } catch (Throwable t) {
            return ActionResult.failed("failed to spawn fake player: " + t);
        }
    }

    public ActionResult remove(String name) {
        FakePlayerController controller = this.get(name);
        if (controller == null) {
            return ActionResult.failed("no fake player named '" + name + "'");
        }
        this.players.remove(name.toLowerCase(Locale.ROOT));
        ServerPlayer player = controller.player();
        try {
            controller.shutdown();
            controller.markRemoved();
            this.server.getPlayerList().remove(player);
            return ActionResult.success("removed fake player " + name);
        } catch (Throwable t) {
            return ActionResult.failed("failed to remove fake player: " + t);
        }
    }

    @Nullable
    public FakePlayerController get(String name) {
        if (name == null) {
            return null;
        }
        return this.players.get(name.toLowerCase(Locale.ROOT));
    }

    public List<FakePlayerController> all() {
        return new ArrayList<>(this.players.values());
    }

    public List<String> names() {
        return new ArrayList<>(this.players.values().stream().map(FakePlayerController::name).toList());
    }

    // ------------------------------------------------------------------
    // tick
    // ------------------------------------------------------------------

    public void tickPre() {
        for (FakePlayerController controller : new ArrayList<>(this.players.values())) {
            try {
                controller.tickPre();
            } catch (Throwable t) {
                com.lisheng.exfakeplayer.ExFakePlayerMod.LOGGER.error("Fake player {} tickPre failed", controller.name(), t);
            }
        }
    }

    public void tickPost() {
        for (FakePlayerController controller : new ArrayList<>(this.players.values())) {
            try {
                controller.tickPost();
            } catch (Throwable t) {
                com.lisheng.exfakeplayer.ExFakePlayerMod.LOGGER.error("Fake player {} tickPost failed", controller.name(), t);
            }
            if (controller.client().isDisconnected() || controller.player().hasDisconnected()) {
                this.players.remove(controller.name().toLowerCase(Locale.ROOT));
                controller.shutdown();
                controller.markRemoved();
                com.lisheng.exfakeplayer.ExFakePlayerMod.LOGGER.warn("Fake player {} disconnected: {}",
                        controller.name(), controller.client().disconnectReason());
            }
        }
    }

    public void shutdown() {
        for (FakePlayerController controller : this.players.values()) {
            controller.shutdown();
            controller.markRemoved();
        }
        this.players.clear();
    }

    /**
     * 稳定的离线玩家 UUID（与离线模式规则一致）：同名假玩家跨次生成 UUID 不变，
     * 便于客户端皮肤、ops.json、playerdata 等保持一致。
     */
    public static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
