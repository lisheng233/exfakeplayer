package com.lisheng.exfakeplayer.network;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.server.RenderRequests;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 自定义网络通道：服务端脚本/命令请求已连接的客户端执行渲染导出，客户端回传结果。
 */
public final class ExFakePlayerNetwork {

    private static final String PROTOCOL_VERSION = "2";
    private static final ResourceLocation CHANNEL_NAME = new ResourceLocation(ExFakePlayerMod.MOD_ID, "main");
    private static SimpleChannel channel;

    private ExFakePlayerNetwork() {
    }

    public static void register() {
        if (channel != null) {
            return;
        }
        channel = NetworkRegistry.newSimpleChannel(CHANNEL_NAME,
                () -> PROTOCOL_VERSION,
                PROTOCOL_VERSION::equals,
                PROTOCOL_VERSION::equals);

        channel.registerMessage(0, RenderRequestPacket.class,
                RenderRequestPacket::encode,
                RenderRequestPacket::decode,
                ExFakePlayerNetwork::handleRenderRequest);

        channel.registerMessage(1, RenderResultPacket.class,
                RenderResultPacket::encode,
                RenderResultPacket::decode,
                ExFakePlayerNetwork::handleRenderResult);

        channel.registerMessage(2, CompareRequestPacket.class,
                CompareRequestPacket::encode,
                CompareRequestPacket::decode,
                ExFakePlayerNetwork::handleCompareRequest);

        channel.registerMessage(3, CompareResultPacket.class,
                CompareResultPacket::encode,
                CompareResultPacket::decode,
                ExFakePlayerNetwork::handleCompareResult);
    }

    private static void handleRenderRequest(RenderRequestPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.lisheng.exfakeplayer.client.ClientSetup.handleRemoteRender(message)));
        context.setPacketHandled(true);
    }

    private static void handleRenderResult(RenderResultPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> RenderRequests.onResult(message));
        context.setPacketHandled(true);
    }

    private static void handleCompareRequest(CompareRequestPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.lisheng.exfakeplayer.client.ClientSetup.handleRemoteCompare(message)));
        context.setPacketHandled(true);
    }

    private static void handleCompareResult(CompareResultPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> RenderRequests.onCompareResult(message));
        context.setPacketHandled(true);
    }

    public static void sendToPlayer(ServerPlayer player, RenderRequestPacket packet) {
        channel.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendToPlayer(ServerPlayer player, CompareRequestPacket packet) {
        channel.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendToServer(RenderResultPacket packet) {
        channel.sendToServer(packet);
    }

    public static void sendToServer(CompareResultPacket packet) {
        channel.sendToServer(packet);
    }

    /**
     * S2C：请求客户端渲染指定玩家。
     */
    public record RenderRequestPacket(int requestId, String playerName, String type, int size, String views) {

        public static void encode(RenderRequestPacket packet, FriendlyByteBuf buf) {
            buf.writeVarInt(packet.requestId);
            buf.writeUtf(packet.playerName);
            buf.writeUtf(packet.type);
            buf.writeVarInt(packet.size);
            buf.writeUtf(packet.views);
        }

        public static RenderRequestPacket decode(FriendlyByteBuf buf) {
            return new RenderRequestPacket(
                    buf.readVarInt(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readVarInt(),
                    buf.readUtf());
        }
    }

    /**
     * C2S：客户端渲染结果。
     */
    public record RenderResultPacket(int requestId, boolean success, String message, List<String> files) {

        public static void encode(RenderResultPacket packet, FriendlyByteBuf buf) {
            buf.writeVarInt(packet.requestId);
            buf.writeBoolean(packet.success);
            buf.writeUtf(packet.message);
            buf.writeVarInt(packet.files.size());
            for (String file : packet.files) {
                buf.writeUtf(file);
            }
        }

        public static RenderResultPacket decode(FriendlyByteBuf buf) {
            int requestId = buf.readVarInt();
            boolean success = buf.readBoolean();
            String message = buf.readUtf();
            int size = buf.readVarInt();
            List<String> files = new ArrayList<>(Math.min(size, 64));
            for (int i = 0; i < size; i++) {
                files.add(buf.readUtf());
            }
            return new RenderResultPacket(requestId, success, message, files);
        }
    }

    /**
     * S2C：渲染单视图并与基线比较（基线不存在时自动记录）。
     */
    public record CompareRequestPacket(int requestId, String playerName, String view,
                                       String baseline, double threshold, int size) {

        public static void encode(CompareRequestPacket packet, FriendlyByteBuf buf) {
            buf.writeVarInt(packet.requestId);
            buf.writeUtf(packet.playerName);
            buf.writeUtf(packet.view);
            buf.writeUtf(packet.baseline);
            buf.writeDouble(packet.threshold);
            buf.writeVarInt(packet.size);
        }

        public static CompareRequestPacket decode(FriendlyByteBuf buf) {
            return new CompareRequestPacket(
                    buf.readVarInt(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readDouble(),
                    buf.readVarInt());
        }
    }

    /**
     * C2S：视觉比较结果。success 表示客户端完成操作（不表示像素一致）；
     * difference 为差异像素占比，baselineCreated=true 表示本次自动记录了基线。
     */
    public record CompareResultPacket(int requestId, boolean success, String message, double difference,
                                      String actualPath, String diffPath, String baselinePath,
                                      boolean baselineCreated) {

        public static void encode(CompareResultPacket packet, FriendlyByteBuf buf) {
            buf.writeVarInt(packet.requestId);
            buf.writeBoolean(packet.success);
            buf.writeUtf(packet.message);
            buf.writeDouble(packet.difference);
            buf.writeUtf(packet.actualPath);
            buf.writeUtf(packet.diffPath);
            buf.writeUtf(packet.baselinePath);
            buf.writeBoolean(packet.baselineCreated);
        }

        public static CompareResultPacket decode(FriendlyByteBuf buf) {
            return new CompareResultPacket(
                    buf.readVarInt(),
                    buf.readBoolean(),
                    buf.readUtf(),
                    buf.readDouble(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readBoolean());
        }
    }
}
