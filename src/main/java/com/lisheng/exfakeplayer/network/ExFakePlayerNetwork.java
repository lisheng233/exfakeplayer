package com.lisheng.exfakeplayer.network;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.server.RenderRequests;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * 自定义网络通道（Fabric 26.3 payload 体系）：
 * 服务端脚本/命令请求已连接的客户端执行渲染导出，客户端回传结果。
 *
 * <p>主源树（common）只注册 payload 类型与服务端接收器；
 * 客户端接收器（S2C）与发送（C2S）在 {@code client} 源集的 ExFakePlayerClient / ClientSetup 中注册。</p>
 */
public final class ExFakePlayerNetwork {

    private static boolean registered;

    private ExFakePlayerNetwork() {
    }

    /** 在 mod 初始化阶段调用（common，双端都会执行）。 */
    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        PayloadTypeRegistry.clientboundPlay().register(RenderRequestPacket.TYPE, RenderRequestPacket.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(CompareRequestPacket.TYPE, CompareRequestPacket.STREAM_CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RenderResultPacket.TYPE, RenderResultPacket.STREAM_CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CompareResultPacket.TYPE, CompareResultPacket.STREAM_CODEC);

        ServerPlayNetworking.registerGlobalReceiver(RenderResultPacket.TYPE, (payload, context) ->
                context.server().execute(() -> RenderRequests.onResult(payload)));
        ServerPlayNetworking.registerGlobalReceiver(CompareResultPacket.TYPE, (payload, context) ->
                context.server().execute(() -> RenderRequests.onCompareResult(payload)));
    }

    public static void sendToPlayer(ServerPlayer player, RenderRequestPacket packet) {
        ServerPlayNetworking.send(player, packet);
    }

    public static void sendToPlayer(ServerPlayer player, CompareRequestPacket packet) {
        ServerPlayNetworking.send(player, packet);
    }

    /**
     * S2C：请求客户端渲染指定玩家。
     */
    public record RenderRequestPacket(int requestId, String playerName, String renderType, int size,
                                      String views) implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<RenderRequestPacket> TYPE =
                new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(ExFakePlayerMod.MOD_ID, "render_request"));

        public static final StreamCodec<FriendlyByteBuf, RenderRequestPacket> STREAM_CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeVarInt(packet.requestId);
                    buf.writeUtf(packet.playerName);
                    buf.writeUtf(packet.renderType);
                    buf.writeVarInt(packet.size);
                    buf.writeUtf(packet.views);
                },
                buf -> new RenderRequestPacket(
                        buf.readVarInt(),
                        buf.readUtf(),
                        buf.readUtf(),
                        buf.readVarInt(),
                        buf.readUtf()));

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * C2S：客户端渲染结果。
     */
    public record RenderResultPacket(int requestId, boolean success, String message,
                                     List<String> files) implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<RenderResultPacket> TYPE =
                new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(ExFakePlayerMod.MOD_ID, "render_result"));

        public static final StreamCodec<FriendlyByteBuf, RenderResultPacket> STREAM_CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeVarInt(packet.requestId);
                    buf.writeBoolean(packet.success);
                    buf.writeUtf(packet.message);
                    buf.writeVarInt(packet.files.size());
                    for (String file : packet.files) {
                        buf.writeUtf(file);
                    }
                },
                buf -> {
                    int requestId = buf.readVarInt();
                    boolean success = buf.readBoolean();
                    String message = buf.readUtf();
                    int size = buf.readVarInt();
                    List<String> files = new ArrayList<>(Math.min(size, 64));
                    for (int i = 0; i < size; i++) {
                        files.add(buf.readUtf());
                    }
                    return new RenderResultPacket(requestId, success, message, files);
                });

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * S2C：渲染单视图并与基线比较（基线不存在时自动记录）。
     */
    public record CompareRequestPacket(int requestId, String playerName, String view,
                                       String baseline, double threshold, int size) implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<CompareRequestPacket> TYPE =
                new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(ExFakePlayerMod.MOD_ID, "compare_request"));

        public static final StreamCodec<FriendlyByteBuf, CompareRequestPacket> STREAM_CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeVarInt(packet.requestId);
                    buf.writeUtf(packet.playerName);
                    buf.writeUtf(packet.view);
                    buf.writeUtf(packet.baseline);
                    buf.writeDouble(packet.threshold);
                    buf.writeVarInt(packet.size);
                },
                buf -> new CompareRequestPacket(
                        buf.readVarInt(),
                        buf.readUtf(),
                        buf.readUtf(),
                        buf.readUtf(),
                        buf.readDouble(),
                        buf.readVarInt()));

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * C2S：视觉比较结果。success 表示客户端完成操作（不表示像素一致）；
     * difference 为差异像素占比，baselineCreated=true 表示本次自动记录了基线。
     */
    public record CompareResultPacket(int requestId, boolean success, String message, double difference,
                                      String actualPath, String diffPath, String baselinePath,
                                      boolean baselineCreated) implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<CompareResultPacket> TYPE =
                new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(ExFakePlayerMod.MOD_ID, "compare_result"));

        public static final StreamCodec<FriendlyByteBuf, CompareResultPacket> STREAM_CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeVarInt(packet.requestId);
                    buf.writeBoolean(packet.success);
                    buf.writeUtf(packet.message);
                    buf.writeDouble(packet.difference);
                    buf.writeUtf(packet.actualPath);
                    buf.writeUtf(packet.diffPath);
                    buf.writeUtf(packet.baselinePath);
                    buf.writeBoolean(packet.baselineCreated);
                },
                buf -> new CompareResultPacket(
                        buf.readVarInt(),
                        buf.readBoolean(),
                        buf.readUtf(),
                        buf.readDouble(),
                        buf.readUtf(),
                        buf.readUtf(),
                        buf.readUtf(),
                        buf.readBoolean()));

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
