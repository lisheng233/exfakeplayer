package com.lisheng.exfakeplayer.api.test;

import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;

import javax.annotation.Nullable;

public final class TestContext {

    private final MinecraftServer server;
    @Nullable
    private final EntityPlayerMP player;
    private final ICommandSender sender;

    public TestContext(MinecraftServer server, @Nullable EntityPlayerMP player, ICommandSender sender) {
        this.server = server;
        this.player = player;
        this.sender = sender;
    }

    public MinecraftServer server() {
        return server;
    }

    @Nullable
    public EntityPlayerMP player() {
        return player;
    }

    public ICommandSender sender() {
        return sender;
    }
}
