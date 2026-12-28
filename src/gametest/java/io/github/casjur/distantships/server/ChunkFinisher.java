package io.github.casjur.distantships.server;

import io.github.casjur.distantships.DistantShips;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/**
 * Unloads all chunks when a world is closed, just before Minecraft does. Minecraft keeps trying to unload a chunk that
 * is still being generated, without ever doing the work that finishes it, so the game can hang while it saves the
 * world. That also happens with everything of this mod turned off.
 *
 * <p>This is not part of the released mod.
 */
@EventBusSubscriber(modid = DistantShips.MODID)
final class ChunkFinisher {
    private static final long MAX_NANOS = 60_000_000_000L;
    /** Short, because while chunks are not finished, all of this time is wasted on trying to unload them. */
    private static final long NANOS_PER_ROUND = 2_000_000;

    private ChunkFinisher() {}

    /** Last, because a load test first has to remove its players. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    static void onServerStopping(ServerStoppingEvent event) {
        MinecraftServer server = event.getServer();
        // Removes players who just disconnected, because they still keep chunks loaded.
        server.getConnection().tick();
        long start = System.nanoTime();
        while (hasWork(server) && System.nanoTime() - start < MAX_NANOS) {
            for (ServerLevel level : server.getAllLevels()) {
                ServerChunkCache chunks = level.getChunkSource();
                long roundStart = System.nanoTime();
                BooleanSupplier hasTime = () -> System.nanoTime() - roundStart < NANOS_PER_ROUND;
                chunks.removeTicketsOnClosing();
                chunks.tick(hasTime, false);
                while (chunks.pollTask()) {
                    // This is the work that finishes chunks.
                }
            }
        }
        DistantShips.LOGGER.info("Finished chunks in {} ms", (System.nanoTime() - start) / 1_000_000);
    }

    private static boolean hasWork(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getChunkSource().chunkMap.hasWork()) {
                return true;
            }
        }
        return false;
    }
}
