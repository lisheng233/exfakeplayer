package com.lisheng.exfakeplayer.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.entity.RenderPlayer;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 1.12.2 OBJ 导出：读取玩家模型（ModelPlayer）各部件 ModelBox 的静态几何 + 皮肤贴图。
 */
public final class ObjExporter {

    public static final class ExportResult {
        public final Path obj, mtl, skin;
        public final int vertices, faces, textureWidth, textureHeight;

        ExportResult(Path obj, Path mtl, Path skin, int vertices, int faces, int tw, int th) {
            this.obj = obj; this.mtl = mtl; this.skin = skin; this.vertices = vertices; this.faces = faces;
            this.textureWidth = tw; this.textureHeight = th;
        }
    }

    private ObjExporter() {
    }

    private static final class Part {
        final String name;
        final ModelRenderer renderer;
        Part(String name, ModelRenderer renderer) { this.name = name; this.renderer = renderer; }
    }

    public static ExportResult export(EntityPlayer player, Path outDir) throws IOException {
        Minecraft mc = Minecraft.getMinecraft();
        Files.createDirectories(outDir);
        RenderManager rm = mc.getRenderManager();
        Render<?> render = rm.getEntityRenderObject(player);
        if (!(render instanceof RenderPlayer)) {
            throw new IOException("no player renderer available for " + player.getName());
        }
        ModelBase mainModel = ((RenderPlayer) render).getMainModel();
        if (!(mainModel instanceof net.minecraft.client.model.ModelPlayer)) {
            throw new IOException("main model is not ModelPlayer");
        }
        net.minecraft.client.model.ModelPlayer model = (net.minecraft.client.model.ModelPlayer) mainModel;
        List<Part> parts = new ArrayList<Part>();
        parts.add(new Part("head", model.bipedHead));
        parts.add(new Part("hat", model.bipedHeadwear));
        parts.add(new Part("body", model.bipedBody));
        parts.add(new Part("jacket", model.bipedBodyWear));
        parts.add(new Part("right_arm", model.bipedRightArm));
        parts.add(new Part("right_sleeve", model.bipedRightArmwear));
        parts.add(new Part("left_arm", model.bipedLeftArm));
        parts.add(new Part("left_sleeve", model.bipedLeftArmwear));
        parts.add(new Part("right_leg", model.bipedRightLeg));
        parts.add(new Part("right_pants", model.bipedRightLegwear));
        parts.add(new Part("left_leg", model.bipedLeftLeg));
        parts.add(new Part("left_pants", model.bipedLeftLegwear));

        SkinSize skin = exportSkin(player, outDir);
        Path objPath = outDir.resolve("model.obj");
        Path mtlPath = outDir.resolve("model.mtl");
        writeMtl(mtlPath);
        int vertices = 0, faces = 0;
        int groupCounter = 0;
        try (BufferedWriter writer = Files.newBufferedWriter(objPath)) {
            writer.write("# Ex Fake Player model export for " + player.getName() + "\n");
            writer.write("mtllib model.mtl\n");
            writer.write("usemtl skin\n");
            for (Part part : parts) {
                ModelRenderer renderer = part.renderer;
                if (renderer == null || renderer.cubeList == null) {
                    continue;
                }
                float ox = renderer.rotationPointX + (renderer.showModel ? 0.0F : 0.0F);
                float oy = renderer.rotationPointY;
                float oz = renderer.rotationPointZ;
                for (ModelBox box : renderer.cubeList) {
                    TexturedQuad[] quads = null;
                    try {
                        java.lang.reflect.Field qf = ModelBox.class.getDeclaredField("quadList");
                        qf.setAccessible(true);
                        quads = (TexturedQuad[]) qf.get(box);
                    } catch (Throwable ignored) {
                    }
                    if (quads == null) {
                        continue;
                    }
                    for (TexturedQuad quad : quads) {
                        PositionTextureVertex[] verts = quad.vertexPositions;
                        if (verts == null || verts.length < 4) {
                            continue;
                        }
                        writer.write("g " + part.name + "_" + (groupCounter++) + "\n");
                        for (PositionTextureVertex v : verts) {
                            double x = v.vector3D.x;
                            double y = v.vector3D.y;
                            double z = v.vector3D.z;
                            // 1.12.2 ModelRenderer 坐标 y 向下；转为 OBJ 的 y 向上并整体平移
                            double outY = 1.5D - (y + oy) - (1.5D - oy) + (1.5D - y);
                            writer.write(String.format(Locale.ROOT, "v %.6f %.6f %.6f%n", x + ox, 1.5D - (y + oy), z + oz));
                        }
                        for (PositionTextureVertex v : verts) {
                            float u = v.texturePositionX / (float) skin.width;
                            float t = 1.0F - v.texturePositionY / (float) skin.height;
                            writer.write(String.format(Locale.ROOT, "vt %.6f %.6f%n", u, t));
                        }
                        int base = vertices + 1;
                        writer.write(String.format(Locale.ROOT, "f %d/%d %d/%d %d/%d %d/%d%n",
                                base, base, base + 1, base + 1, base + 2, base + 2, base + 3, base + 3));
                        vertices += 4;
                        faces++;
                    }
                }
            }
        }
        return new ExportResult(objPath, mtlPath, outDir.resolve("skin.png"), vertices, faces, skin.width, skin.height);
    }

    private static void writeMtl(Path mtlPath) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(mtlPath)) {
            writer.write("newmtl skin\nKa 1 1 1\nKd 1 1 1\nKs 0 0 0\nd 1\nillum 1\nmap_Kd skin.png\n");
        }
    }

    private static final class SkinSize {
        final int width, height;
        SkinSize(int width, int height) { this.width = width; this.height = height; }
    }

    private static SkinSize exportSkin(EntityPlayer player, Path outDir) {
        try {
            ResourceLocation location = player instanceof net.minecraft.client.entity.AbstractClientPlayer ? ((net.minecraft.client.entity.AbstractClientPlayer) player).getLocationSkin() : null;
            if (location == null) return fallbackSkin(outDir);
            Minecraft mc = Minecraft.getMinecraft();
            mc.getTextureManager().bindTexture(location);
            int id = mc.getTextureManager().getTexture(location).getGlTextureId();
            if (id > 0) {
                GlStateManager.bindTexture(id);
                int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
                int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
                if (width > 0 && height > 0) {
                    java.nio.ByteBuffer buffer = org.lwjgl.BufferUtils.createByteBuffer(width * height * 4);
                    GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buffer);
                    java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                    for (int y = 0; y < height; y++) {
                        for (int x = 0; x < width; x++) {
                            int i = (y * width + x) * 4;
                            int r = buffer.get(i) & 0xFF;
                            int g = buffer.get(i + 1) & 0xFF;
                            int b = buffer.get(i + 2) & 0xFF;
                            int a = buffer.get(i + 3) & 0xFF;
                            image.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
                        }
                    }
                    javax.imageio.ImageIO.write(image, "PNG", outDir.resolve("skin.png").toFile());
                    return new SkinSize(width, height);
                }
            }
        } catch (Throwable ignored) {
        }
        return fallbackSkin(outDir);
    }

    private static SkinSize fallbackSkin(Path outDir) {
        try {
            java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            for (int x = 0; x < 64; x++) {
                for (int y = 0; y < 64; y++) {
                    image.setRGB(x, y, 0xFFFFFFFF);
                }
            }
            javax.imageio.ImageIO.write(image, "PNG", outDir.resolve("skin.png").toFile());
        } catch (Throwable ignored) {
        }
        return new SkinSize(64, 64);
    }
}
