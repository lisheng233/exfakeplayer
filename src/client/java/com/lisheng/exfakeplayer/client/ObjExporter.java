package com.lisheng.exfakeplayer.client;

import com.google.gson.JsonObject;
import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.ReloadableTexture;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.resources.Identifier;
import org.joml.Vector3f;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 把客户端玩家模型（PlayerModel，含帽子/外套/袖子/裤腿层）导出为 OBJ+MTL+皮肤 PNG。
 *
 * <p>26.3 适配：渲染已改为先把 {@code EntityRenderState} 提取为 {@code SubmitNodeStorage} 提交，
 * 但模型几何仍然是 {@code ModelPart.Cube} 中的静态多边形（{@code Cube.polygons}，顶点坐标 1/16 方块单位、
 * UV 已归一化到 0..1）。这里直接遍历 {@code model.root().visit(...)}，对每个多边形做部位姿态变换后写 OBJ，
 * 与游戏内渲染完全一致的几何，可导入 Blender 等工具。</p>
 */
public final class ObjExporter {

    public record ExportResult(Path obj, Path mtl, Path skin, int vertices, int faces, int textureWidth, int textureHeight) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("obj", obj.toString());
            json.addProperty("mtl", mtl.toString());
            json.addProperty("skin", skin.toString());
            json.addProperty("vertices", vertices);
            json.addProperty("faces", faces);
            json.addProperty("textureWidth", textureWidth);
            json.addProperty("textureHeight", textureHeight);
            return json;
        }
    }

    private ObjExporter() {
    }

    public static ExportResult export(AbstractClientPlayer player, Path outDir) throws IOException {
        Minecraft mc = Minecraft.getInstance();
        RenderSystem.assertOnRenderThread();
        Files.createDirectories(outDir);

        EntityRenderer<?, ?> renderer = mc.getEntityRenderDispatcher().getRenderer(player);
        if (!(renderer instanceof LivingEntityRenderer<?, ?, ?> living)
                || !(living.getModel() instanceof PlayerModel model)) {
            throw new IOException("no player model available for " + player.getGameProfile().name());
        }

        SkinSize skin = exportSkin(player, outDir);
        Path objPath = outDir.resolve("model.obj");
        Path mtlPath = outDir.resolve("model.mtl");
        writeMtl(mtlPath);
        Path skinPath = outDir.resolve("skin.png");

        int[] counters = {0, 0, 0}; // vertices, faces, group counter
        StringBuilder out = new StringBuilder(1 << 20);
        out.append("# Ex Fake Player model export for ").append(player.getGameProfile().name()).append('\n');
        out.append("mtllib model.mtl\n");
        out.append("usemtl skin\n");

        Vector3f scratch = new Vector3f();
        PoseStack poseStack = new PoseStack();
        model.root().visit(poseStack, (pose, partPath, cubeIndex, cube) -> {
            String group = partPath.isEmpty() ? "root" : partPath.substring(1).replace('/', '_');
            for (ModelPart.Polygon polygon : cube.polygons) {
                ModelPart.Vertex[] vertices = polygon.vertices();
                if (vertices.length == 0) {
                    continue;
                }
                out.append("g ").append(group).append('_').append(counters[2]++).append('\n');
                for (ModelPart.Vertex vertex : vertices) {
                    Vector3f pos = pose.pose().transformPosition(
                            vertex.worldX(), vertex.worldY(), vertex.worldZ(), scratch);
                    double y = 1.5D - pos.y();
                    out.append(String.format(Locale.ROOT, "v %.6f %.6f %.6f%n", pos.x(), y, pos.z()));
                }
                for (ModelPart.Vertex vertex : vertices) {
                    float u = vertex.u();
                    float v = 1.0F - vertex.v();
                    out.append(String.format(Locale.ROOT, "vt %.6f %.6f%n", u, v));
                }
                int base = counters[0] + 1;
                out.append("f");
                for (int i = 0; i < vertices.length; i++) {
                    out.append(String.format(Locale.ROOT, " %d/%d", base + i, base + i));
                }
                out.append('\n');
                counters[0] += vertices.length;
                counters[1]++;
            }
        });

        try (BufferedWriter writer = Files.newBufferedWriter(objPath)) {
            writer.write(out.toString());
        }
        return new ExportResult(objPath, mtlPath, skinPath, counters[0], counters[1], skin.width(), skin.height());
    }

    private static void writeMtl(Path mtlPath) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(mtlPath)) {
            writer.write("newmtl skin\n");
            writer.write("Ka 1.000000 1.000000 1.000000\n");
            writer.write("Kd 1.000000 1.000000 1.000000\n");
            writer.write("Ks 0.000000 0.000000 0.000000\n");
            writer.write("d 1.000000\n");
            writer.write("illum 1\n");
            writer.write("map_Kd skin.png\n");
        }
    }

    private record SkinSize(int width, int height) {
    }

    /**
     * 导出皮肤 PNG：玩家皮肤纹理在 26.3 中由 {@code TextureManager} 管理——
     * 下载/自定义皮肤是 {@link DynamicTexture}（直接持有 NativeImage 像素）；
     * 原版默认皮肤是 {@link ReloadableTexture}（按资源 ID 从资源包读取原始 PNG）。
     * 两者都失败时退回 64x64 纯白占位图。
     */
    private static SkinSize exportSkin(AbstractClientPlayer player, Path outDir) {
        Minecraft mc = Minecraft.getInstance();
        Path skinPath = outDir.resolve("skin.png");
        Identifier location;
        try {
            location = player.getSkin().body().texturePath();
        } catch (Throwable t) {
            return fallbackSkin(skinPath);
        }
        try {
            AbstractTexture texture = mc.getTextureManager().getTexture(location);
            if (texture instanceof DynamicTexture dynamic) {
                NativeImage pixels = dynamic.getPixels();
                if (pixels != null && !pixels.isClosed()) {
                    pixels.writeToFile(skinPath);
                    return new SkinSize(pixels.getWidth(), pixels.getHeight());
                }
            } else if (texture instanceof ReloadableTexture reloadable) {
                try (TextureContents contents = reloadable.loadContents(mc.getResourceManager())) {
                    NativeImage image = contents.image();
                    image.writeToFile(skinPath);
                    return new SkinSize(image.getWidth(), image.getHeight());
                }
            } else {
                try (TextureContents contents = TextureContents.load(mc.getResourceManager(), location)) {
                    NativeImage image = contents.image();
                    image.writeToFile(skinPath);
                    return new SkinSize(image.getWidth(), image.getHeight());
                }
            }
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.warn("[efp] skin export fallback for {} ({}): {}",
                    player.getGameProfile().name(), location, t.toString());
        }
        return fallbackSkin(skinPath);
    }

    private static SkinSize fallbackSkin(Path skinPath) {
        try {
            NativeImage image = new NativeImage(64, 64, false);
            try {
                for (int x = 0; x < 64; x++) {
                    for (int y = 0; y < 64; y++) {
                        image.setPixelABGR(x, y, -1);
                    }
                }
                image.writeToFile(skinPath);
            } finally {
                image.close();
            }
        } catch (Throwable ignored) {
        }
        return new SkinSize(64, 64);
    }
}
