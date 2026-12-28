package io.github.casjur.distantships.server.send;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.network.LodPayloads;
import io.github.casjur.distantships.network.LodRequestPayload;
import io.github.casjur.distantships.server.ServerCost;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Starts a round of a {@link LevelSender} for each level twice per second, and passes on what players ask for. */
@EventBusSubscriber(modid = DistantShips.MODID)
public final class LodSender {
    public static final int TICKS_BETWEEN_UPDATES = 10;
    static final int UPDATES_PER_SECOND = 20 / TICKS_BETWEEN_UPDATES;

    private static final Map<ServerLevel, LevelSender> SENDERS = new HashMap<>();
    private static final Map<UUID, LevelView> VIEWS = new ConcurrentHashMap<>();

    private LodSender() {}

    @SubscribeEvent
    static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        LodPayloads.registerToServer(event, LodSender::onRequest);
    }

    /** Called on a network thread. */
    private static void onRequest(LodRequestPayload payload, IPayloadContext context) {
        LevelView current = VIEWS.get(context.player().getUUID());
        if (current != null) {
            current.view.request(payload.networkIds());
        }
    }

    @SubscribeEvent
    static void onLevelTick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level
                && level.getServer().getTickCount() % TICKS_BETWEEN_UPDATES == 0) {
            long start = System.nanoTime();
            SENDERS.computeIfAbsent(level, LevelSender::new).startRound();
            ServerCost.addSince(start);
        }
    }

    /** What the player was told about the level that they are in. */
    static PlayerView viewOf(ServerPlayer player, ServerLevel level) {
        LevelView current = VIEWS.get(player.getUUID());
        if (current == null || current.level != level) {
            // Clients forget all models when they change levels, so start over as well.
            current = new LevelView(level, new PlayerView());
            VIEWS.put(player.getUUID(), current);
        }
        return current.view;
    }

    @SubscribeEvent
    static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        VIEWS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            SENDERS.remove(level);
        }
    }

    @SubscribeEvent
    static void onServerStopped(ServerStoppedEvent event) {
        VIEWS.clear();
    }

    private record LevelView(ServerLevel level, PlayerView view) {}
}
