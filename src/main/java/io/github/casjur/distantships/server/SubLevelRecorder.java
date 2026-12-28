package io.github.casjur.distantships.server;

import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.neoforge.event.ForgeSableSubLevelContainerReadyEvent;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.BlockSnapshot;
import io.github.casjur.distantships.model.LodAssembly;
import io.github.casjur.distantships.model.LodModelBuilder;
import io.github.casjur.distantships.model.LodModelCodec;
import io.github.casjur.distantships.network.LodPartMotion;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.annotation.Nullable;
import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Vector3dc;

/**
 * Keeps the {@link SubLevelStore} of a level up to date.
 *
 * <p>A sub-level is checked some time after its blocks change, so a player who is building does not cause a new model
 * for every block. At most one sub-level is checked per tick.
 */
final class SubLevelRecorder implements SubLevelObserver {
    /** How long after the first change a sub-level is checked. */
    private static final int CHANGE_DELAY_TICKS = 60 * 20;

    /** Some changes do not cause an event, so once in a while all loaded sub-levels are checked. */
    private static final int TICKS_BETWEEN_ROUNDS = 10 * 60 * 20;

    private static final Map<ServerLevel, SubLevelRecorder> RECORDERS = new HashMap<>();

    private final ServerLevel level;
    @Nullable
    private SubLevelStore store;
    private final Set<ServerSubLevel> toCheck = new LinkedHashSet<>();
    /** The changed sub-levels with the tick in which to check them, earliest first. */
    private final Map<ServerSubLevel, Integer> changed = new LinkedHashMap<>();
    private int ticksUntilNextRound = TICKS_BETWEEN_ROUNDS;

    private SubLevelRecorder(ServerLevel level) {
        this.level = level;
    }

    /** Not known from the start, because the level is still being created then. */
    private SubLevelStore store() {
        if (store == null) {
            store = SubLevelStore.get(level);
        }
        return store;
    }

    @EventBusSubscriber(modid = DistantShips.MODID)
    private static final class Events {
        @SubscribeEvent
        static void onContainerReady(ForgeSableSubLevelContainerReadyEvent event) {
            if (event.getLevel() instanceof ServerLevel level) {
                SubLevelRecorder recorder = new SubLevelRecorder(level);
                RECORDERS.put(level, recorder);
                event.getContainer().addObserver(recorder);
            }
        }

        @SubscribeEvent
        static void onLevelUnload(LevelEvent.Unload event) {
            if (event.getLevel() instanceof ServerLevel level) {
                RECORDERS.remove(level);
            }
        }

        /**
         * Practically every way to change a block notifies its neighbors. The events for placing and breaking only
         * cover players and other entities. This is called often, so it has to be fast for blocks outside sub-levels.
         */
        @SubscribeEvent(receiveCanceled = true)
        static void onNeighborNotify(BlockEvent.NeighborNotifyEvent event) {
            if (event.getLevel() instanceof ServerLevel level) {
                ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
                if (container != null && container.inBounds(event.getPos())) {
                    long start = System.nanoTime();
                    LevelPlot plot = container.getPlot(new ChunkPos(event.getPos()));
                    if (plot != null) {
                        RECORDERS.get(level).onBlocksChanged((ServerSubLevel) plot.getSubLevel());
                    }
                    ServerCost.addSince(start);
                }
            }
        }
    }

    @Override
    public void onSubLevelAdded(SubLevel subLevel) {
        long start = System.nanoTime();
        // Its moving parts appear later than its blocks, so look again after a while. If it is known, the old model is
        // still right until then.
        onBlocksChanged((ServerSubLevel) subLevel);
        if (store().find(subLevel.getUniqueId()) == null) {
            // Its blocks may not be there yet, so wait for the next tick.
            toCheck.add((ServerSubLevel) subLevel);
        }
        ServerCost.addSince(start);
    }

    private void onBlocksChanged(ServerSubLevel subLevel) {
        changed.putIfAbsent(subLevel, level.getServer().getTickCount() + CHANGE_DELAY_TICKS);
    }

    @Override
    public void onSubLevelRemoved(SubLevel subLevel, SubLevelRemovalReason reason) {
        long start = System.nanoTime();
        toCheck.remove((ServerSubLevel) subLevel);
        changed.remove((ServerSubLevel) subLevel);
        if (reason == SubLevelRemovalReason.REMOVED) {
            store().forget(subLevel.getUniqueId());
        } else if (store().find(subLevel.getUniqueId()) != null || !isTooSmall(size(subLevel))) {
            // The last chance to notice changes until it is loaded again.
            record((ServerSubLevel) subLevel);
            KnownSubLevel known = store().find(subLevel.getUniqueId());
            if (known != null && !known.hasGroupSize()) {
                // It was never checked. Without a size, it would be sent to everyone.
                known.setGroup(known.group(), size(subLevel));
            }
            store().onUnloaded(subLevel.getUniqueId());
        }
        ServerCost.addSince(start);
    }

    @Override
    public void tick(SubLevelContainer container) {
        long start = System.nanoTime();
        int now = level.getServer().getTickCount();
        while (!changed.isEmpty() && changed.values().iterator().next() <= now) {
            ServerSubLevel subLevel = changed.keySet().iterator().next();
            changed.remove(subLevel);
            toCheck.add(subLevel);
        }
        if (--ticksUntilNextRound == 0) {
            toCheck.addAll(((ServerSubLevelContainer) container).getAllSubLevels());
            ticksUntilNextRound = TICKS_BETWEEN_ROUNDS;
        }

        if (now % LodSender.TICKS_BETWEEN_UPDATES == 0) {
            store().updatePoses((ServerSubLevelContainer) container);
        }

        if (!toCheck.isEmpty()) {
            ServerSubLevel next = toCheck.iterator().next();
            toCheck.remove(next);
            if (!next.isRemoved()) {
                check(next);
            }
        }
        ServerCost.addSince(start);
    }

    private void check(ServerSubLevel subLevel) {
        Collection<SubLevel> connected = SubLevelHelper.getConnectedChain(subLevel);
        double size = size(connected.toArray(SubLevel[]::new));
        if (isTooSmall(size)) {
            store().forget(subLevel.getUniqueId());
        } else {
            record(subLevel);
            recordGroup(connected, size);
        }
    }

    private static boolean isTooSmall(double size) {
        return size < ServerConfig.MIN_SIZE.get();
    }

    /** Returns the longest side of the space that the sub-levels take up together, in blocks. */
    private static double size(SubLevel... subLevels) {
        BoundingBox3d bounds = new BoundingBox3d(subLevels[0].boundingBox());
        for (SubLevel subLevel : subLevels) {
            bounds.expandTo(subLevel.boundingBox());
        }
        return Math.max(bounds.maxX() - bounds.minX(),
                Math.max(bounds.maxY() - bounds.minY(), bounds.maxZ() - bounds.minZ()));
    }

    private void record(ServerSubLevel subLevel) {
        BlockSnapshot snapshot = BlockSnapshot.of(subLevel);
        if (snapshot.sections().isEmpty()) {
            return;
        }

        KnownSubLevel known = store().update(subLevel);
        MovingParts parts = MovingParts.of(subLevel, snapshot.min());
        List<BlockSnapshot> partSnapshots = parts.blocks();
        List<LodPartMotion> motions = parts.motions();
        int request = known.requestModel();
        long lastFingerprint = known.fingerprint();
        CompletableFuture
                .supplyAsync(() -> makeModel(snapshot, partSnapshots, lastFingerprint), Util.backgroundExecutor())
                .thenAcceptAsync(result -> {
                    long start = System.nanoTime();
                    if (result != null) {
                        known.finishModel(request, result.fingerprint(), result.model(), result.center(),
                                result.radius(), motions);
                    }
                    if (!subLevel.isRemoved()) {
                        known.setParts(request, parts);
                    }
                    ServerCost.addSince(start);
                }, level.getServer())
                .exceptionally(error -> {
                    DistantShips.LOGGER.error("Could not make a model of {}", subLevel, error);
                    return null;
                });
    }

    /** Returns null if the blocks have not changed. */
    @Nullable
    private static Result makeModel(BlockSnapshot snapshot, List<BlockSnapshot> parts, long lastFingerprint) {
        long fingerprint = snapshot.fingerprint();
        for (BlockSnapshot part : parts) {
            fingerprint = fingerprint * 31 + part.fingerprint();
        }
        if (fingerprint == lastFingerprint) {
            return null;
        }
        LodAssembly model = new LodAssembly(
                LodModelBuilder.build(snapshot), parts.stream().map(LodModelBuilder::build).toList());
        byte[] bytes = LodModelCodec.encode(model);
        while (bytes.length > LodModelCodec.MAX_BYTES) {
            model = model.coarser();
            bytes = LodModelCodec.encode(model);
        }
        return new Result(fingerprint, bytes, model.body().center(), model.body().radius());
    }

    /** Gives all sub-levels that are connected to each other the same group. */
    private void recordGroup(Collection<SubLevel> connected, double size) {
        UUID group = connected.stream().map(SubLevel::getUniqueId).min(UUID::compareTo).orElseThrow();
        for (SubLevel member : connected) {
            KnownSubLevel known = store().find(member.getUniqueId());
            if (known != null) {
                known.setGroup(group, size);
            }
        }
    }

    private record Result(long fingerprint, byte[] model, Vector3dc center, double radius) {}
}
