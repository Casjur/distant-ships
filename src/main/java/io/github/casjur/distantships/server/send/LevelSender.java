package io.github.casjur.distantships.server.send;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.network.LodSubLevelPayload;
import io.github.casjur.distantships.server.ServerConfig;
import io.github.casjur.distantships.server.ServerCost;
import io.github.casjur.distantships.server.record.SubLevelChanges;
import io.github.casjur.distantships.server.record.SubLevelStore;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Sends the sub-levels of one level to its players, in rounds.
 *
 * <p>The server thread only collects what changed and where the players are. Finding out what to send happens on
 * another thread. A round only starts when the last one is finished, so if the server is too busy, players get fewer
 * updates and no work piles up.
 */
final class LevelSender {
    private final ServerLevel level;
    /** Only used by the rounds. */
    private final SubLevelIndex index = new SubLevelIndex();
    /** Whether the index has missed changes. Not only at the start, but also when something went wrong. */
    private volatile boolean isIndexOutdated = true;
    private CompletableFuture<Void> round = CompletableFuture.completedFuture(null);

    LevelSender(ServerLevel level) {
        this.level = level;
    }

    /** Has to be called on the server thread. */
    void startRound() {
        if (!round.isDone()) {
            return;
        }
        List<Viewer> viewers = level.players().stream()
                .filter(player -> player.connection.hasChannel(LodSubLevelPayload.TYPE))
                .map(player -> new Viewer(player, player.position(),
                        LodSender.viewOf(player, level)))
                .toList();
        if (viewers.isEmpty()) {
            return;
        }
        SubLevelStore store = SubLevelStore.get(level);
        SubLevelChanges newChanges = store.takeChanges();
        SubLevelChanges changes = isIndexOutdated ? store.all() : newChanges;
        int maxDistance = ServerConfig.MAX_DISTANCE.get();
        int maxModelBytes = ServerConfig.MODEL_KILOBYTES_PER_SECOND.get() * 1024
                * ServerConfig.TICKS_BETWEEN_UPDATES.get() / SharedConstants.TICKS_PER_SECOND;
        round = CompletableFuture.runAsync(() -> {
            long start = System.nanoTime();
            isIndexOutdated = true;
            index.apply(changes);
            isIndexOutdated = false;
            for (Viewer viewer : viewers) {
                viewer.view.update(index, viewer.position, maxDistance, maxModelBytes,
                        payload -> PacketDistributor.sendToPlayer(viewer.player, payload));
            }
            ServerCost.addBackgroundSince(start);
        }, Util.backgroundExecutor()).exceptionally(error -> {
            DistantShips.LOGGER.error("Could not send sub-levels to players", error);
            return null;
        });
    }

    private record Viewer(ServerPlayer player, Vec3 position, PlayerView view) {}
}
