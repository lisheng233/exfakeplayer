package com.lisheng.exfakeplayer.network;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.server.RenderRequests;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;

/**
 * 1.12.2 网络通道（SimpleNetworkWrapper）：
 * 服务端脚本/命令请求已连接的客户端执行渲染导出/视觉比较，客户端回传结果。
 */
public final class NetworkHandler {

    public static SimpleNetworkWrapper CHANNEL;

    private NetworkHandler() {
    }

    public static void register() {
        if (CHANNEL != null) {
            return;
        }
        CHANNEL = NetworkRegistry.INSTANCE.newSimpleChannel(ExFakePlayerMod.MOD_ID);
        CHANNEL.registerMessage(RenderRequestMessage.Handler.class, RenderRequestMessage.class, 0, Side.CLIENT);
        CHANNEL.registerMessage(RenderResultMessage.Handler.class, RenderResultMessage.class, 1, Side.SERVER);
        CHANNEL.registerMessage(CompareRequestMessage.Handler.class, CompareRequestMessage.class, 2, Side.CLIENT);
        CHANNEL.registerMessage(CompareResultMessage.Handler.class, CompareResultMessage.class, 3, Side.SERVER);
    }

    public static void sendToPlayer(EntityPlayerMP player, IMessage message) {
        CHANNEL.sendTo(message, player);
    }

    public static void sendToServer(IMessage message) {
        CHANNEL.sendToServer(message);
    }

    private static void writeString(ByteBuf buf, String value) {
        byte[] bytes = (value == null ? "" : value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        buf.writeInt(bytes.length);
        buf.writeBytes(bytes);
    }

    private static String readString(ByteBuf buf) {
        int len = buf.readInt();
        if (len < 0 || len > 1 << 20) {
            return "";
        }
        byte[] bytes = new byte[len];
        buf.readBytes(bytes);
        return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** S2C：请求客户端渲染指定玩家。 */
    public static class RenderRequestMessage implements IMessage {
        public int requestId;
        public String playerName;
        public String renderType;
        public int size;
        public String views;

        public RenderRequestMessage() {
        }

        public RenderRequestMessage(int requestId, String playerName, String renderType, int size, String views) {
            this.requestId = requestId;
            this.playerName = playerName;
            this.renderType = renderType;
            this.size = size;
            this.views = views;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            requestId = buf.readInt();
            playerName = readString(buf);
            renderType = readString(buf);
            size = buf.readInt();
            views = readString(buf);
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(requestId);
            writeString(buf, playerName);
            writeString(buf, renderType);
            buf.writeInt(size);
            writeString(buf, views);
        }

        public static class Handler implements IMessageHandler<RenderRequestMessage, IMessage> {
            @Override
            public IMessage onMessage(final RenderRequestMessage message, MessageContext ctx) {
                net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        com.lisheng.exfakeplayer.client.ClientSetup.handleRemoteRender(message);
                    }
                });
                return null;
            }
        }
    }

    /** C2S：客户端渲染结果。 */
    public static class RenderResultMessage implements IMessage {
        public int requestId;
        public boolean success;
        public String message;
        public java.util.List<String> files = new java.util.ArrayList<String>();

        public RenderResultMessage() {
        }

        public RenderResultMessage(int requestId, boolean success, String message, java.util.List<String> files) {
            this.requestId = requestId;
            this.success = success;
            this.message = message;
            this.files = files;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            requestId = buf.readInt();
            success = buf.readBoolean();
            message = readString(buf);
            int n = buf.readInt();
            files = new java.util.ArrayList<String>();
            for (int i = 0; i < n && i < 128; i++) {
                files.add(readString(buf));
            }
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(requestId);
            buf.writeBoolean(success);
            writeString(buf, message);
            buf.writeInt(files.size());
            for (String file : files) {
                writeString(buf, file);
            }
        }

        public static class Handler implements IMessageHandler<RenderResultMessage, IMessage> {
            @Override
            public IMessage onMessage(final RenderResultMessage message, MessageContext ctx) {
                final net.minecraft.server.MinecraftServer server = ctx.getServerHandler().player.mcServer;
                server.addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        RenderRequests.onResult(message);
                    }
                });
                return null;
            }
        }
    }

    /** S2C：渲染单视图并与基线比较。 */
    public static class CompareRequestMessage implements IMessage {
        public int requestId;
        public String playerName;
        public String view;
        public String baseline;
        public double threshold;
        public int size;

        public CompareRequestMessage() {
        }

        public CompareRequestMessage(int requestId, String playerName, String view, String baseline, double threshold, int size) {
            this.requestId = requestId;
            this.playerName = playerName;
            this.view = view;
            this.baseline = baseline;
            this.threshold = threshold;
            this.size = size;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            requestId = buf.readInt();
            playerName = readString(buf);
            view = readString(buf);
            baseline = readString(buf);
            threshold = buf.readDouble();
            size = buf.readInt();
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(requestId);
            writeString(buf, playerName);
            writeString(buf, view);
            writeString(buf, baseline);
            buf.writeDouble(threshold);
            buf.writeInt(size);
        }

        public static class Handler implements IMessageHandler<CompareRequestMessage, IMessage> {
            @Override
            public IMessage onMessage(final CompareRequestMessage message, MessageContext ctx) {
                net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        com.lisheng.exfakeplayer.client.ClientSetup.handleRemoteCompare(message);
                    }
                });
                return null;
            }
        }
    }

    /** C2S：视觉比较结果。 */
    public static class CompareResultMessage implements IMessage {
        public int requestId;
        public boolean success;
        public String message;
        public double difference;
        public String actualPath;
        public String diffPath;
        public String baselinePath;
        public boolean baselineCreated;

        public CompareResultMessage() {
        }

        public CompareResultMessage(int requestId, boolean success, String message, double difference,
                                    String actualPath, String diffPath, String baselinePath, boolean baselineCreated) {
            this.requestId = requestId;
            this.success = success;
            this.message = message;
            this.difference = difference;
            this.actualPath = actualPath;
            this.diffPath = diffPath;
            this.baselinePath = baselinePath;
            this.baselineCreated = baselineCreated;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            requestId = buf.readInt();
            success = buf.readBoolean();
            message = readString(buf);
            difference = buf.readDouble();
            actualPath = readString(buf);
            diffPath = readString(buf);
            baselinePath = readString(buf);
            baselineCreated = buf.readBoolean();
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(requestId);
            buf.writeBoolean(success);
            writeString(buf, message);
            buf.writeDouble(difference);
            writeString(buf, actualPath);
            writeString(buf, diffPath);
            writeString(buf, baselinePath);
            buf.writeBoolean(baselineCreated);
        }

        public static class Handler implements IMessageHandler<CompareResultMessage, IMessage> {
            @Override
            public IMessage onMessage(final CompareResultMessage message, MessageContext ctx) {
                final net.minecraft.server.MinecraftServer server = ctx.getServerHandler().player.mcServer;
                server.addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        RenderRequests.onCompareResult(message);
                    }
                });
                return null;
            }
        }
    }
}
