package com.lisheng.exfakeplayer.client;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.network.ExFakePlayerNetwork;
import com.lisheng.exfakeplayer.util.ExFileUtils;
import com.lisheng.exfakeplayer.util.TextUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;

/**
 * 视觉回归：离屏渲染单视图并与基线 PNG 对比，输出差异比例；无基线时自动记录。
 * 渲染与回读为异步（26.3 的像素回读在 {@code RenderSystem.executePendingTasks()} 回调中完成），
 * 对比与结果回传在该回调（客户端主线程）中执行。
 */
final class CompareRenderer {

    private CompareRenderer() {
    }

    static void run(String playerName, int size, String view, String baseline, int requestId) {
        Minecraft mc = Minecraft.getInstance();
        AbstractClientPlayer target = ClientSetup.resolvePlayer(playerName);
        if (target == null) {
            send(requestId, false, "player not found on client: " + playerName,
                    0.0D, "", "", "", false);
            return;
        }
        ExFakePlayerMod.LOGGER.info("[efp] compare target {} uuid={} skin={} class={} inLevel={}",
                playerName, target.getUUID(), target.getSkin().body().texturePath(),
                target.getClass().getSimpleName(), target.level() == mc.level);
        String safeBaseline = TextUtil.safeFileName(baseline);
        if (safeBaseline.isBlank()) {
            send(requestId, false, "invalid baseline name: " + baseline, 0.0D, "", "", "", false);
            return;
        }
        Path base = Path.of(mc.gameDirectory.getAbsolutePath(), "exfakeplayer");
        Path outDir = base.resolve("renders")
                .resolve(TextUtil.safeFileName(playerName) + "_" + TextUtil.timestamp() + "_compare");
        Path baselineDir = base.resolve("baselines").resolve(safeBaseline);
        Path baselinePath = baselineDir.resolve(view + ".png");
        try {
            ExFileUtils.ensureDir(outDir);
        } catch (Throwable t) {
            ExFakePlayerMod.LOGGER.error("Compare job failed for {}", playerName, t);
            send(requestId, false, "compare failed: " + t, 0.0D, "", "", "", false);
            return;
        }
        ViewRenderer.renderSingleView(target, size, view, outDir, (rendered, error) -> {
            if (error != null) {
                ExFakePlayerMod.LOGGER.error("Compare job failed for {}", playerName, error);
                send(requestId, false, "compare failed: " + error, 0.0D, "", "", "", false);
                return;
            }
            if (rendered.isEmpty()) {
                send(requestId, false, "unknown view: " + view, 0.0D, "", "", "", false);
                return;
            }
            try {
                compare(playerName, view, baseline, baselinePath, baselineDir, outDir, rendered.get(0), requestId);
            } catch (Throwable t) {
                ExFakePlayerMod.LOGGER.error("Compare job failed for {}", playerName, t);
                send(requestId, false, "compare failed: " + t, 0.0D, "", "", "", false);
            }
        });
    }

    private static void compare(String playerName, String view, String baseline, Path baselinePath,
                                Path baselineDir, Path outDir, Path renderedFile, int requestId) throws Exception {
        Path actual = outDir.resolve("actual.png");
        Files.move(renderedFile, actual, StandardCopyOption.REPLACE_EXISTING);

        if (!Files.isRegularFile(baselinePath)) {
            ExFileUtils.ensureDir(baselineDir);
            Files.copy(actual, baselinePath, StandardCopyOption.REPLACE_EXISTING);
            ClientSetup.notifyPlayer("§a[efp] baseline recorded: " + baselinePath);
            send(requestId, true, "baseline recorded", 0.0D,
                    actual.toString(), "", baselinePath.toString(), true);
            return;
        }

        BufferedImage actualImage = ImageIO.read(actual.toFile());
        BufferedImage baselineImage = ImageIO.read(baselinePath.toFile());
        if (actualImage == null || baselineImage == null) {
            send(requestId, false, "could not read actual/baseline PNG", 0.0D,
                    actual.toString(), "", baselinePath.toString(), false);
            return;
        }
        if (actualImage.getWidth() != baselineImage.getWidth()
                || actualImage.getHeight() != baselineImage.getHeight()) {
            Path diff = outDir.resolve("diff.png");
            writeAllRedDiff(actualImage.getWidth(), actualImage.getHeight(), diff);
            String message = "image size mismatch: actual " + actualImage.getWidth() + "x"
                    + actualImage.getHeight() + " vs baseline " + baselineImage.getWidth() + "x"
                    + baselineImage.getHeight();
            ClientSetup.notifyPlayer("§c[efp] " + message);
            send(requestId, true, message, 1.0D,
                    actual.toString(), diff.toString(), baselinePath.toString(), false);
            return;
        }

        int width = actualImage.getWidth();
        int height = actualImage.getHeight();
        long diffPixels = 0L;
        BufferedImage diffImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int pixelActual = actualImage.getRGB(x, y);
                int pixelBaseline = baselineImage.getRGB(x, y);
                if (pixelsDiffer(pixelActual, pixelBaseline)) {
                    diffPixels++;
                    diffImage.setRGB(x, y, 0xFFFF0000);
                } else {
                    int alpha = (pixelActual >>> 24) & 0xFF;
                    int r = (pixelActual >> 16) & 0xFF;
                    int g = (pixelActual >> 8) & 0xFF;
                    int b = pixelActual & 0xFF;
                    int gray = (r * 30 + g * 59 + b * 11) / 100;
                    int outAlpha = alpha == 0 ? 0x18 : 0x60;
                    diffImage.setRGB(x, y, (outAlpha << 24) | (gray << 16) | (gray << 8) | gray);
                }
            }
        }
        double ratio = (double) diffPixels / (double) (width * height);
        String diffPath = "";
        if (diffPixels > 0) {
            Path diff = outDir.resolve("diff.png");
            ImageIO.write(diffImage, "png", diff.toFile());
            diffPath = diff.toString();
        }
        ClientSetup.notifyPlayer(String.format(Locale.ROOT,
                "§a[efp] compare %s %s: diff=%.6f (%d px) baseline=%s",
                playerName, view, ratio, diffPixels, baseline));
        send(requestId, true, "compare done", ratio,
                actual.toString(), diffPath, baselinePath.toString(), false);
    }

    /**
     * 像素是否“有意义的差异”：忽略两侧全透明像素的 RGB 残留；
     * 可见像素按通道容差 8 比较（GPU 舍入/AA 抖动不算差异）。
     */
    private static boolean pixelsDiffer(int actual, int baseline) {
        int alphaActual = (actual >>> 24) & 0xFF;
        int alphaBaseline = (baseline >>> 24) & 0xFF;
        if (alphaActual == 0 && alphaBaseline == 0) {
            return false;
        }
        if (alphaActual == 0 || alphaBaseline == 0) {
            return true;
        }
        if (Math.abs(alphaActual - alphaBaseline) > 8) {
            return true;
        }
        int dr = Math.abs(((actual >> 16) & 0xFF) - ((baseline >> 16) & 0xFF));
        int dg = Math.abs(((actual >> 8) & 0xFF) - ((baseline >> 8) & 0xFF));
        int db = Math.abs((actual & 0xFF) - (baseline & 0xFF));
        return dr > 8 || dg > 8 || db > 8;
    }

    private static void writeAllRedDiff(int width, int height, Path diff) throws java.io.IOException {
        BufferedImage image = new BufferedImage(Math.max(1, width), Math.max(1, height),
                BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, 0xFFFF0000);
            }
        }
        ImageIO.write(image, "png", diff.toFile());
    }

    private static void send(int requestId, boolean success, String message, double difference,
                             String actualPath, String diffPath, String baselinePath,
                             boolean baselineCreated) {
        if (requestId <= 0) {
            return;
        }
        ClientSetup.sendToServer(new ExFakePlayerNetwork.CompareResultPacket(
                requestId, success, message, difference, actualPath, diffPath, baselinePath, baselineCreated));
    }
}
