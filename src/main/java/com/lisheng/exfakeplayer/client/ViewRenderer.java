package com.lisheng.exfakeplayer.client;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.util.glu.GLU;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 1.12.2 离屏渲染器：用 Framebuffer 把实体渲染到离屏缓冲，读回像素输出 PNG。 */
public final class ViewRenderer {

    private ViewRenderer() {
    }

    public static List<Path> renderViews(Entity entity, int size, List<String> views, Path outDir) throws IOException {
        Minecraft mc = Minecraft.getMinecraft();
        Files.createDirectories(outDir);
        List<Path> files = new ArrayList<Path>();

        double bodyHeight = Math.max(1.0D, entity.height);
        Vec3d center = new Vec3d(entity.posX, entity.posY + bodyHeight * 0.5D, entity.posZ);
        float yaw = entity.rotationYaw;
        double yawRad = Math.toRadians(yaw);
        Vec3d forward = new Vec3d(-Math.sin(yawRad), 0.0D, Math.cos(yawRad));
        Vec3d right = new Vec3d(Math.cos(yawRad), 0.0D, -Math.sin(yawRad));
        double dist = Math.max(2.8D, bodyHeight * 1.7D);

        int fbId = GL30.glGenFramebuffers();
        int texId = GL11.glGenTextures();
        int depthId = GL30.glGenRenderbuffers();

        try {
            java.nio.IntBuffer prevFbBuf = BufferUtils.createIntBuffer(16);
            GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING, prevFbBuf);
            int prevFb = prevFbBuf.get(0);
            java.nio.IntBuffer prevViewport = BufferUtils.createIntBuffer(16);
            GL11.glGetInteger(GL11.GL_VIEWPORT, prevViewport);
            // --- setup texture ---
            GlStateManager.bindTexture(texId);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, 0x8058, size, size, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_CLAMP);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_CLAMP);
            // --- setup framebuffer ---
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbId);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texId, 0);
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, depthId);
            GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, 0x81A6, size, size);
            GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, depthId);

            for (String view : views) {
                Vec3d eye;
                Vec3d up = new Vec3d(0.0D, 1.0D, 0.0D);
                if (view.equals("front")) eye = center.add(forward.scale(dist));
                else if (view.equals("back")) eye = center.add(forward.scale(-dist));
                else if (view.equals("left")) eye = center.add(right.scale(dist));
                else if (view.equals("right")) eye = center.add(right.scale(-dist));
                else if (view.equals("top")) {
                    eye = center.add(new Vec3d(0.0D, dist, 0.0001D));
                    up = forward.scale(-1.0D);
                } else if (view.equals("iso")) {
                    eye = center.add(right.scale(dist * 0.65D)).add(new Vec3d(0.0D, dist * 0.55D, 0.0D)).add(forward.scale(dist * 0.65D));
                } else {
                    continue;
                }
                GL11.glViewport(0, 0, size, size);
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
                GL11.glScissor(0, 0, size, size);
                GlStateManager.clearColor(0.0F, 0.0F, 0.0F, 0.0F);
                GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GlStateManager.enableDepth();
                GlStateManager.depthFunc(GL11.GL_LEQUAL);
                GlStateManager.depthMask(true);
                GlStateManager.enableCull();

                GlStateManager.matrixMode(GL11.GL_PROJECTION);
                GlStateManager.loadIdentity();
                GLU.gluPerspective(35.0F, 1.0F, 0.05F, 100.0F);
                GlStateManager.matrixMode(GL11.GL_MODELVIEW);
                GlStateManager.loadIdentity();
                Vec3d rel = eye.subtract(center);
                GLU.gluLookAt((float) rel.x, (float) rel.y, (float) rel.z,
                        0.0F, 0.0F, 0.0F,
                        (float) up.x, (float) up.y, (float) up.z);

                mc.entityRenderer.enableLightmap();
                RenderHelper.enableStandardItemLighting();
                mc.getRenderManager().setRenderPosition(0.0D, 0.0D, 0.0D);
                mc.getRenderManager().renderEntity(entity, entity.posX, entity.posY, entity.posZ, yaw, 1.0F, false);
                mc.getRenderManager().setRenderPosition(0.0D, 0.0D, 0.0D);
                RenderHelper.disableStandardItemLighting();
                mc.entityRenderer.disableLightmap();

                ByteBuffer buf = BufferUtils.createByteBuffer(size * size * 4);
                GL11.glReadPixels(0, 0, size, size, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
                BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
                for (int y = 0; y < size; y++) {
                    for (int x = 0; x < size; x++) {
                        int i = (y * size + x) * 4;
                        int r = buf.get(i) & 0xFF;
                        int g = buf.get(i + 1) & 0xFF;
                        int b = buf.get(i + 2) & 0xFF;
                        int a = buf.get(i + 3) & 0xFF;
                        image.setRGB(x, size - 1 - y, (a << 24) | (r << 16) | (g << 8) | b);
                    }
                }
                Path file = outDir.resolve(view + ".png");
                ImageIO.write(image, "PNG", file.toFile());
                files.add(file);
            }
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFb);
            GL11.glViewport(prevViewport.get(0), prevViewport.get(1), prevViewport.get(2), prevViewport.get(3));
        } finally {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GL30.glDeleteRenderbuffers(depthId);
            GL30.glDeleteFramebuffers(fbId);
            GL11.glDeleteTextures(texId);
            GlStateManager.enableDepth();
            GlStateManager.enableCull();
        }
        return files;
    }
}
