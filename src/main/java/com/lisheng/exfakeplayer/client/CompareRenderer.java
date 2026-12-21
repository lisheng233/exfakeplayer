package com.lisheng.exfakeplayer.client;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.network.NetworkHandler;
import com.lisheng.exfakeplayer.util.ExFileUtils;
import com.lisheng.exfakeplayer.util.TextUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/** 视觉回归：渲染单视图并与基线 PNG 对比，输出差异比例；无基线时自动记录。 */
final class CompareRenderer {

    private CompareRenderer() {
    }

    static void run(String playerName, int size, String view, String baseline, int requestId) {
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayer target = ClientSetup.resolvePlayer(playerName);
        if (target == null) {
            send(requestId, false, "player not found on client: " + playerName, 0.0D, "", "", "", false);
            return;
        }
        String safeBaseline = TextUtil.safeFileName(baseline);
        if (safeBaseline.trim().isEmpty()) {
            send(requestId, false, "invalid baseline name: " + baseline, 0.0D, "", "", "", false);
            return;
        }
        Path base = new File(mc.mcDataDir, "exfakeplayer").toPath();
        Path outDir = base.resolve("renders").resolve(TextUtil.safeFileName(playerName) + "_" + TextUtil.timestamp() + "_compare");
        Path baselineDir = base.resolve("baselines").resolve(safeBaseline);
        Path baselinePath = baselineDir.resolve(view + ".png");
        try {
            ExFileUtils.ensureDir(outDir);
            List<Path> rendered = ViewRenderer.renderViews(target, size, java.util.Collections.singletonList(view), outDir);
            if (rendered.isEmpty()) {
                send(requestId, false, "unknown view: " + view, 0.0D, "", "", "", false);
                return;
            }
            Path actual = outDir.resolve("actual.png");
            Files.move(rendered.get(0), actual, StandardCopyOption.REPLACE_EXISTING);
            if (!Files.isRegularFile(baselinePath)) {
                ExFileUtils.ensureDir(baselineDir);
                Files.copy(actual, baselinePath, StandardCopyOption.REPLACE_EXISTING);
                ClientSetup.notifyPlayer("§a[efp] baseline recorded: " + baselinePath);
                send(requestId, true, "baseline recorded", 0.0D, actual.toString(), "", baselinePath.toString(), true);
                return;
            }
            BufferedImage actualImage = ImageIO.read(actual.toFile());
            BufferedImage baselineImage = ImageIO.read(baselinePath.toFile());
            if (actualImage == null || baselineImage == null) {
                send(requestId, false, "could not read actual/baseline PNG", 0.0D, actual.toString(), "", baselinePath.toString(), false);
                return;
            }
            int w = Math.min(actualImage.getWidth(), baselineImage.getWidth());
            int h = Math.min(actualImage.getHeight(), baselineImage.getHeight());
            BufferedImage diffImage = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            long different = 0;
            long total = 0;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int pa = actualImage.getRGB(x, y);
                    int pb = baselineImage.getRGB(x, y);
                    int aa = (pa >>> 24) & 0xFF;
                    int ab = (pb >>> 24) & 0xFF;
                    boolean differs;
                    if (aa == 0 && ab == 0) {
                        differs = false;
                    } else if (aa == 0 || ab == 0) {
                        differs = true;
                    } else {
                        int dr = Math.abs(((pa >> 16) & 0xFF) - ((pb >> 16) & 0xFF));
                        int dg = Math.abs(((pa >> 8) & 0xFF) - ((pb >> 8) & 0xFF));
                        int db = Math.abs((pa & 0xFF) - (pb & 0xFF));
                        differs = dr > 8 || dg > 8 || db > 8;
                    }
                    if (aa > 0 || ab > 0) {
                        total++;
                    }
                    if (differs) {
                        different++;
                        diffImage.setRGB(x, y, 0xFFFF0000);
                    } else {
                        int gray = (((pa >> 16) & 0xFF) + ((pa >> 8) & 0xFF) + (pa & 0xFF)) / 3;
                        diffImage.setRGB(x, y, (Math.min(aa, ab) / 3 << 24) | (gray << 16) | (gray << 8) | gray);
                    }
                }
            }
            double ratio = total == 0 ? 0.0D : (double) different / (double) total;
            Path diffPath = outDir.resolve("diff.png");
            ImageIO.write(diffImage, "PNG", diffPath.toFile());
            ClientSetup.notifyPlayer(String.format(java.util.Locale.ROOT, "§a[efp] compare %s %s: diff=%.6f (%d px) baseline=%s",
                    playerName, view, ratio, different, baseline));
            send(requestId, true, "compared", ratio, actual.toString(), diffPath.toString(), baselinePath.toString(), false);
        } catch (Throwable t) {
            ExFakePlayerMod.logger.error("Compare failed for " + playerName, t);
            send(requestId, false, "compare failed: " + t, 0.0D, "", "", "", false);
        }
    }

    private static void send(int requestId, boolean success, String message, double difference,
                             String actualPath, String diffPath, String baselinePath, boolean baselineCreated) {
        if (requestId <= 0) {
            return;
        }
        NetworkHandler.sendToServer(new NetworkHandler.CompareResultMessage(requestId, success, message, difference,
                actualPath, diffPath, baselinePath, baselineCreated));
    }
}
