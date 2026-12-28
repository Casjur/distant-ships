package io.github.casjur.distantships.server.record;

import com.mojang.authlib.GameProfile;
import io.github.casjur.distantships.model.ModelHash;
import io.github.casjur.distantships.network.LodModelPayload;
import io.github.casjur.distantships.network.LodPartsPayload;
import io.github.casjur.distantships.network.LodPosesPayload;
import io.github.casjur.distantships.network.LodRemovePayload;
import io.github.casjur.distantships.network.LodRequestPayload;
import io.github.casjur.distantships.network.LodSubLevelPayload;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import javax.annotation.Nullable;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundChunkBatchFinishedPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/**
 * A player without a game. For the server it is a normal player, so others can see it, chunks load around it, and it
 * gets the same messages. It answers them like a client that has no models on its disk yet.
 */
final class SimulatedPlayer {
    private static final float CHUNKS_PER_TICK = 20;
    /** About what each message takes besides its contents. */
    private static final int BYTES_PER_MESSAGE = 25;

    private final Route route;
    private final PlayerConnection connection = new PlayerConnection();
    private final ServerPlayer player;

    private final Set<ModelHash> models = new HashSet<>();
    /** The models that it asked for, by network id. */
    private final Map<Integer, ModelHash> waiting = new HashMap<>();
    private double angle;
    private boolean isReady;
    private long receivedBytes;

    private SimulatedPlayer(ServerLevel level, String name, Route route, double angle) {
        this.route = route;
        this.angle = angle;
        // Always the same id, so the world does not get a new file for each player of each test.
        GameProfile profile = UUIDUtil.createOfflineProfile(name);
        ClientInformation information = new ClientInformation("en_us", level.getServer().getPlayerList()
                .getViewDistance(), ChatVisiblity.FULL, true, 0, HumanoidArm.RIGHT, false, true);
        player = new ServerPlayer(level.getServer(), level, profile, information);
    }

    static SimulatedPlayer join(ServerLevel level, String name, Route route, double angle) {
        SimulatedPlayer simulated = new SimulatedPlayer(level, name, route, angle);
        ServerPlayer player = simulated.player;
        NetworkRegistry.configureMockConnection(simulated.connection);
        level.getServer().getPlayerList().placeNewPlayer(simulated.connection, player,
                CommonListenerCookie.createInitial(player.getGameProfile(), false));
        level.getServer().getConnection().getConnections().add(simulated.connection);
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().flying = true;
        player.setGlowingTag(true);
        player.teleportTo(level, route.x(angle), route.y, route.z(angle), 0, 0);
        return simulated;
    }

    void leave() {
        player.connection.disconnect(Component.literal("The load test is finished"));
    }

    /** Answers everything it received, and moves. */
    void tick() {
        List<Integer> toRequest = new ArrayList<>();
        for (Packet<?> packet; (packet = connection.received.poll()) != null; ) {
            answer(packet, toRequest);
        }
        for (int i = 0; i < toRequest.size(); i += LodRequestPayload.MAX_IDS) {
            List<Integer> part = toRequest.subList(i, Math.min(toRequest.size(), i + LodRequestPayload.MAX_IDS));
            player.connection.handleCustomPayload(
                    new ServerboundCustomPayloadPacket(new LodRequestPayload(List.copyOf(part))));
        }
        isReady |= !models.isEmpty() && waiting.isEmpty();
        angle += route.blocksPerTick / route.radius;
        // Degrees, and clockwise from south.
        float direction = (float) Math.toDegrees(angle);
        player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.PosRot(
                route.x(angle), route.y, route.z(angle), direction, 0, false));
    }

    /**
     * Whether it had all models of the sub-levels in view at some moment. After that it still gets new ones, because it
     * keeps flying.
     */
    boolean isReady() {
        return isReady;
    }

    /** The bytes of this mod that it received since the last call, before compression. */
    long takeReceivedBytes() {
        long bytes = receivedBytes;
        receivedBytes = 0;
        return bytes;
    }

    private void answer(Packet<?> packet, List<Integer> toRequest) {
        switch (packet) {
            case ClientboundBundlePacket bundle -> bundle.subPackets().forEach(part -> answer(part, toRequest));
            case ClientboundKeepAlivePacket keepAlive ->
                    player.connection.handleKeepAlive(new ServerboundKeepAlivePacket(keepAlive.getId()));
            case ClientboundPlayerPositionPacket position -> player.connection.handleAcceptTeleportPacket(
                    new ServerboundAcceptTeleportationPacket(position.getId()));
            case ClientboundChunkBatchFinishedPacket ignored -> player.connection.handleChunkBatchReceived(
                    new ServerboundChunkBatchReceivedPacket(CHUNKS_PER_TICK));
            case ClientboundCustomPayloadPacket custom -> receive(custom.payload(), toRequest);
            default -> { }
        }
    }

    private void receive(CustomPacketPayload payload, List<Integer> toRequest) {
        switch (payload) {
            case LodSubLevelPayload told -> {
                int networkId = told.pose().networkId();
                if (models.contains(told.modelHash())) {
                    waiting.remove(networkId);
                } else {
                    waiting.put(networkId, told.modelHash());
                    toRequest.add(networkId);
                }
                count(LodSubLevelPayload.STREAM_CODEC, told);
            }
            case LodModelPayload model -> {
                ModelHash hash = waiting.remove(model.networkId());
                if (hash != null) {
                    models.add(hash);
                }
                count(LodModelPayload.STREAM_CODEC, model);
            }
            case LodRemovePayload removed -> {
                removed.networkIds().forEach(waiting::remove);
                count(LodRemovePayload.STREAM_CODEC, removed);
            }
            case LodPosesPayload poses -> count(LodPosesPayload.STREAM_CODEC, poses);
            case LodPartsPayload parts -> count(LodPartsPayload.STREAM_CODEC, parts);
            default -> { }
        }
    }

    private <T> void count(StreamCodec<ByteBuf, T> codec, T payload) {
        ByteBuf buffer = Unpooled.buffer();
        codec.encode(buffer, payload);
        receivedBytes += buffer.readableBytes() + BYTES_PER_MESSAGE;
        buffer.release();
    }

    /** A circle that a player flies in. */
    record Route(double centerX, double centerZ, double y, double radius, double blocksPerTick) {
        double x(double angle) {
            return centerX + radius * Math.cos(angle);
        }

        double z(double angle) {
            return centerZ + radius * Math.sin(angle);
        }
    }

    /** Keeps what the server sends, instead of sending it over a network. Any thread can send. */
    private static final class PlayerConnection extends Connection {
        private final Queue<Packet<?>> received = new ConcurrentLinkedQueue<>();

        private PlayerConnection() {
            super(PacketFlow.SERVERBOUND);
            new EmbeddedChannel(this);
        }

        @Override
        public void send(Packet<?> packet, @Nullable PacketSendListener listener, boolean flush) {
            if (isConnected()) {
                received.add(packet);
            }
            if (listener != null) {
                listener.onSuccess();
            }
        }
    }
}
