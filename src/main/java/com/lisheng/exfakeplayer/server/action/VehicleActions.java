package com.lisheng.exfakeplayer.server.action;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.api.FakeKey;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPaddleBoatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;

import org.jspecify.annotations.Nullable;
import java.lang.reflect.Field;
import java.util.Comparator;
import java.util.List;

/**
 * 载具交互：上/下船与矿车、乘客输入、载具位置同步。
 *
 * 船在服务端不运行客户端物理（Boat#isControlledByLocalInstance 为 false），
 * 位置完全由客户端的 {@link ServerboundMoveVehiclePacket} 权威驱动；
 * 这里按真实客户端的控制模型模拟划船（W/S 加减速、A/D 转向），
 * 把结果以载具移动包回传，服务端 handleMoveVehicle 负责碰撞校验与落地。
 */
public final class VehicleActions {

    // 正式服里 ServerGamePacketListenerImpl 的字段是混淆名，按名字反射会拿到 null。
    // lastVehicle 的类型（Entity）在这个类里是唯一的，所以按类型兜底；
    // 下面那三个坐标没有类型可区分，正式服会是 null → trackingBroken，划船退化为「不追踪位置」，
    // 不影响假人本身可用（这是刻意的降级，不是静默失败：trackingBroken 会被打印）。
    private static final Field LAST_VEHICLE = findFieldByNameOrType("lastVehicle", net.minecraft.world.entity.Entity.class);
    private static final Field FIRST_X = findField("vehicleFirstGoodX");
    private static final Field FIRST_Y = findField("vehicleFirstGoodY");
    private static final Field FIRST_Z = findField("vehicleFirstGoodZ");
    private static final Field LAST_X = findField("vehicleLastGoodX");
    private static final Field LAST_Y = findField("vehicleLastGoodY");
    private static final Field LAST_Z = findField("vehicleLastGoodZ");
    private static boolean trackingBroken;

    private final FakePlayerController controller;
    private double boatSpeed;
    @Nullable
    private Entity trackedVehicle;

    VehicleActions(FakePlayerController controller) {
        this.controller = controller;
    }

    private ServerPlayer player() {
        return this.controller.player();
    }

    private static Field findFieldByNameOrType(String name, Class<?> type) {
        Field byName = findField(name);
        if (byName != null) {
            return byName;
        }
        try {
            Class<?> owner = Class.forName("net.minecraft.server.network.ServerGamePacketListenerImpl");
            Field found = null;
            for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (!type.isAssignableFrom(f.getType())) continue;
                    if (found != null) return null;
                    found = f;
                }
                if (found != null) break;
            }
            if (found != null) {
                try {
                    found.setAccessible(true);
                } catch (Throwable ignored) {
                }
            }
            return found;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Field findField(String name) {
        try {
            Field field = Class.forName("net.minecraft.server.network.ServerGamePacketListenerImpl")
                    .getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    // 上/下载具
    // ------------------------------------------------------------------

    /**
     * 上传具：右键最近的可骑乘实体（船/矿车优先，其次其它非玩家实体）。
     */
    public ActionResult ride(@Nullable Entity target, PlayerActions.@Nullable Completion callback) {
        ServerPlayer player = player();
        if (player.isPassenger()) {
            return ActionResult.failed("already riding " + player.getRootVehicle().getName().getString());
        }
        Entity vehicle = target;
        if (vehicle == null) {
            vehicle = this.findNearestRideable(player, 8.0D);
        }
        if (vehicle == null) {
            return ActionResult.failed("no rideable entity in range 8 blocks");
        }
        if (vehicle == player) {
            return ActionResult.failed("cannot ride yourself");
        }
        if (!player.isWithinEntityInteractionRange(vehicle, 3.0D)) {
            return ActionResult.failed("vehicle out of reach");
        }
        player.connection.handleInteract(new ServerboundInteractPacket(
                vehicle.getId(), InteractionHand.MAIN_HAND,
                new Vec3(0.0D, vehicle.getBbHeight() * 0.5D, 0.0D), player.isShiftKeyDown()));
        this.controller.client().pump();
        boolean riding = player.getRootVehicle() != player;
        ActionResult result = riding
                ? ActionResult.success("riding " + vehicle.getType() + " (" + vehicle.getName().getString() + ")")
                : ActionResult.failed("interaction did not mount "
                        + vehicle.getName().getString() + " (may require a saddle/seat or empty seat)");
        if (callback != null) {
            callback.onComplete(result);
        }
        return result;
    }

    /**
     * 下载具：发送潜行按键（服务端 Player#rideTick 的 wantsToStopRiding 路径），
     * 两个 tick 后检查结果并释放潜行。
     */
    public ActionResult dismount(PlayerActions.@Nullable Completion callback) {
        ServerPlayer player = player();
        if (!player.isPassenger()) {
            return ActionResult.failed("not riding");
        }
        this.sendSneakInput(player, true);
        player.setShiftKeyDown(true);
        this.controller.client().pump();
        this.controller.scheduler().delay(2, () -> {
            ServerPlayer current = player();
            this.sendSneakInput(current, false);
            current.setShiftKeyDown(false);
            boolean ok = !current.isPassenger();
            ActionResult result = ok ? ActionResult.success("dismounted")
                    : ActionResult.failed("still riding " + current.getRootVehicle().getName().getString());
            if (callback != null) {
                callback.onComplete(result);
            }
        });
        return ActionResult.started("dismounting");
    }

    /**
     * 手动把载具瞬移到指定坐标（走真实的载具移动包）。
     */
    public ActionResult moveVehicleTo(double x, double y, double z) {
        ServerPlayer player = player();
        Entity root = player.getRootVehicle();
        if (root == player) {
            return ActionResult.failed("not riding any vehicle");
        }
        if (!this.ensureTracking(root)) {
            return ActionResult.failed("vehicle tracking unavailable (reflection failed)");
        }
        this.sendVehicleMove(root, x, y, z, root.getYRot(), root.getXRot());
        return ActionResult.success(String.format("vehicle moved to %.2f %.2f %.2f (%s)",
                x, y, z, root.getType().toString()));
    }

    /**
     * 划桨动画（视觉同步）。
     */
    public ActionResult paddle(boolean left, boolean right) {
        ServerPlayer player = player();
        Entity root = player.getRootVehicle();
        if (!(root instanceof Boat)) {
            return ActionResult.failed("not riding a boat");
        }
        player.connection.handlePaddleBoat(new ServerboundPaddleBoatPacket(left, right));
        this.controller.client().pump();
        return ActionResult.success("paddled left=" + left + " right=" + right);
    }

    @Nullable
    private Entity findNearestRideable(ServerPlayer player, double radius) {
        List<Entity> entities = player.level().getEntities(player, player.getBoundingBox().inflate(radius));
        Entity vehicle = entities.stream()
                .filter(e -> e instanceof Boat || e instanceof AbstractMinecart)
                .min(Comparator.comparingDouble(e -> e.distanceToSqr(player)))
                .orElse(null);
        if (vehicle != null) {
            return vehicle;
        }
        return entities.stream()
                .filter(e -> e != player && e.isAlive() && !(e instanceof Player) && !e.isSpectator())
                .min(Comparator.comparingDouble(e -> e.distanceToSqr(player)))
                .orElse(null);
    }

    // ------------------------------------------------------------------
    // 每 tick 载具模拟
    // ------------------------------------------------------------------

    public void tick() {
        ServerPlayer player = player();
        if (player.hasDisconnected()) {
            return;
        }
        Entity root = player.getRootVehicle();
        if (root == player) {
            if (this.trackedVehicle != null) {
                this.clearTracking();
            }
            this.boatSpeed = 0;
            return;
        }
        if (root.getControllingPassenger() != player) {
            return;
        }
        if (!this.ensureTracking(root)) {
            return;
        }
        if (root instanceof Boat boat) {
            this.simulateBoat(boat, player);
        } else {
            // 矿车等由服务端物理驱动，这里只做与真实客户端一致的当前位置同步。
            this.sendVehicleMove(root, root.getX(), root.getY(), root.getZ(), root.getYRot(), root.getXRot());
        }
    }

    private void simulateBoat(Boat boat, ServerPlayer player) {
        boolean forward = this.controller.keys().isHeld(FakeKey.FORWARD);
        boolean back = this.controller.keys().isHeld(FakeKey.BACK);
        boolean left = this.controller.keys().isHeld(FakeKey.LEFT);
        boolean right = this.controller.keys().isHeld(FakeKey.RIGHT);

        float turn = (right ? 1.0F : 0.0F) - (left ? 1.0F : 0.0F);
        float yaw = boat.getYRot() + turn * 3.0F;
        float acceleration = forward ? 0.04F : (back ? -0.02F : 0.0F);
        this.boatSpeed = (this.boatSpeed + acceleration) * 0.88F;
        this.boatSpeed = Math.max(-0.25F, Math.min(0.5F, this.boatSpeed));

        double rad = Math.toRadians(yaw);
        double targetX = boat.getX() - Math.sin(rad) * this.boatSpeed;
        double targetZ = boat.getZ() + Math.cos(rad) * this.boatSpeed;
        this.sendVehicleMove(boat, targetX, boat.getY(), targetZ, yaw, boat.getXRot());

        // 被阻挡时衰减速度（服务端 move 未接受位移）
        double blocked = Math.abs(boat.getX() - targetX) + Math.abs(boat.getZ() - targetZ);
        if (blocked > 0.1D) {
            this.boatSpeed *= 0.5D;
        }

        player.connection.handlePaddleBoat(new ServerboundPaddleBoatPacket(
                forward || left, forward || right));
        this.controller.client().pump();

        float xxa = (left ? 1.0F : 0.0F) - (right ? 1.0F : 0.0F);
        float zza = (forward ? 1.0F : 0.0F) - (back ? 1.0F : 0.0F);
        player.connection.handlePlayerInput(new ServerboundPlayerInputPacket(new Input(
                zza > 0.0F, zza < 0.0F, xxa > 0.0F, xxa < 0.0F, false,
                player.isShiftKeyDown(), player.isSprinting())));
        this.controller.client().pump();
    }

    /**
     * 以"临时设置实体位置 -> 构造包 -> 恢复位置"的方式生成任意目标位置的载具移动包，
     * 包内容走真实 handleMoveVehicle（lastVehicle 校验/碰撞/落地/位置纠正）。
     */
    private void sendVehicleMove(Entity vehicle, double x, double y, double z, float yaw, float pitch) {
        ServerPlayer player = player();
        double oldX = vehicle.getX();
        double oldY = vehicle.getY();
        double oldZ = vehicle.getZ();
        float oldYaw = vehicle.getYRot();
        float oldPitch = vehicle.getXRot();
        vehicle.setPos(x, y, z);
        vehicle.setYRot(yaw);
        vehicle.setXRot(pitch);
        ServerboundMoveVehiclePacket packet = ServerboundMoveVehiclePacket.fromEntity(vehicle);
        vehicle.setPos(oldX, oldY, oldZ);
        vehicle.setYRot(oldYaw);
        vehicle.setXRot(oldPitch);
        player.connection.handleMoveVehicle(packet);
        this.controller.client().pump();
    }

    // ------------------------------------------------------------------
    // lastVehicle 跟踪（真实连接由 ServerGamePacketListenerImpl#tick 维护，
    // 这里没有 connection tick，需要手动同步这些字段）
    // ------------------------------------------------------------------

    private boolean ensureTracking(Entity vehicle) {
        if (trackingBroken) {
            return false;
        }
        if (LAST_VEHICLE == null || FIRST_X == null || LAST_X == null) {
            trackingBroken = true;
            ExFakePlayerMod.LOGGER.warn("Vehicle tracking fields unavailable; vehicle movement disabled");
            return false;
        }
        try {
            Object listener = player().connection;
            if (LAST_VEHICLE.get(listener) != vehicle) {
                LAST_VEHICLE.set(listener, vehicle);
                this.setGoodFields(listener, vehicle.getX(), vehicle.getY(), vehicle.getZ());
                this.boatSpeed = 0;
            }
            this.trackedVehicle = vehicle;
            return true;
        } catch (Throwable t) {
            trackingBroken = true;
            ExFakePlayerMod.LOGGER.warn("Vehicle tracking reflection failed", t);
            return false;
        }
    }

    private void setGoodFields(Object listener, double x, double y, double z) throws IllegalAccessException {
        FIRST_X.setDouble(listener, x);
        FIRST_Y.setDouble(listener, y);
        FIRST_Z.setDouble(listener, z);
        LAST_X.setDouble(listener, x);
        LAST_Y.setDouble(listener, y);
        LAST_Z.setDouble(listener, z);
    }

    private void clearTracking() {
        this.trackedVehicle = null;
        this.boatSpeed = 0;
        if (!trackingBroken && LAST_VEHICLE != null) {
            try {
                LAST_VEHICLE.set(player().connection, null);
            } catch (Throwable ignored) {
            }
        }
    }

    /** 26.3：潜行状态通过 ServerboundPlayerInputPacket(Input.shift) 上报。 */
    private void sendSneakInput(ServerPlayer current, boolean sneak) {
        current.connection.handlePlayerInput(new ServerboundPlayerInputPacket(new Input(
                false, false, false, false, false, sneak, current.isSprinting())));
    }

    @Nullable
    public Entity trackedVehicle() {
        return this.trackedVehicle;
    }
}
