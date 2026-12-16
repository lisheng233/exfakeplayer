package com.lisheng.exfakeplayer.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 离屏三视图渲染器：把指定实体（玩家）渲染到独立的 TextureTarget，
 * 输出正面/侧面/背面/顶视/等距 PNG。
 */
public final class ViewRenderer {

    private ViewRenderer() {
    }

    public static List<Path> renderViews(Entity entity, int size, List<String> views, Path outDir) throws IOException {
        Minecraft mc = Minecraft.getInstance();
        RenderSystem.assertOnRenderThread();
        Files.createDirectories(outDir);

        TextureTarget target = new TextureTarget(size, size, true, Minecraft.ON_OSX);
        List<Path> files = new ArrayList<>();

        // 固定皮肤纹理采样方式：避免 mipmap/线性过滤状态差异导致视觉对比抖动
        if (entity instanceof net.minecraft.client.player.AbstractClientPlayer skinPlayer) {
            try {
                mc.getTextureManager().bindForSetup(skinPlayer.getSkin().texture());
                RenderSystem.texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                RenderSystem.texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            } catch (Throwable ignored) {
            }
        }

        double bodyHeight = Math.max(1.0D, entity.getBbHeight());
        Vec3 base = entity.position();
        Vec3 center = base.add(0.0D, bodyHeight * 0.5D, 0.0D);
        float yaw = entity.getYRot();
        double yawRad = Math.toRadians(yaw);
        Vec3 forward = new Vec3(-Math.sin(yawRad), 0.0D, Math.cos(yawRad));
        Vec3 right = new Vec3(Math.cos(yawRad), 0.0D, -Math.sin(yawRad));
        double dist = Math.max(2.8D, bodyHeight * 1.7D);

        RenderSystem.backupProjectionMatrix();
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        try {
            for (String view : views) {
                Vec3 eye;
                Vec3 up = new Vec3(0.0D, 1.0D, 0.0D);
                switch (view) {
                    case "front" -> eye = center.add(forward.scale(dist));
                    case "back" -> eye = center.add(forward.scale(-dist));
                    case "left" -> eye = center.add(right.scale(dist));
                    case "right" -> eye = center.add(right.scale(-dist));
                    case "top" -> {
                        eye = center.add(0.0D, dist, 0.0001D);
                        up = forward.scale(-1.0D);
                    }
                    case "iso" -> eye = center.add(right.scale(dist * 0.65D)).add(0.0D, dist * 0.55D, 0.0D)
                            .add(forward.scale(dist * 0.65D));
                    default -> {
                        continue;
                    }
                }

                target.bindWrite(true);
                RenderSystem.clearColor(0.0F, 0.0F, 0.0F, 0.0F);
                RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
                RenderSystem.colorMask(true, true, true, true);
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                RenderSystem.depthMask(true);
                RenderSystem.enableCull();

                Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(35.0D), 1.0F, 0.05F, 100.0F);
                RenderSystem.setProjectionMatrix(projection, VertexSorting.DISTANCE_TO_ORIGIN);
                modelView.pushMatrix();
                Matrix4f viewMatrix = new Matrix4f().lookAt(
                        (float) eye.x, (float) eye.y, (float) eye.z,
                        (float) center.x, (float) center.y, (float) center.z,
                        (float) up.x, (float) up.y, (float) up.z);
                modelView.mul(viewMatrix);
                RenderSystem.applyModelViewMatrix();

                mc.gameRenderer.lightTexture().turnOnLightLayer();
                PoseStack poseStack = new PoseStack();
                MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
                mc.getEntityRenderDispatcher().render(entity,
                        entity.getX(), entity.getY(), entity.getZ(),
                        yaw, 1.0F, poseStack, buffers, LightTexture.FULL_BRIGHT);
                buffers.endBatch();
                mc.gameRenderer.lightTexture().turnOffLightLayer();

                modelView.popMatrix();
                RenderSystem.applyModelViewMatrix();

                NativeImage image = new NativeImage(size, size, false);
                try {
                    RenderSystem.bindTexture(target.getColorTextureId());
                    image.downloadTexture(0, false);
                    image.flipY();
                    Path file = outDir.resolve(view + ".png");
                    image.writeToFile(file);
                    files.add(file);
                } finally {
                    image.close();
                }
            }
        } finally {
            modelView.popMatrix();
            Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
            RenderSystem.restoreProjectionMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
            target.destroyBuffers();
        }
        return files;
    }
}
