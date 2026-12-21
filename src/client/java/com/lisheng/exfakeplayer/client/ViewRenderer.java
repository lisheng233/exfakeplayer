package com.lisheng.exfakeplayer.client;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Quaternionf;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * 离屏三视图渲染器（Minecraft 26.3 SubmitNodeCollector / framegraph 管线）：
 * 把指定实体（玩家）渲染到独立纹理，输出正面/侧面/背面/顶视/等距 PNG。
 *
 * <p>26.3 流程：{@code EntityRenderDispatcher#extractEntity} 提取 {@code EntityRenderState}
 * → {@code EntityRenderDispatcher#submit} 提交到 {@code SubmitNodeStorage}
 * → {@code FeatureRenderDispatcher#prepareFrame} + {@code renderAllFeatures} 在自定义 {@code RenderPass} 中绘制
 * → {@code CommandEncoder#copyTextureToBuffer} 异步回读像素（回调在主线程 {@code executePendingTasks} 中执行）
 * → {@code NativeImage} 写 PNG。因此完成回调是异步的。</p>
 */
public final class ViewRenderer {

    /** 异步完成回调：files 为已写出的 PNG（按视图顺序），error 非空表示失败。 */
    @FunctionalInterface
    public interface RenderCallback {
        void done(List<Path> files, @Nullable Throwable error);
    }

    private static final float FOV_DEGREES = 35.0F;
    private static final float Z_NEAR = 0.05F;
    private static final float Z_FAR = 100.0F;

    private static final Projection PROJECTION = new Projection();
    private static @Nullable ProjectionMatrixBuffer projectionBuffer;

    private ViewRenderer() {
    }

    /** 惰性创建（必须在渲染线程 / GpuDevice 初始化之后）。 */
    private static ProjectionMatrixBuffer projectionBuffer() {
        if (projectionBuffer == null) {
            projectionBuffer = new ProjectionMatrixBuffer("efp offscreen views");
        }
        return projectionBuffer;
    }

    /**
     * 渲染多个视图。必须在客户端主线程（渲染线程）调用；回调同样在渲染线程上异步触发。
     */
    public static void renderViews(Entity entity, int size, List<String> views, Path outDir, RenderCallback callback) {
        Minecraft mc = Minecraft.getInstance();
        if (!RenderSystem.isOnRenderThread()) {
            mc.execute(() -> renderViews(entity, size, views, outDir, callback));
            return;
        }
        try {
            Files.createDirectories(outDir);
        } catch (IOException e) {
            callback.done(List.of(), e);
            return;
        }

        double bodyHeight = Math.max(1.0D, entity.getBbHeight());
        Vec3 base = entity.position();
        Vec3 center = base.add(0.0D, bodyHeight * 0.5D, 0.0D);
        float yaw = entity.getYRot();
        double yawRad = Math.toRadians(yaw);
        Vec3 forward = new Vec3(-Math.sin(yawRad), 0.0D, Math.cos(yawRad));
        Vec3 right = new Vec3(Math.cos(yawRad), 0.0D, -Math.sin(yawRad));
        double dist = Math.max(2.8D, bodyHeight * 1.7D);

        List<String> validViews = new ArrayList<>();
        List<Vec3> eyePoints = new ArrayList<>();
        List<Vec3> upVectors = new ArrayList<>();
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
            validViews.add(view);
            eyePoints.add(eye);
            upVectors.add(up);
        }
        if (validViews.isEmpty()) {
            callback.done(List.of(), null);
            return;
        }

        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        EntityRenderState state;
        try {
            state = dispatcher.extractEntity(entity, 1.0F);
            // 26.3 的光照随位置计算；离屏导出固定为全亮（与 1.21.1 版传入 FULL_BRIGHT 的行为一致，保证基线稳定）
            state.lightCoords = LightCoordsUtil.FULL_BRIGHT;
        } catch (Throwable t) {
            callback.done(List.of(), t);
            return;
        }

        GpuDevice device = RenderSystem.getDevice();
        RenderSystem.assertOnRenderThread();
        RenderSystem.backupProjectionMatrix();
        Matrix4fStack modelViewStack = RenderSystem.getModelViewStack();
        modelViewStack.pushMatrix();
        GpuBufferSlice previousLights = RenderSystem.getShaderLights();
        GpuBufferSlice previousFog = RenderSystem.getShaderFog();

        Batch batch = new Batch(callback);
        try {
            mc.gameRenderer.lighting().setupFor(Lighting.Entry.ENTITY_IN_UI);
            RenderSystem.disableScissorForRenderTypeDraws();
            PROJECTION.setupPerspective(Z_NEAR, Z_FAR, FOV_DEGREES, size, size);
            RenderSystem.setProjectionMatrix(projectionBuffer().getBuffer(PROJECTION), ProjectionType.PERSPECTIVE);

            FeatureRenderDispatcher featureDispatcher = mc.gameRenderer.featureRenderDispatcher();

            for (int i = 0; i < validViews.size(); i++) {
                String view = validViews.get(i);
                Vec3 eye = eyePoints.get(i);
                Vec3 up = upVectors.get(i);
                Vec3 dir = center.subtract(eye).normalize();

                // 与 LevelRenderer 一致：modelView 只放相机旋转（viewRotationMatrix），平移由提交时的相机相对坐标承担
                Matrix4f viewRotation = new Matrix4f().lookAt(0.0F, 0.0F, 0.0F,
                        (float) dir.x, (float) dir.y, (float) dir.z,
                        (float) up.x, (float) up.y, (float) up.z);
                modelViewStack.identity().mul(viewRotation);

                CameraRenderState camera = new CameraRenderState();
                camera.pos = eye;
                camera.initialized = true;
                camera.isFirstPerson = false;
                camera.viewRotationMatrix = new Matrix4f(viewRotation);
                camera.orientation = viewRotation.getNormalizedRotation(new Quaternionf()).conjugate();
                camera.depthFar = Z_FAR;

                SubmitNodeStorage storage = new SubmitNodeStorage();
                PoseStack poseStack = new PoseStack();
                dispatcher.submit(state, camera,
                        state.x - eye.x, state.y - eye.y, state.z - eye.z,
                        poseStack, storage);

                TextureTarget target = new TextureTarget("efp view " + view, size, size,
                        GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
                device.createCommandEncoder().clearColorAndDepthTextures(
                        target.getColorTexture(), new Vector4f(0.0F, 0.0F, 0.0F, 0.0F),
                        target.getDepthTexture(), 0.0D);

                try (FeatureRenderDispatcher.PreparedFrame frame = featureDispatcher.prepareFrame(storage)) {
                    if (!frame.isEmpty()) {
                        try (RenderPass pass = device.createCommandEncoder().createRenderPass(
                                () -> "efp view " + view,
                                target.getColorTextureView(), Optional.empty(),
                                target.getDepthTextureView(), OptionalDouble.empty())) {
                            RenderSystem.bindDefaultUniforms(pass);
                            FeatureRenderDispatcher.renderAllFeatures(pass, frame);
                        }
                    }
                }

                Path file = outDir.resolve(view + ".png");
                enqueueReadback(device, target, size, file, batch);
            }
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.error("[efp] offscreen render setup failed", t);
            batch.fail(t);
        } finally {
            RenderSystem.setShaderLights(previousLights);
            RenderSystem.setShaderFog(previousFog);
            modelViewStack.popMatrix();
            RenderSystem.restoreProjectionMatrix();
            RenderSystem.disableScissorForRenderTypeDraws();
            // 若一帧都没有成功入队（或入队前的准备阶段失败），立即以失败收尾
            batch.releaseIfIdle();
        }
    }

    /** 单视图便捷入口：渲染一个视图并回传该视图 PNG（或空列表表示未知视图）。 */
    public static void renderSingleView(Entity entity, int size, String view, Path outDir, RenderCallback callback) {
        renderViews(entity, size, List.of(view), outDir, callback);
    }

    /**
     * 把离屏纹理异步回读到 NativeImage 并写出 PNG。回读完成回调由
     * {@code RenderSystem.executePendingTasks()} 在主线程调用，此时再释放纹理与缓冲区。
     */
    private static void enqueueReadback(GpuDevice device, TextureTarget target, int size, Path file, Batch batch) {
        GpuTexture colorTexture = target.getColorTexture();
        int blockSize = colorTexture.getFormat().blockSize();
        GpuBuffer buffer = device.createBuffer(() -> "efp view readback", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST,
                (long) size * size * blockSize);
        batch.queued();
        try {
            device.createCommandEncoder().copyTextureToBuffer(colorTexture, buffer, 0L, () -> {
                Path written = null;
                Throwable failure = null;
                try (GpuBufferSlice.MappedView read = buffer.map(true, false)) {
                    NativeImage image = new NativeImage(size, size, false);
                    try {
                        for (int y = 0; y < size; y++) {
                            for (int x = 0; x < size; x++) {
                                int argb = read.data().getInt((x + y * size) * blockSize);
                                image.setPixelABGR(x, size - y - 1, argb);
                            }
                        }
                        image.writeToFile(file);
                        written = file;
                    } finally {
                        image.close();
                    }
                } catch (Throwable t) {
                    failure = t;
                } finally {
                    buffer.close();
                    target.destroyBuffers();
                }
                batch.finished(written, failure);
            }, 0);
        } catch (Throwable t) {
            buffer.close();
            target.destroyBuffers();
            batch.finished(null, t);
        }
    }

    /** 多视图批次状态：统计未完成回读数量，全部完成后触发一次回调。 */
    private static final class Batch {
        private final List<Path> files = new ArrayList<>();
        private final RenderCallback callback;
        private int pending;
        private @Nullable Throwable error;
        private boolean released;

        private Batch(RenderCallback callback) {
            this.callback = callback;
        }

        synchronized void queued() {
            this.pending++;
        }

        synchronized void fail(Throwable t) {
            if (this.error == null) {
                this.error = t;
            }
        }

        synchronized void finished(@Nullable Path file, @Nullable Throwable failure) {
            if (failure != null && this.error == null) {
                this.error = failure;
            }
            if (file != null) {
                this.files.add(file);
            }
            this.pending--;
            if (this.pending <= 0) {
                release();
            }
        }

        synchronized void releaseIfIdle() {
            if (this.pending == 0) {
                release();
            }
        }

        synchronized void release() {
            if (this.released) {
                return;
            }
            this.released = true;
            Throwable failure = this.error;
            if (failure != null) {
                ExFakePlayerMod.LOGGER.warn("[efp] offscreen render failed: {}", failure.toString());
                this.callback.done(List.of(), failure);
            } else {
                this.callback.done(List.copyOf(this.files), null);
            }
        }
    }
}
