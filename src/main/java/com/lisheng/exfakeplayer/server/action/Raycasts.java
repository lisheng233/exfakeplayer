package com.lisheng.exfakeplayer.server.action;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;
import java.util.Optional;

/**
 * 从玩家眼睛位置出发的准星射线检测，行为与客户端准星一致。
 */
public final class Raycasts {
    private Raycasts() {
    }

    @Nullable
    public static EntityHitResult pickEntity(Entity source, double reach) {
        Vec3 eye = source.getEyePosition(1.0F);
        Vec3 end = eye.add(source.getViewVector(1.0F).scale(reach));
        AABB search = new AABB(eye, end).inflate(1.0D);
        double best = reach * reach;
        EntityHitResult bestHit = null;
        for (Entity entity : source.level().getEntities(source, search)) {
            if (entity == source || !entity.isPickable() || entity.isSpectator()) {
                continue;
            }
            AABB box = entity.getBoundingBox().inflate(entity.getPickRadius());
            if (box.contains(eye)) {
                if (bestHit == null) {
                    bestHit = new EntityHitResult(entity, eye);
                    best = 0;
                }
                continue;
            }
            Optional<Vec3> clip = box.clip(eye, end);
            if (clip.isPresent()) {
                double dist = eye.distanceToSqr(clip.get());
                if (dist < best) {
                    best = dist;
                    bestHit = new EntityHitResult(entity, clip.get());
                }
            }
        }
        return bestHit;
    }

    public static BlockHitResult pickBlock(Entity source, double reach, boolean fluids) {
        Vec3 eye = source.getEyePosition(1.0F);
        Vec3 end = eye.add(source.getViewVector(1.0F).scale(reach));
        return source.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE,
                fluids ? ClipContext.Fluid.ANY : ClipContext.Fluid.NONE, source));
    }

    /**
     * 与客户端主准星一致：取最近的可交互目标（实体优先按距离比较）。
     */
    public static HitResult pick(Entity source, double reach, boolean fluids) {
        EntityHitResult entityHit = pickEntity(source, reach);
        BlockHitResult blockHit = pickBlock(source, reach, fluids);
        if (entityHit == null) {
            return blockHit;
        }
        if (blockHit.getType() == HitResult.Type.MISS) {
            return entityHit;
        }
        double entityDist = entityHit.getLocation().distanceToSqr(source.getEyePosition(1.0F));
        double blockDist = blockHit.getLocation().distanceToSqr(source.getEyePosition(1.0F));
        return entityDist <= blockDist ? entityHit : blockHit;
    }
}
