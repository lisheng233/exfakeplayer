package com.lisheng.exfakeplayer.api;

import org.jspecify.annotations.Nullable;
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
        // 常见别名
        switch (normalized) {
            case "w":
                return FORWARD;
            case "s":
                return BACK;
            case "a":
                return LEFT;
            case "d":
                return RIGHT;
            case "space":
            case "jump_key":
                return JUMP;
            case "shift":
                return SNEAK;
            case "ctrl":
                return SPRINT;
            case "q":
                return DROP;
            case "f":
                return SWAP_OFFHAND;
            case "e":
                return INVENTORY;
            case "left_click":
                return ATTACK;
            case "right_click":
                return USE;
            default:
                return null;
        }
    }
}
