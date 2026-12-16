package com.lisheng.exfakeplayer.network;

import com.lisheng.exfakeplayer.ExFakePlayerMod;
import com.lisheng.exfakeplayer.server.RenderRequests;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.List;

/**
 * 自定义网络通道（NeoForge 1.21.1 payload 体系）：
 * 服务端脚本/命令请求已连接的客户端执行渲染导出，客户端回传结果。
 */
public final class ExFakePlayerNetwork {

    private static final String PROTOCOL_VERSION = "2";
    private static boolean registered;

    private ExFakePlayerNetwork() {
    }

    public static void register(IEventBus modEventBus) {
        if (registered) {
            return;
        }
        registered = true;
        modEventBus.addListener(ExFakePlayerNetwork::onRegisterPayloads);
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);

        registrar.playToClient(RenderRequestPacket.TYPE, RenderRequestPacket.STREAM_CODEC,
                ExFakePlayerNetwork::handleRenderRequest);
        registrar.playToServer(RenderResultPacket.TYPE, RenderResultPacket.STREAM_CODEC,
                ExFakePlayerNetwork::handleRenderResult);
        registrar.playToClient(CompareRequestPacket.TYPE, CompareRequestPacket.STREAM_CODEC,
                ExFakePlayerNetwork::handleCompareRequest);
        registrar.playToServer(CompareResultPacket.TYPE, CompareResultPacket.STREAM_CODEC,
                ExFakePlayerNetwork::handleCompareResult);
    }

    private static void handleRenderRequest(RenderRequestPacket message, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                com.lisheng.exfakeplayer.client.ClientSetup.handleRemoteRender(message);
            }
        });
    }

    private static void handleRenderResult(RenderResultPacket message, IPayloadContext context) {
        context.enqueueWork(() -> RenderRequests.onResult(message));
    }

    private static void handleCompareRequest(CompareRequestPacket message, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                com.lisheng.exfakeplayer.client.ClientSetup.handleRemoteCompare(message);
            }
        });
    }

    private static void handleCompareResult(CompareResultPacket message, IPayloadContext context) {
        context.enqueueWork(() -> RenderRequests.onCompareResult(message));
    }

    public static void sendToPlayer(net.minecraft.server.level.ServerPlayer player, RenderRequestPacket packet) {
        PacketDistributor.sendToPlayer(player, packet);
    }

    public static void sendToPlayer(net.minecraft.server.level.ServerPlayer player, CompareRequestPacket packet) {
        PacketDistributor.sendToPlayer(player, packet);
    }

    public static void sendToServer(RenderResultPacket packet) {
        PacketDistributor.sendToServer(packet);
    }

    public static void sendToServer(CompareResultPacket packet) {
        PacketDistributor.sendToServer(packet);
    }

    /**
     * S2C：请求客户端渲染指定玩家。
     */
    public record RenderRequestPacket(int requestId, String playerName, String renderType, int size,
                                      String views) implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<RenderRequestPacket> TYPE =
                new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(ExFakePlayerMod.MOD_ID, "render_request"));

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
                new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(ExFakePlayerMod.MOD_ID, "render_result"));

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
                new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(ExFakePlayerMod.MOD_ID, "compare_request"));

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
                new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(ExFakePlayerMod.MOD_ID, "compare_result"));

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
