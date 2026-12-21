package com.lisheng.exfakeplayer.server.action;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;

/**
 * spawn 选项解析（命令与脚本共用），对齐 Carpet 的 {@code spawn [at x y z [facing yaw pitch]] [in <维度>] [in <游戏模式>]}：
 *
 * <ul>
 *   <li>{@code at <x> <y> <z>}：坐标支持 {@code ~} 相对基准点；</li>
 *   <li>{@code facing <yaw> [pitch]}：初始朝向；</li>
 *   <li>{@code in <gamemode>}：survival / creative / adventure / spectator；</li>
 *   <li>{@code in <dimension>}：维度 id（如 {@code minecraft:the_nether}，可省略命名空间）。</li>
 * </ul>
 * 兼容旧写法：直接跟数字 {@code x y z [yaw]} 或 {@code at x y z yaw}。
 */
public final class SpawnOptions {

    public @Nullable Vec3 pos;
    public @Nullable Float yaw;
    public @Nullable Float pitch;
    public @Nullable ServerLevel level;
    public @Nullable GameType gameMode;
    public @Nullable String error;

    private SpawnOptions() {
    }

    public static SpawnOptions parse(MinecraftServer server, List<String> tokens, Vec3 basePos) {
        SpawnOptions out = new SpawnOptions();
        int i = 0;
        int n = tokens.size();

        // 旧写法：spawn <name> <x> <y> <z> [yaw]
        if (n >= 3 && isNumber(tokens.get(0)) && isNumber(tokens.get(1)) && isNumber(tokens.get(2))) {
            try {
                out.pos = readVec(tokens, 0, basePos);
            } catch (IllegalArgumentException e) {
                out.error = "invalid coordinates: " + e.getMessage();
                return out;
            }
            i = 3;
            if (i < n && isNumber(tokens.get(i))) {
                out.yaw = Float.parseFloat(tokens.get(i));
                out.pitch = 0.0F;
                i++;
            }
        }

        while (i < n) {
            String token = tokens.get(i).toLowerCase(Locale.ROOT);
            switch (token) {
                case "at" -> {
                    if (i + 3 >= n) {
                        out.error = "usage: at <x> <y> <z>";
                        return out;
                    }
                    try {
                        out.pos = readVec(tokens, i + 1, basePos);
                    } catch (IllegalArgumentException e) {
                        out.error = "invalid coordinates after 'at': " + e.getMessage();
                        return out;
                    }
                    i += 4;
                    // 旧写法：spawn <name> at x y z [yaw]
                    if (i < n && isNumber(tokens.get(i)) && out.yaw == null) {
                        out.yaw = Float.parseFloat(tokens.get(i));
                        out.pitch = 0.0F;
                        i++;
                    }
                }
                case "facing" -> {
                    if (i + 1 >= n) {
                        out.error = "usage: facing <yaw> [pitch]";
                        return out;
                    }
                    try {
                        out.yaw = Float.parseFloat(tokens.get(i + 1));
                        out.pitch = 0.0F;
                    } catch (NumberFormatException e) {
                        out.error = "invalid yaw after 'facing': " + tokens.get(i + 1);
                        return out;
                    }
                    i += 2;
                    if (i < n && isNumber(tokens.get(i))) {
                        out.pitch = Float.parseFloat(tokens.get(i));
                        i++;
                    }
                }
                case "in" -> {
                    if (i + 1 >= n) {
                        out.error = "usage: in <gamemode|dimension>";
                        return out;
                    }
                    String value = tokens.get(i + 1);
                    GameType mode = parseGameMode(value);
                    if (mode != null) {
                        out.gameMode = mode;
                        i += 2;
                        break;
                    }
                    ServerLevel level = resolveLevel(server, value);
                    if (level == null) {
                        out.error = "unknown gamemode or dimension: " + value;
                        return out;
                    }
                    out.level = level;
                    i += 2;
                }
                default -> {
                    out.error = "unknown spawn option '" + tokens.get(i)
                            + "' (use: at x y z | facing yaw [pitch] | in <gamemode|dimension>)";
                    return out;
                }
            }
        }
        return out;
    }

    @Nullable
    public static GameType parseGameMode(String text) {
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "survival", "s" -> GameType.SURVIVAL;
            case "creative", "c" -> GameType.CREATIVE;
            case "adventure", "a" -> GameType.ADVENTURE;
            case "spectator", "sp" -> GameType.SPECTATOR;
            default -> null;
        };
    }

    @Nullable
    public static ServerLevel resolveLevel(MinecraftServer server, String text) {
        String id = text.contains(":") ? text : "minecraft:" + text;
        ResourceLocation rl;
        try {
            rl = new ResourceLocation(id);
        } catch (Exception e) {
            return null;
        }
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, rl));
    }

    private static Vec3 readVec(List<String> tokens, int offset, Vec3 base) {
        return new Vec3(readCoord(tokens.get(offset), base.x),
                readCoord(tokens.get(offset + 1), base.y),
                readCoord(tokens.get(offset + 2), base.z));
    }

    private static double readCoord(String token, double base) {
        if (token.startsWith("^")) {
            throw new IllegalArgumentException("local coordinates (^) are not supported: " + token);
        }
        if (token.startsWith("~")) {
            if (token.length() == 1) {
                return base;
            }
            return base + Double.parseDouble(token.substring(1));
        }
        return Double.parseDouble(token);
    }

    private static boolean isNumber(String token) {
        if (token.isEmpty()) {
            return false;
        }
        if (token.startsWith("~")) {
            if (token.length() == 1) {
                return true;
            }
            token = token.substring(1);
        }
        try {
            Double.parseDouble(token);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
