package com.lisheng.exfakeplayer.client;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 把客户端玩家模型（PlayerModel，含帽子/外套/袖子/裤腿层）导出为 OBJ+MTL+皮肤 PNG。
 * 直接读取模型 Cube 的顶点与 UV（与游戏内渲染完全一致的几何），可导入 Blender 等工具。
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

    private record NamedPart(String name, ModelPart part) {
    }

    private ObjExporter() {
    }

    public static ExportResult export(AbstractClientPlayer player, Path outDir) throws IOException {
        Minecraft mc = Minecraft.getInstance();
        RenderSystem.assertOnRenderThread();
        Files.createDirectories(outDir);

        EntityRenderer<?> renderer = mc.getEntityRenderDispatcher().getRenderer(player);
        if (!(renderer instanceof LivingEntityRenderer<?, ?> living) || !(living.getModel() instanceof PlayerModel<?> model)) {
            throw new IOException("no player model available for " + player.getGameProfile().getName());
        }

        SkinSize skin = exportSkin(player, outDir);
        Path objPath = outDir.resolve("model.obj");
        Path mtlPath = outDir.resolve("model.mtl");
        writeMtl(mtlPath);
        Path skinPath = outDir.resolve("skin.png");

        List<NamedPart> parts = new ArrayList<>();
        parts.add(new NamedPart("head", model.head));
        parts.add(new NamedPart("hat", model.hat));
        parts.add(new NamedPart("body", model.body));
        parts.add(new NamedPart("jacket", model.jacket));
        parts.add(new NamedPart("right_arm", model.rightArm));
        parts.add(new NamedPart("right_sleeve", model.rightSleeve));
        parts.add(new NamedPart("left_arm", model.leftArm));
        parts.add(new NamedPart("left_sleeve", model.leftSleeve));
        parts.add(new NamedPart("right_leg", model.rightLeg));
        parts.add(new NamedPart("right_pants", model.rightPants));
        parts.add(new NamedPart("left_leg", model.leftLeg));

        int[] counters = {0, 0, 0}; // vertices, faces, group counter
        PoseStack poseStack = new PoseStack();
        CaptureConsumer capture = new CaptureConsumer();

        try (BufferedWriter writer = Files.newBufferedWriter(objPath)) {
            writer.write("# Ex Fake Player model export for " + player.getGameProfile().getName() + "\n");
            writer.write("mtllib model.mtl\n");
            writer.write("usemtl skin\n");
            for (NamedPart namedPart : parts) {
                final String baseName = namedPart.name();
                namedPart.part().visit(poseStack, (pose, childName, cubeIndex, cube) -> {
                    String group = baseName + (childName.isEmpty() ? "" : childName.replace('/', '_'));
                    capture.begin();
                    cube.compile(pose, capture, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, -1);
                    try {
                        for (CaptureConsumer.Quad quad : capture.quads()) {
                            writer.write("g " + group + "_" + (counters[2]++) + "\n");
                            for (CaptureConsumer.Vert vert : quad.vertices()) {
                                double y = 1.5D - vert.y();
                                writer.write(String.format(Locale.ROOT, "v %.6f %.6f %.6f%n", vert.x(), y, vert.z()));
                            }
                            for (CaptureConsumer.Vert vert : quad.vertices()) {
                                float u = vert.u() / skin.width();
                                float v = 1.0F - vert.v() / skin.height();
                                writer.write(String.format(Locale.ROOT, "vt %.6f %.6f%n", u, v));
                            }
                            int base = counters[0] + 1;
                            writer.write(String.format(Locale.ROOT, "f %d/%d %d/%d %d/%d %d/%d%n",
                                    base, base, base + 1, base + 1, base + 2, base + 2, base + 3, base + 3));
                            counters[0] += 4;
                            counters[1]++;
                        }
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                });
            }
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

    private static SkinSize exportSkin(AbstractClientPlayer player, Path outDir) {
        Minecraft mc = Minecraft.getInstance();
        ResourceLocation location;
        try {
            location = player.getSkin().texture();
        } catch (Throwable t) {
            return fallbackSkin(outDir);
        }
        try {
            mc.getTextureManager().bindForSetup(location);
            AbstractTexture texture = mc.getTextureManager().getTexture(location);
            int id = texture.getId();
            if (id > 0) {
                RenderSystem.bindTexture(id);
                int width = GlStateManager._getTexLevelParameter(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
                int height = GlStateManager._getTexLevelParameter(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
                if (width > 0 && height > 0) {
                    NativeImage image = new NativeImage(width, height, false);
                    try {
                        image.downloadTexture(0, false);
                        image.writeToFile(outDir.resolve("skin.png"));
                    } finally {
                        image.close();
                    }
                    return new SkinSize(width, height);
                }
            }
        } catch (Throwable ignored) {
            // fall through to fallback
        }
        return fallbackSkin(outDir);
    }

    private static SkinSize fallbackSkin(Path outDir) {
        try {
            NativeImage image = new NativeImage(64, 64, false);
            try {
                for (int x = 0; x < 64; x++) {
                    for (int y = 0; y < 64; y++) {
                        image.setPixelRGBA(x, y, -1);
                    }
                }
                image.writeToFile(outDir.resolve("skin.png"));
            } finally {
                image.close();
            }
        } catch (Throwable ignored) {
        }
        return new SkinSize(64, 64);
    }

    /**
     * 捕获 Cube.compile 输出的顶点/UV，按四边形分组。
     */
    private static final class CaptureConsumer implements VertexConsumer {

        record Vert(double x, double y, double z, float u, float v) {
        }

        record Quad(Vert[] vertices) {
        }

        private final List<Quad> quads = new ArrayList<>();
        private Vert[] current = new Vert[4];
        private int index;
        private double px;
        private double py;
        private double pz;
        private float pu;
        private float pv;
        private boolean pending;

        void begin() {
            this.pending = false;
            this.quads.clear();
            this.current = new Vert[4];
            this.index = 0;
        }

        List<Quad> quads() {
            this.commit();
            return this.quads;
        }

        private void commit() {
            if (!this.pending) {
                return;
            }
            this.pending = false;
            this.current[this.index++] = new Vert(this.px, this.py, this.pz, this.pu, this.pv);
            if (this.index == 4) {
                this.quads.add(new Quad(this.current));
                this.current = new Vert[4];
                this.index = 0;
            }
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            this.commit();
            this.px = x;
            this.py = y;
            this.pz = z;
            this.pu = 0.0F;
            this.pv = 0.0F;
            this.pending = true;
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            this.pu = u;
            this.pv = v;
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            return this;
        }
    }
}
