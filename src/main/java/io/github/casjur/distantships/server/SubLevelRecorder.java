package io.github.casjur.distantships.server;

import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.neoforge.event.ForgeSableSubLevelContainerReadyEvent;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.BlockSnapshot;
import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodModelBuilder;
import io.github.casjur.distantships.model.LodModelCodec;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.annotation.Nullable;
import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.joml.Vector3dc;

/**
 * Keeps the {@link SubLevelStore} of a level up to date.
 *
 * <p>Sable does not tell when the blocks of a sub-level change. Instead, all loaded sub-levels are checked in turn,
 * at most one per tick, so the work per tick does not grow with the number of sub-levels.
 */
final class SubLevelRecorder implements SubLevelObserver {
    /** The shortest time between two checks of the same sub-level. */
    private static final int TICKS_BETWEEN_ROUNDS = 30 * 20;

    private final ServerLevel level;
    private final Deque<ServerSubLevel> toCheck = new ArrayDeque<>();
    private int ticksUntilNextRound = TICKS_BETWEEN_ROUNDS;

    private SubLevelRecorder(ServerLevel level) {
        this.level = level;
    }

    @EventBusSubscriber(modid = DistantShips.MODID)
    private static final class Events {
        @SubscribeEvent
        static void onContainerReady(ForgeSableSubLevelContainerReadyEvent event) {
            if (event.getLevel() instanceof ServerLevel level) {
                event.getContainer().addObserver(new SubLevelRecorder(level));
            }
        }
    }

    @Override
    public void onSubLevelAdded(SubLevel subLevel) {
        // Its blocks may not be there yet, so wait for the next tick.
        toCheck.addFirst((ServerSubLevel) subLevel);
    }

    @Override
    public void onSubLevelRemoved(SubLevel subLevel, SubLevelRemovalReason reason) {
        toCheck.remove((ServerSubLevel) subLevel);
        if (reason == SubLevelRemovalReason.REMOVED) {
            SubLevelStore.get(level).forget(subLevel.getUniqueId());
        } else {
            // The last chance to notice changes until it is loaded again.
            record((ServerSubLevel) subLevel);
        }
    }

    @Override
    public void tick(SubLevelContainer container) {
        if (ticksUntilNextRound > 0) {
            ticksUntilNextRound--;
        }
        if (toCheck.isEmpty() && ticksUntilNextRound == 0) {
            toCheck.addAll(((ServerSubLevelContainer) container).getAllSubLevels());
            ticksUntilNextRound = TICKS_BETWEEN_ROUNDS;
        }

        if (level.getServer().getTickCount() % LodSender.TICKS_BETWEEN_UPDATES == 0) {
            SubLevelStore.get(level).updatePoses((ServerSubLevelContainer) container);
        }

        ServerSubLevel next = toCheck.poll();
        if (next != null && !next.isRemoved()) {
            record(next);
            recordGroup(next);
        }
    }

    private void record(ServerSubLevel subLevel) {
        BlockSnapshot snapshot = BlockSnapshot.of(subLevel);
        if (snapshot.sections().isEmpty()) {
            return;
        }

        KnownSubLevel known = SubLevelStore.get(level).update(subLevel);
        int request = known.requestModel();
        long lastFingerprint = known.fingerprint();
        CompletableFuture
                .supplyAsync(() -> makeModel(snapshot, lastFingerprint), Util.backgroundExecutor())
                .thenAcceptAsync(result -> {
                    if (result != null) {
                        known.finishModel(request, result.fingerprint(), result.model(), result.center(),
                                result.radius());
                        SubLevelStore.get(level).setDirty();
                    }
                }, level.getServer())
                .exceptionally(error -> {
                    DistantShips.LOGGER.error("Could not make a model of {}", subLevel, error);
                    return null;
                });
    }

    /** Returns null if the blocks have not changed. */
    @Nullable
    private static Result makeModel(BlockSnapshot snapshot, long lastFingerprint) {
        long fingerprint = snapshot.fingerprint();
        if (fingerprint == lastFingerprint) {
            return null;
        }
        LodModel model = LodModelBuilder.build(snapshot);
        byte[] bytes = LodModelCodec.encode(model);
        while (bytes.length > LodModelCodec.MAX_BYTES) {
            model = model.coarser();
            bytes = LodModelCodec.encode(model);
        }
        return new Result(fingerprint, bytes, model.center(), model.radius());
    }

    /** Gives all sub-levels that are connected to this one the same group, and measures the whole group. */
    private void recordGroup(ServerSubLevel subLevel) {
        SubLevelStore store = SubLevelStore.get(level);
        Collection<SubLevel> connected = SubLevelHelper.getConnectedChain(subLevel);
        UUID group = connected.stream().map(SubLevel::getUniqueId).min(UUID::compareTo).orElseThrow();

        BoundingBox3d bounds = new BoundingBox3d(subLevel.boundingBox());
        connected.forEach(member -> bounds.expandTo(member.boundingBox()));
        double size = Math.max(bounds.maxX() - bounds.minX(),
                Math.max(bounds.maxY() - bounds.minY(), bounds.maxZ() - bounds.minZ()));

        for (SubLevel member : connected) {
            KnownSubLevel known = store.find(member.getUniqueId());
            if (known != null) {
                known.setGroup(group, size);
            }
        }
    }

    private record Result(long fingerprint, byte[] model, Vector3dc center, double radius) {}
}
