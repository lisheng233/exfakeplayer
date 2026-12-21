package com.lisheng.exfakeplayer.server.action;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * 服务端寻路与导航：
 *
 * <ul>
 *   <li>{@code goto <x y z> [tol <d>] [timeout <ticks>]}：A* 网格寻路（走 / 跳上 1 格 / 下落 ≤3 格），
 *       逐 tick 写入 {@code zza/yaw/jumping} 驱动真实服务端物理到达目标；</li>
 *   <li>{@code follow <selector> [distance] [timeout <ticks>]}：持续重新规划路径直到距目标实体不超过 distance；</li>
 *   <li>{@code collect <itemId|nearest> [radius] [timeout <ticks>]}：走到最近匹配掉落物旁等待自动拾取。</li>
 * </ul>
 *
 * <p>寻路假设整格碰撞地形（完整方块）；水、岩浆、火、仙人掌、岩浆块、细雪、台阶/楼梯等按不可通行处理。
 * 同一假人同时只能有一个导航任务；{@code stop} 会取消导航（脚本中以 CANCELLED 结束，与中止挖掘一致）。</p>
 */
public final class Navigation {

    private enum Mode {GOTO, FOLLOW, COLLECT}

    private static final int MAX_EXPANSIONS = 8000;
    private static final double WAYPOINT_RADIUS = 0.35D;
    private static final Direction[] HORIZONTAL = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

    private final FakePlayerController controller;

    private boolean active;
    private Mode mode = Mode.GOTO;
    private int startTick;
    private int deadlineTick;
    @Nullable
    private PlayerActions.Completion completion;

    // GOTO
    @Nullable
    private Vec3 targetPos;
    private double tolerance = 0.8D;
    private int planRetries;

    // FOLLOW
    @Nullable
    private String selectorText;
    @Nullable
    private Entity targetEntity;
    private double stopDistance = 2.0D;

    // COLLECT
    @Nullable
    private String collectItemSpec;
    private double collectRadius = 8.0D;
    @Nullable
    private ItemEntity targetItem;
    private String collectTargetName = "";
    private int arrivedTicks;

    // 路径状态
    private final List<BlockPos> path = new ArrayList<>();
    private int pathIndex;
    private int lastWaypointIndex = -1;
    private int replanCooldownTicks;
    private int planFailures;
    private int stuckTicks;
    private Vec3 lastProgressPos = Vec3.ZERO;

    Navigation(FakePlayerController controller) {
        this.controller = controller;
    }

    public boolean isActive() {
        return active;
    }

    @Nullable
    public String describe() {
        if (!active) {
            return null;
        }
        return switch (mode) {
            case GOTO -> "goto " + fmt(targetPos);
            case FOLLOW -> "follow " + selectorText;
            case COLLECT -> "collect " + (collectItemSpec == null ? "nearest" : collectItemSpec);
        };
    }

    // ------------------------------------------------------------------
    // 启动入口
    // ------------------------------------------------------------------

    public ActionResult startGoto(Vec3 target, double tol, int timeoutTicks, @Nullable PlayerActions.Completion cb) {
        if (!this.controller.isAliveAndOnline()) {
            return ActionResult.failed("player is not online");
        }
        if (this.active) {
            return ActionResult.failed("navigation already active (" + describe() + "); run 'stop' first");
        }
        ServerPlayer player = this.controller.player();
        begin(Mode.GOTO, timeoutTicks, cb);
        this.targetPos = target;
        this.tolerance = Math.max(0.1D, tol);
        if (isGotoArrived(player)) {
            resetState();
            return ActionResult.success("already at " + fmt(target));
        }
        if (!planTo(target, this.tolerance)) {
            resetState();
            return ActionResult.failed("no path to " + fmt(target) + " (no standable goal within tol " + fmt1(this.tolerance)
                    + " or path blocked)");
        }
        this.planRetries = 0;
        return ActionResult.started("walking to " + fmt(target) + " tol=" + fmt1(this.tolerance)
                + " timeout=" + timeoutTicks + "t");
    }

    public ActionResult startFollow(String selector, double distance, int timeoutTicks, @Nullable PlayerActions.Completion cb) {
        if (!this.controller.isAliveAndOnline()) {
            return ActionResult.failed("player is not online");
        }
        if (this.active) {
            return ActionResult.failed("navigation already active (" + describe() + "); run 'stop' first");
        }
        String normalizedSelector = selector.equalsIgnoreCase("nearest")
                ? "@e[type=!minecraft:player,sort=nearest,limit=1]" : selector;
        if (!isValidSelector(normalizedSelector)) {
            return ActionResult.failed("invalid selector: " + selector);
        }
        ServerPlayer player = this.controller.player();
        Entity first = resolveTarget(player, normalizedSelector);
        if (first == null) {
            return ActionResult.failed("follow target not found: " + selector);
        }
        begin(Mode.FOLLOW, timeoutTicks, cb);
        this.selectorText = normalizedSelector;
        this.targetEntity = first;
        this.stopDistance = Math.max(0.5D, distance);
        this.replanCooldownTicks = 0;
        return ActionResult.started("following " + selector + " (stopDist=" + fmt1(this.stopDistance)
                + ", target=" + first.getName().getString() + ") timeout=" + timeoutTicks + "t");
    }

    public ActionResult startCollect(String itemSpec, double radius, int timeoutTicks, @Nullable PlayerActions.Completion cb) {
        if (!this.controller.isAliveAndOnline()) {
            return ActionResult.failed("player is not online");
        }
        if (this.active) {
            return ActionResult.failed("navigation already active (" + describe() + "); run 'stop' first");
        }
        String normalized = null;
        if (!(itemSpec.equalsIgnoreCase("nearest") || itemSpec.equalsIgnoreCase("any") || itemSpec.equals("*"))) {
            normalized = itemSpec.indexOf(':') >= 0 ? itemSpec : "minecraft:" + itemSpec;
            ResourceLocation id = ResourceLocation.tryParse(normalized);
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) {
                return ActionResult.failed("unknown item: " + itemSpec);
            }
        }
        ServerPlayer player = this.controller.player();
        ItemEntity first = findNearestItem(player.serverLevel(), player, normalized, radius);
        if (first == null) {
            return ActionResult.failed("no item entity"
                    + (normalized == null ? "" : " of " + normalized)
                    + " within " + fmt1(radius) + " blocks");
        }
        begin(Mode.COLLECT, timeoutTicks, cb);
        this.collectItemSpec = normalized;
        this.collectRadius = Math.max(1.0D, radius);
        this.targetItem = first;
        this.collectTargetName = describeItem(first);
        this.replanCooldownTicks = 0;
        this.arrivedTicks = 0;
        return ActionResult.started("collecting " + (normalized == null ? "nearest item" : normalized)
                + " (found " + describeItem(first) + " at " + first.blockPosition().toShortString()
                + ") timeout=" + timeoutTicks + "t");
    }

    private void begin(Mode m, int timeoutTicks, @Nullable PlayerActions.Completion cb) {
        this.active = true;
        this.mode = m;
        this.startTick = this.controller.server().getTickCount();
        this.deadlineTick = this.startTick + Math.max(1, timeoutTicks);
        this.completion = cb;
        this.targetPos = null;
        this.selectorText = null;
        this.targetEntity = null;
        this.collectItemSpec = null;
        this.targetItem = null;
        this.collectTargetName = "";
        this.path.clear();
        this.pathIndex = 0;
        this.lastWaypointIndex = -1;
        this.replanCooldownTicks = 0;
        this.planFailures = 0;
        this.planRetries = 0;
        this.stuckTicks = 0;
        this.arrivedTicks = 0;
        this.lastProgressPos = this.controller.player().position();
    }

    private void resetState() {
        this.active = false;
        this.completion = null;
        this.path.clear();
        this.pathIndex = 0;
        this.targetItem = null;
        this.targetEntity = null;
    }

    // ------------------------------------------------------------------
    // 取消 / 结束
    // ------------------------------------------------------------------

    /** {@code stop} 动作取消导航：脚本中以 CANCELLED 结束（与中止挖掘一致）。 */
    public boolean cancel(String reason) {
        if (!this.active) {
            return false;
        }
        stopInputs();
        this.active = false;
        PlayerActions.Completion cb = this.completion;
        this.completion = null;
        if (cb != null) {
            cb.onComplete(ActionResult.cancelled("navigation stopped: " + reason));
        }
        return true;
    }

    /** 玩家被移除/服务器关闭时静默取消（不回调）。 */
    public void cancelSilently() {
        if (!this.active) {
            return;
        }
        stopInputs();
        this.active = false;
        this.completion = null;
    }

    private void succeed(String message) {
        finish(ActionResult.success(message));
    }

    private void fail(String message) {
        finish(ActionResult.failed(message));
    }

    private void finish(ActionResult result) {
        if (!this.active) {
            return;
        }
        stopInputs();
        this.active = false;
        PlayerActions.Completion cb = this.completion;
        this.completion = null;
        this.targetItem = null;
        this.targetEntity = null;
        if (cb != null) {
            cb.onComplete(result);
        }
    }

    private void stopInputs() {
        try {
            ServerPlayer player = this.controller.player();
            player.zza = 0.0F;
            player.xxa = 0.0F;
            player.setJumping(false);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------
    // 每 tick 驱动（在 FakePlayerController.tickPre 中 keys.tickPre 之后调用）
    // ------------------------------------------------------------------

    public void tick() {
        if (!this.active) {
            return;
        }
        ServerPlayer player = this.controller.player();
        if (!this.controller.isAliveAndOnline() || !player.isAlive()) {
            fail("player is no longer available");
            return;
        }
        long now = this.controller.server().getTickCount();
        if (now > this.deadlineTick) {
            fail("navigation timed out after " + (now - this.startTick) + " ticks (" + describe() + ")");
            return;
        }
        ServerLevel level = player.serverLevel();
        switch (this.mode) {
            case GOTO -> tickGoto(player);
            case FOLLOW -> tickFollow(player, level);
            case COLLECT -> tickCollect(player, level);
        }
        if (this.active) {
            driveAlongPath(player);
        }
    }

    private void tickGoto(ServerPlayer player) {
        if (isGotoArrived(player)) {
            succeed("arrived at " + fmt(this.targetPos) + " in " + (this.controller.server().getTickCount() - this.startTick) + " ticks");
            return;
        }
        if (this.pathIndex >= this.path.size()) {
            if (this.planRetries >= 3) {
                fail("could not reach " + fmt(this.targetPos) + " (still at " + fmt(player.position()) + ")");
                return;
            }
            this.planRetries++;
            if (!planTo(this.targetPos, this.tolerance)) {
                fail("lost path to " + fmt(this.targetPos) + " (replan failed)");
            }
        }
    }

    private void tickFollow(ServerPlayer player, ServerLevel level) {
        Entity target = this.targetEntity;
        if (target == null || target.isRemoved() || !target.isAlive()) {
            target = resolveTarget(player, this.selectorText);
            this.targetEntity = target;
        }
        if (target == null) {
            if (this.replanCooldownTicks > 0) {
                this.replanCooldownTicks--;
                stopInputs();
                return;
            }
            fail("follow target not found: " + this.selectorText);
            return;
        }
        double distSq = player.distanceToSqr(target);
        if (distSq <= this.stopDistance * this.stopDistance) {
            succeed("following " + target.getName().getString() + " (dist=" + fmt1(Math.sqrt(distSq)) + ")");
            return;
        }
        this.replanCooldownTicks--;
        if (this.pathIndex >= this.path.size() || this.replanCooldownTicks <= 0) {
            this.replanCooldownTicks = 10;
            double planTol = Math.max(0.45D, this.stopDistance - 0.75D);
            if (planTo(target.position(), planTol)) {
                this.planFailures = 0;
            } else if (++this.planFailures >= 3) {
                fail("no path to follow target " + target.getName().getString() + " at "
                        + target.blockPosition().toShortString());
            }
        }
    }

    private void tickCollect(ServerPlayer player, ServerLevel level) {
        if (this.targetItem != null && (this.targetItem.isRemoved() || !this.targetItem.isAlive())) {
            succeed("collected " + this.collectTargetName + " in "
                    + (this.controller.server().getTickCount() - this.startTick) + " ticks");
            return;
        }
        if (this.targetItem == null) {
            this.targetItem = findNearestItem(level, player, this.collectItemSpec, this.collectRadius);
            if (this.targetItem == null) {
                fail("no item entity" + (this.collectItemSpec == null ? "" : " of " + this.collectItemSpec)
                        + " within " + fmt1(this.collectRadius) + " blocks");
                return;
            }
            this.collectTargetName = describeItem(this.targetItem);
            this.planFailures = 0;
            this.replanCooldownTicks = 0;
            this.arrivedTicks = 0;
        }
        if (player.distanceToSqr(this.targetItem) <= 1.15D * 1.15D) {
            // 已进入拾取半径（玩家膨胀碰撞箱约 1.4 格）但还没被捡起（尚未 tick 或仍有 pickup delay）：原地等待
            stopInputs();
            this.arrivedTicks++;
            if (this.arrivedTicks > 40) {
                fail("item entity " + this.collectTargetName + " not picked up within 40 ticks (pickup delay?)");
            }
            return;
        }
        this.replanCooldownTicks--;
        if (this.pathIndex >= this.path.size() || this.replanCooldownTicks <= 0) {
            this.replanCooldownTicks = 10;
            if (planTo(this.targetItem.position(), 0.85D)) {
                this.planFailures = 0;
            } else if (++this.planFailures >= 3) {
                fail("no path to item entity " + this.collectTargetName + " at "
                        + this.targetItem.blockPosition().toShortString());
            }
        }
    }

    private void driveAlongPath(ServerPlayer player) {
        while (this.pathIndex < this.path.size() && reachedWaypoint(player, this.path.get(this.pathIndex))) {
            this.pathIndex++;
        }
        if (this.pathIndex >= this.path.size()) {
            stopInputs();
            return;
        }
        if (this.lastWaypointIndex != this.pathIndex) {
            this.lastWaypointIndex = this.pathIndex;
            this.stuckTicks = 0;
            this.lastProgressPos = player.position();
        }
        BlockPos wp = this.path.get(this.pathIndex);
        double tx = wp.getX() + 0.5D;
        double tz = wp.getZ() + 0.5D;
        double dx = tx - player.getX();
        double dz = tz - player.getZ();
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D);
        player.setYRot(yaw);
        player.setYHeadRot(yaw);
        player.setYBodyRot(yaw);
        player.zza = 1.0F;
        player.xxa = 0.0F;
        boolean needJump = wp.getY() > Math.floor(player.getY() + 0.05D);
        if (needJump) {
            player.setJumping(true);
        } else if (this.stuckTicks > 20 && player.onGround()) {
            // 平地卡住（例如被栅栏/台阶等非完整地形挡住）时尝试跳一下
            player.setJumping(true);
        } else {
            player.setJumping(false);
        }
        Vec3 pos = player.position();
        if (pos.distanceToSqr(this.lastProgressPos) > 0.04D) {
            this.lastProgressPos = pos;
            this.stuckTicks = 0;
        } else {
            this.stuckTicks++;
            if (this.stuckTicks > 80) {
                fail("stuck at " + player.blockPosition().toShortString() + " while heading to "
                        + wp.toShortString() + " (" + describe() + ")");
            }
        }
    }

    private boolean isGotoArrived(ServerPlayer player) {
        if (this.targetPos == null) {
            return true;
        }
        double dx = player.getX() - this.targetPos.x;
        double dz = player.getZ() - this.targetPos.z;
        return Math.sqrt(dx * dx + dz * dz) <= this.tolerance
                && Math.abs(player.getY() - this.targetPos.y) <= 0.6D;
    }

    private static boolean reachedWaypoint(ServerPlayer player, BlockPos wp) {
        double dx = player.getX() - (wp.getX() + 0.5D);
        double dz = player.getZ() - (wp.getZ() + 0.5D);
        return dx * dx + dz * dz <= WAYPOINT_RADIUS * WAYPOINT_RADIUS
                && Math.abs(player.getY() - wp.getY()) <= 0.85D;
    }

    private static BlockPos feetBlock(ServerPlayer player) {
        return new BlockPos(Mth.floor(player.getX()), Mth.floor(player.getY() + 0.05D), Mth.floor(player.getZ()));
    }

    // ------------------------------------------------------------------
    // A* 寻路
    // ------------------------------------------------------------------

    private boolean planTo(Vec3 target, double tol) {
        ServerPlayer player = this.controller.player();
        ServerLevel level = player.serverLevel();
        BlockPos start = feetBlock(player);
        int targetY = Mth.floor(target.y + 0.001D);
        double horiz = Math.max(0.3D, tol) + 0.05D;
        int cx = Mth.floor(target.x);
        int cz = Mth.floor(target.z);
        int r = Mth.ceil(horiz) + 1;
        List<BlockPos> goals = new ArrayList<>();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (Math.hypot(cx + dx + 0.5D - target.x, cz + dz + 0.5D - target.z) > horiz) {
                    continue;
                }
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos candidate = new BlockPos(cx + dx, targetY + dy, cz + dz);
                    if (isStandable(level, candidate)) {
                        goals.add(candidate);
                    }
                }
            }
        }
        if (goals.isEmpty()) {
            return false;
        }
        List<BlockPos> found = findPath(level, start, goals);
        if (found == null) {
            return false;
        }
        this.path.clear();
        for (int i = 1; i < found.size(); i++) {
            this.path.add(found.get(i));
        }
        this.pathIndex = 0;
        this.lastWaypointIndex = -1;
        this.stuckTicks = 0;
        this.lastProgressPos = player.position();
        return true;
    }

    private boolean isPassable(ServerLevel level, BlockPos pos) {
        if (!level.getFluidState(pos).isEmpty()) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (!state.getCollisionShape(level, pos).isEmpty()) {
            return false;
        }
        return !state.is(Blocks.FIRE) && !state.is(Blocks.SOUL_FIRE) && !state.is(Blocks.LAVA)
                && !state.is(Blocks.CACTUS) && !state.is(Blocks.POWDER_SNOW);
    }

    private boolean isStandable(ServerLevel level, BlockPos feet) {
        if (!isPassable(level, feet) || !isPassable(level, feet.above())) {
            return false;
        }
        BlockPos belowPos = feet.below();
        BlockState below = level.getBlockState(belowPos);
        if (below.is(Blocks.MAGMA_BLOCK) || below.is(Blocks.CACTUS) || below.is(Blocks.CAMPFIRE)
                || below.is(Blocks.SOUL_CAMPFIRE) || below.is(Blocks.SWEET_BERRY_BUSH) || below.is(Blocks.WITHER_ROSE)
                || below.is(Blocks.POWDER_SNOW)) {
            return false;
        }
        VoxelShape shape = below.getCollisionShape(level, belowPos);
        if (shape.isEmpty()) {
            return false;
        }
        return shape.max(Direction.Axis.Y) >= 1.0D - 1e-4D;
    }

    private static final class Node implements Comparable<Node> {
        final BlockPos pos;
        final double g;
        final double f;

        Node(BlockPos pos, double g, double f) {
            this.pos = pos;
            this.g = g;
            this.f = f;
        }

        @Override
        public int compareTo(Node other) {
            int c = Double.compare(this.f, other.f);
            return c != 0 ? c : Double.compare(other.g, this.g);
        }
    }

    private static final class Move {
        final BlockPos pos;
        final double cost;

        Move(BlockPos pos, double cost) {
            this.pos = pos;
            this.cost = cost;
        }
    }

    @Nullable
    private List<BlockPos> findPath(ServerLevel level, BlockPos start, List<BlockPos> goals) {
        if (goals.contains(start)) {
            return List.of(start);
        }
        Set<BlockPos> goalSet = new HashSet<>(goals);
        int minGoalY = Integer.MAX_VALUE;
        int maxGoalY = Integer.MIN_VALUE;
        int maxHoriz = 0;
        for (BlockPos g : goals) {
            minGoalY = Math.min(minGoalY, g.getY());
            maxGoalY = Math.max(maxGoalY, g.getY());
            maxHoriz = Math.max(maxHoriz, Math.abs(g.getX() - start.getX()) + Math.abs(g.getZ() - start.getZ()));
        }
        int loY = Math.min(start.getY(), minGoalY) - 6;
        int hiY = Math.max(start.getY(), maxGoalY) + 6;
        int horizLimit = maxHoriz + 48;

        Map<BlockPos, Double> gScore = new HashMap<>();
        Map<BlockPos, BlockPos> cameFrom = new HashMap<>();
        PriorityQueue<Node> open = new PriorityQueue<>();
        List<Move> moves = new ArrayList<>(8);
        gScore.put(start, 0.0D);
        open.add(new Node(start, 0.0D, heuristic(start, goals)));
        int expanded = 0;
        while (!open.isEmpty() && expanded < MAX_EXPANSIONS) {
            Node current = open.poll();
            Double best = gScore.get(current.pos);
            if (best == null || current.g > best + 1e-9D) {
                continue;
            }
            expanded++;
            if (goalSet.contains(current.pos)) {
                LinkedList<BlockPos> result = new LinkedList<>();
                BlockPos cursor = current.pos;
                result.addFirst(cursor);
                while (cameFrom.containsKey(cursor)) {
                    cursor = cameFrom.get(cursor);
                    result.addFirst(cursor);
                }
                return result;
            }
            moves.clear();
            collectMoves(level, current.pos, moves);
            for (Move move : moves) {
                if (move.pos.getY() < loY || move.pos.getY() > hiY) {
                    continue;
                }
                if (Math.abs(move.pos.getX() - start.getX()) + Math.abs(move.pos.getZ() - start.getZ()) > horizLimit) {
                    continue;
                }
                double ng = current.g + move.cost;
                Double prev = gScore.get(move.pos);
                if (prev == null || ng < prev - 1e-9D) {
                    gScore.put(move.pos, ng);
                    cameFrom.put(move.pos, current.pos);
                    open.add(new Node(move.pos, ng, ng + heuristic(move.pos, goals)));
                }
            }
        }
        return null;
    }

    private void collectMoves(ServerLevel level, BlockPos from, List<Move> out) {
        int y = from.getY();
        for (Direction dir : HORIZONTAL) {
            BlockPos horizontal = from.relative(dir);
            // 1) 平地
            if (isStandable(level, horizontal)) {
                out.add(new Move(horizontal, 1.0D));
                continue;
            }
            // 2) 向上跳 1 格：头顶两格可通行，目标上一格可站立
            if (isPassable(level, from.above()) && isPassable(level, from.above(2))
                    && isStandable(level, horizontal.above())) {
                out.add(new Move(horizontal.above(), 2.0D));
                continue;
            }
            // 3) 向下落 1..3 格：整列可通行且落点可站立
            for (int drop = 1; drop <= 3; drop++) {
                BlockPos landing = horizontal.below(drop);
                if (!isStandable(level, landing)) {
                    continue;
                }
                boolean clear = true;
                for (int k = landing.getY() + 2; k <= y + 1; k++) {
                    if (!isPassable(level, new BlockPos(horizontal.getX(), k, horizontal.getZ()))) {
                        clear = false;
                        break;
                    }
                }
                if (clear) {
                    out.add(new Move(landing, 1.0D + drop * 0.5D));
                    break;
                }
            }
        }
    }

    private static double heuristic(BlockPos pos, List<BlockPos> goals) {
        double best = Double.MAX_VALUE;
        for (BlockPos g : goals) {
            double d = Math.abs(pos.getX() - g.getX()) + Math.abs(pos.getY() - g.getY()) + Math.abs(pos.getZ() - g.getZ());
            if (d < best) {
                best = d;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------
    // 选择器 / 物品实体工具
    // ------------------------------------------------------------------

    private static boolean isValidSelector(String selectorText) {
        try {
            StringReader reader = new StringReader(selectorText);
            new EntitySelectorParser(reader, true).parse();
            return !reader.canRead();
        } catch (CommandSyntaxException e) {
            return false;
        }
    }

    @Nullable
    private static Entity resolveTarget(ServerPlayer player, @Nullable String selectorText) {
        if (selectorText == null) {
            return null;
        }
        try {
            StringReader reader = new StringReader(selectorText);
            EntitySelector selector = new EntitySelectorParser(reader, true).parse();
            if (reader.canRead()) {
                return null;
            }
            // 假玩家默认权限等级 0，而 @e 选择器要求等级 2：临时提权后再解析
            CommandSourceStack source = player.createCommandSourceStack().withPermission(2);
            return selector.findEntities(source).stream()
                    .filter(e -> e != player && e.isAlive() && !e.isRemoved())
                    .min(Comparator.comparingDouble(e -> e.distanceToSqr(player)))
                    .orElse(null);
        } catch (CommandSyntaxException e) {
            return null;
        }
    }

    @Nullable
    private static ItemEntity findNearestItem(ServerLevel level, ServerPlayer player, @Nullable String itemSpec, double radius) {
        AABB box = player.getBoundingBox().inflate(radius);
        List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, box,
                e -> e.isAlive() && !e.isRemoved() && matchesItem(e, itemSpec));
        return items.stream()
                .min(Comparator.comparingDouble(e -> e.distanceToSqr(player)))
                .orElse(null);
    }

    private static boolean matchesItem(ItemEntity entity, @Nullable String itemSpec) {
        if (itemSpec == null) {
            return true;
        }
        ItemStack stack = entity.getItem();
        if (stack.isEmpty()) {
            return false;
        }
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(itemSpec);
    }

    private static String describeItem(ItemEntity entity) {
        ItemStack stack = entity.getItem();
        String id = stack.isEmpty() ? "empty" : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        return stack.getCount() + "x " + id;
    }

    private static String fmt(@Nullable Vec3 v) {
        if (v == null) {
            return "?";
        }
        return String.format(Locale.ROOT, "%.2f %.2f %.2f", v.x, v.y, v.z);
    }

    private static String fmt1(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }
}
