package com.lisheng.exfakeplayer.api.test;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import org.jspecify.annotations.Nullable;
import java.util.Objects;

/**
 * 插件处理器上下文：服务器、可选假玩家、命令源。
 */
public final class TestContext {

    private final MinecraftServer server;
    @Nullable
    private final ServerPlayer player;
    private final CommandSourceStack source;

    public TestContext(MinecraftServer server, @Nullable ServerPlayer player, CommandSourceStack source) {
        this.server = Objects.requireNonNull(server, "server");
        this.player = player;
        this.source = Objects.requireNonNull(source, "source");
    }

    public MinecraftServer server() {
        return server;
    }

    /**
     * 动作/夹具/capture 场景下的假玩家；服务器级断言通常为 null。
     */
    @Nullable
    public ServerPlayer player() {
        return player;
    }

    public ServerLevel level() {
        return player != null ? player.level() : source.getLevel();
    }

    public CommandSourceStack source() {
        return source;
    }
}
