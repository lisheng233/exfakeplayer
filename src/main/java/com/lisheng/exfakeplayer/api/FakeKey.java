package com.lisheng.exfakeplayer.api;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * 可被模拟的人类按键。移动类按键驱动服务端玩家物理输入；
 * 动作类按键通过真实 Serverbound 数据包注入服务端处理链。
 */
public enum FakeKey {
    FORWARD("forward"),
    BACK("back"),
    LEFT("left"),
    RIGHT("right"),
    JUMP("jump"),
    SNEAK("sneak"),
    SPRINT("sprint"),
    ATTACK("attack"),
    USE("use"),
    DROP("drop"),
    DROP_ALL("drop_all"),
    SWAP_OFFHAND("swap_offhand"),
    SWING("swing"),
    INVENTORY("inventory");

    private final String id;

    FakeKey(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public boolean isMovement() {
        return this == FORWARD || this == BACK || this == LEFT || this == RIGHT || this == JUMP
                || this == SNEAK || this == SPRINT;
    }

    @Nullable
    public static FakeKey byName(String name) {
        String normalized = name.toLowerCase(Locale.ROOT);
        for (FakeKey key : values()) {
            if (key.id.equals(normalized) || key.name().equalsIgnoreCase(normalized)) {
                return key;
            }
        }
        if (normalized.equals("w")) return FORWARD;
        if (normalized.equals("s")) return BACK;
        if (normalized.equals("a")) return LEFT;
        if (normalized.equals("d")) return RIGHT;
        if (normalized.equals("space") || normalized.equals("jump_key")) return JUMP;
        if (normalized.equals("shift")) return SNEAK;
        if (normalized.equals("ctrl")) return SPRINT;
        if (normalized.equals("q")) return DROP;
        if (normalized.equals("f")) return SWAP_OFFHAND;
        if (normalized.equals("e")) return INVENTORY;
        if (normalized.equals("left_click")) return ATTACK;
        if (normalized.equals("right_click")) return USE;
        return null;
    }
}
