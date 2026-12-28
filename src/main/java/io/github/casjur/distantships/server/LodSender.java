package io.github.casjur.distantships.server;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.network.LodPayloads;
import io.github.casjur.distantships.network.LodRequestPayload;
import io.github.casjur.distantships.network.LodSubLevelPayload;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Sends models to players. Each player gets a turn twice per second, and the turns are spread over the ticks. */
@EventBusSubscriber(modid = DistantShips.MODID)
final class LodSender {
    static final int TICKS_BETWEEN_UPDATES = 10;
    private static final int UPDATES_PER_SECOND = 20 / TICKS_BETWEEN_UPDATES;

    private static final Map<UUID, LevelView> VIEWS = new HashMap<>();

    private LodSender() {}

    @SubscribeEvent
    static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        LodPayloads.registerToServer(event, LodSender::onRequest);
    }

    private static void onRequest(LodRequestPayload payload, IPayloadContext context) {
        LevelView current = VIEWS.get(context.player().getUUID());
        if (current != null) {
            long start = System.nanoTime();
            current.view.request(payload.networkIds());
            ServerCost.addSince(start);
        }
    }

    @SubscribeEvent
    static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        long start = System.nanoTime();
        List<ServerPlayer> players = level.players();
        // Every tenth player gets a turn in the same tick, so each tick has about the same amount of work.
        for (int i = level.getServer().getTickCount() % TICKS_BETWEEN_UPDATES; i < players.size();
                i += TICKS_BETWEEN_UPDATES) {
            ServerPlayer player = players.get(i);
            if (player.connection.hasChannel(LodSubLevelPayload.TYPE)) {
                update(player, level);
            }
        }
        ServerCost.addSince(start);
    }

    private static void update(ServerPlayer player, ServerLevel level) {
        // Clients forget all models when they change levels, so start over as well.
        LevelView current = VIEWS.get(player.getUUID());
        if (current == null || current.level != level) {
            current = new LevelView(level, new PlayerView());
            VIEWS.put(player.getUUID(), current);
        }
        int maxModelBytes = ServerConfig.MODEL_KILOBYTES_PER_SECOND.get() * 1024 / UPDATES_PER_SECOND;
        current.view.update(SubLevelStore.get(level), player.position(), ServerConfig.MAX_DISTANCE.get(), maxModelBytes,
                payload -> PacketDistributor.sendToPlayer(player, payload));
    }

    @SubscribeEvent
    static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        VIEWS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    static void onServerStopped(ServerStoppedEvent event) {
        VIEWS.clear();
    }

    private record LevelView(ServerLevel level, PlayerView view) {}
}
