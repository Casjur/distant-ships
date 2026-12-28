package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.neoforge.event.ForgeSableSubLevelContainerReadyEvent;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import dev.ryanhcode.sable.sublevel.storage.HoldingSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.BlockSnapshot;
import io.github.casjur.distantships.model.LodAssembly;
import io.github.casjur.distantships.model.LodModelBuilder;
import io.github.casjur.distantships.model.LodModelCodec;
import io.github.casjur.distantships.model.ModelHash;
import io.github.casjur.distantships.network.LodPartMotion;
import io.github.casjur.distantships.server.ServerConfig;
import io.github.casjur.distantships.server.ServerCost;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.EventPriority;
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
public final class SubLevelRecorder implements SubLevelObserver {
    /** How long after the first change a sub-level is checked. */
    private static final int CHANGE_DELAY_TICKS = 60 * 20;

    /**
     * The same after it was split or joined with another one, because a part is shown twice or not at all until then.
     * All parts wait for this, so they change at the same time.
     */
    private static final int SPLIT_DELAY_TICKS = 20;

    /** A sub-level that is falling apart can split many times, so do not make its model more often than this then. */
    private static final int TICKS_BETWEEN_SPLIT_MODELS = 5 * 20;

    /** Copies of blocks take memory, so wait if this many models are not finished. */
    private static final int MAX_PENDING_MODELS = 20;

    /** Some changes do not cause an event, so once in a while all loaded sub-levels are checked. */
    private static final int TICKS_BETWEEN_ROUNDS = 10 * 60 * 20;

    /**
     * Makes the models. Minecraft makes and loads chunks on its own background threads, which players wait for, so do
     * not keep those busy.
     */
    static final Executor MODEL_THREAD = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Distant Ships models");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    /** How long the server may wait for models when it stops. The rest is made when the sub-levels load again. */
    private static final long MAX_NANOS_WHEN_STOPPING = TimeUnit.SECONDS.toNanos(2);

    private static final Map<ServerLevel, SubLevelRecorder> RECORDERS = new HashMap<>();

    private final ServerLevel level;
    @Nullable
    private SubLevelStore store;
    private final Set<ServerSubLevel> toCheck = new LinkedHashSet<>();
    /** The sub-levels of which the blocks may be different from those in the last model. */
    private final Set<ServerSubLevel> outdated = new HashSet<>();
    /** The changed sub-levels with the tick in which to check them, earliest first. */
    private final Map<ServerSubLevel, Integer> changed = new LinkedHashMap<>();
    /** The same for those that were split or joined, in any order. */
    private final Map<ServerSubLevel, Integer> split = new LinkedHashMap<>();
    /** The new sub-levels that wait, or have waited, for the ones that they were split from. */
    private final Set<ServerSubLevel> waited = new HashSet<>();
    private final Set<PendingModel> pending = new LinkedHashSet<>();
    private int ticksUntilNextRound = TICKS_BETWEEN_ROUNDS;
    @Nullable
    private ExistingSubLevels existing;
    @Nullable
    private MissingSubLevels missing;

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

    /**
     * Compares everything that is known about a level with Sable, and corrects it. For when files were replaced, or
     * something went wrong.
     *
     * @return the result, or null if the files of Sable are still being read
     */
    @Nullable
    public static CompletableFuture<ReloadResult> reload(ServerLevel level) {
        SubLevelRecorder recorder = RECORDERS.get(level);
        if (recorder == null) {
            return CompletableFuture.completedFuture(new ReloadResult(0, 0));
        }
        if (recorder.existing != null && !recorder.existing.isStopped()) {
            return null;
        }
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        // Some sub-levels that are not loaded are still in the memory of Sable.
        container.getHoldingChunkMap().saveAll();
        for (ServerSubLevel subLevel : container.getAllSubLevels()) {
            KnownSubLevel known = recorder.store().find(subLevel.getUniqueId());
            if (known != null) {
                known.forgetFingerprint();
            }
            recorder.outdated.add(subLevel);
            recorder.toCheck.add(subLevel);
        }
        recorder.existing = ExistingSubLevels.reload(level, recorder.store(),
                container.getAllSubLevels().stream().map(SubLevel::getUniqueId).toList());
        return recorder.existing.result();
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

        /** No chunks are loaded yet, so Sable does not write to its files. */
        @SubscribeEvent
        static void onLevelLoad(LevelEvent.Load event) {
            if (event.getLevel() instanceof ServerLevel level && RECORDERS.containsKey(level)) {
                SubLevelRecorder recorder = RECORDERS.get(level);
                recorder.existing = ExistingSubLevels.start(level, recorder.store());
            }
        }

        /** Before the store waits until everything is written. */
        @SubscribeEvent(priority = EventPriority.HIGH)
        static void onLevelUnload(LevelEvent.Unload event) {
            if (event.getLevel() instanceof ServerLevel level) {
                SubLevelRecorder recorder = RECORDERS.remove(level);
                if (recorder != null) {
                    if (recorder.existing != null) {
                        recorder.existing.stop();
                    }
                    recorder.finishAll();
                }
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
                    SubLevelRecorder recorder = RECORDERS.get(level);
                    if (plot != null && recorder != null) {
                        recorder.onBlockChanged((ServerSubLevel) plot.getSubLevel());
                    }
                    ServerCost.addSince(start);
                }
            }
        }
    }

    private void onBlockChanged(ServerSubLevel subLevel) {
        outdated.add(subLevel);
        KnownSubLevel known = store().find(subLevel.getUniqueId());
        if (known != null) {
            known.setOutdated(true);
        }
        checkLater(subLevel);
    }

    @Override
    public void onSubLevelAdded(SubLevel subLevel) {
        long start = System.nanoTime();
        // Its moving parts appear later than its blocks, so look again after a while. If it is known, the old model is
        // still right until then.
        checkLater((ServerSubLevel) subLevel);
        if (existing != null) {
            existing.skip(subLevel.getUniqueId());
        }
        KnownSubLevel known = store().find(subLevel.getUniqueId());
        if (known != null) {
            store().onLoaded(known, (ServerSubLevel) subLevel);
            if (known.isOutdated()) {
                // The server stopped before there was a new model.
                outdated.add((ServerSubLevel) subLevel);
                toCheck.add((ServerSubLevel) subLevel);
            }
        } else {
            // Its blocks may not be there yet, so wait for the next tick.
            toCheck.add((ServerSubLevel) subLevel);
        }
        ServerCost.addSince(start);
    }

    private void checkLater(ServerSubLevel subLevel) {
        changed.putIfAbsent(subLevel, level.getServer().getTickCount() + CHANGE_DELAY_TICKS);
    }

    @Override
    public void onSubLevelRemoved(SubLevel subLevel, SubLevelRemovalReason reason) {
        long start = System.nanoTime();
        toCheck.remove((ServerSubLevel) subLevel);
        changed.remove((ServerSubLevel) subLevel);
        split.remove((ServerSubLevel) subLevel);
        waited.remove((ServerSubLevel) subLevel);
        if (reason == SubLevelRemovalReason.REMOVED) {
            KnownSubLevel known = store().find(subLevel.getUniqueId());
            if (known != null && known.hasGroupSize()) {
                // Its blocks may be in another one now.
                Vector3dc center = subLevel.logicalPose().position();
                double size = known.groupSize();
                checkAroundSoon(new BoundingBox3d(center.x() - size, center.y() - size, center.z() - size,
                        center.x() + size, center.y() + size, center.z() + size), KnownSubLevel::isOutdated);
            }
            store().forget(subLevel.getUniqueId());
        } else if (isTooSmallToRemember((ServerSubLevel) subLevel)) {
            store().forget(subLevel.getUniqueId());
        } else {
            KnownSubLevel last = store().find(subLevel.getUniqueId());
            if (last == null || last.model() == null || outdated.contains(subLevel)) {
                // The last chance to notice changes until it is loaded again. Copying the blocks takes time, so this is
                // not done for every sub-level that a player flies past.
                record((ServerSubLevel) subLevel);
            }
            KnownSubLevel known = store().find(subLevel.getUniqueId());
            if (known != null && !known.hasGroupSize()) {
                // It was never checked. Without a size, it would be sent to everyone.
                known.setGroup(known.group(), ownSize(subLevel));
            }
            if (known != null) {
                // It can be teleported just before this.
                known.setPose(subLevel.logicalPose());
                known.setReach(findReach((ServerSubLevel) subLevel));
            }
            store().onUnloaded(subLevel.getUniqueId());
        }
        outdated.remove((ServerSubLevel) subLevel);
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
        if (!split.isEmpty()) {
            List<ServerSubLevel> due = split.keySet().stream().filter(subLevel -> split.get(subLevel) <= now).toList();
            due.forEach(split::remove);
            toCheck.addAll(due);
        }
        if (--ticksUntilNextRound == 0) {
            List<ServerSubLevel> all = ((ServerSubLevelContainer) container).getAllSubLevels();
            toCheck.addAll(all);
            outdated.addAll(all);
            ticksUntilNextRound = TICKS_BETWEEN_ROUNDS;
        }

        if (now % ServerConfig.TICKS_BETWEEN_UPDATES.get() == 0) {
            store().updatePoses();
        }

        if (missing == null) {
            missing = new MissingSubLevels(store(), (ServerSubLevelContainer) container, now);
        }
        missing.checkNext(now);

        if (!toCheck.isEmpty() && pending.size() < MAX_PENDING_MODELS) {
            ServerSubLevel next = toCheck.iterator().next();
            toCheck.remove(next);
            if (!next.isRemoved()) {
                check(next);
            }
        }
        ServerCost.addSince(start);
    }

    /**
     * Looks soon at the sub-levels that a new one can be split from, or that a deleted one can be joined with. Sable
     * does not tell which ones those are.
     *
     * @return the tick in which all of them are checked, or 0 if there are none
     */
    private int checkAroundSoon(BoundingBox3dc bounds, Predicate<KnownSubLevel> filter) {
        int last = 0;
        for (SubLevel other : SubLevelContainer.getContainer(level).queryIntersecting(bounds)) {
            ServerSubLevel subLevel = (ServerSubLevel) other;
            KnownSubLevel known = store().find(subLevel.getUniqueId());
            if (known != null && !subLevel.isRemoved() && filter.test(known)) {
                outdated.add(subLevel);
                int due = Math.max(level.getServer().getTickCount() + SPLIT_DELAY_TICKS,
                        known.lastModelTick() + TICKS_BETWEEN_SPLIT_MODELS);
                split.putIfAbsent(subLevel, due);
                last = Math.max(last, split.get(subLevel));
            }
        }
        return last;
    }

    /** Returns whether a new sub-level has to wait, because it was split from one that still has the old model. */
    private boolean waitForOthers(ServerSubLevel subLevel) {
        if (!waited.add(subLevel)) {
            return false;
        }
        int due = checkAroundSoon(new BoundingBox3d(subLevel.boundingBox()).expand(1), known -> true);
        if (due > 0) {
            split.put(subLevel, due);
        }
        return due > 0;
    }

    /**
     * Whether to forget a sub-level that is unloaded. It can have become smaller since the last check. Others that it
     * is connected to can be unloaded already, so those are looked up in the store.
     */
    private boolean isTooSmallToRemember(ServerSubLevel subLevel) {
        if (!isTooSmall(ownSize(subLevel))) {
            return false;
        }
        KnownSubLevel known = store().find(subLevel.getUniqueId());
        // If nothing changed, the last check was right. A dragon can have a hundred small segments that unload at once.
        return known == null || outdated.contains(subLevel) && store().isAlone(known);
    }

    /** See {@link KnownSubLevel#reach}. Sable already keeps an unloaded sub-level when it tells that it is removed. */
    private double findReach(ServerSubLevel subLevel) {
        HoldingSubLevel held = SubLevelContainer.getContainer(level).getHoldingChunkMap()
                .getHoldingSubLevel(subLevel.getUniqueId());
        if (held == null) {
            return 0;
        }
        return held.data().dependencies().stream()
                .map(store()::find)
                .filter(other -> other != null && other.hasGroupSize())
                .mapToDouble(other -> other.groupSize()
                        + other.pose().position().distance(subLevel.logicalPose().position()))
                .max().orElse(0);
    }

    private void check(ServerSubLevel subLevel) {
        KnownSubLevel known = store().find(subLevel.getUniqueId());
        boolean isOutdated = outdated.remove(subLevel);
        if (known == null) {
            // Not everything may be there yet, so the next check has to look at the blocks again.
            outdated.add(subLevel);
        }
        Collection<SubLevel> connected = SubLevelHelper.getConnectedChain(subLevel);
        double size = connected.size() == 1
                ? ownSize(subLevel) : size(connected.stream().map(SubLevel::boundingBox).toList());
        if (isTooSmall(size)) {
            store().forget(subLevel.getUniqueId());
        } else if (known != null || !waitForOthers(subLevel)) {
            waited.remove(subLevel);
            if (known == null || known.model() == null || isOutdated || !watchParts(subLevel, known)) {
                record(subLevel);
            }
            recordGroup(connected, size);
        }
    }

    private static boolean isTooSmall(double size) {
        return size < ServerConfig.MIN_SIZE.get();
    }

    /** Returns the longest side of a sub-level in blocks, however it is turned. */
    private static double ownSize(SubLevel subLevel) {
        BoundingBox3ic bounds = subLevel.getPlot().getBoundingBox();
        return ownSize(new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()),
                new BlockPos(bounds.maxX(), bounds.maxY(), bounds.maxZ()));
    }

    static double ownSize(BlockPos min, BlockPos max) {
        BlockPos size = max.subtract(min);
        return 1 + Math.max(size.getX(), Math.max(size.getY(), size.getZ()));
    }

    /** Returns the longest side of the space that connected sub-levels take up together, in blocks. */
    static double size(List<? extends BoundingBox3dc> parts) {
        BoundingBox3d bounds = new BoundingBox3d(parts.getFirst());
        parts.forEach(bounds::expandTo);
        return Math.max(bounds.maxX() - bounds.minX(),
                Math.max(bounds.maxY() - bounds.minY(), bounds.maxZ() - bounds.minZ()));
    }

    /**
     * Finds the moving parts that belong to the last model, without copying any blocks. That is enough for a sub-level
     * that was loaded again, because its blocks cannot change while it is not loaded.
     *
     * @return whether the parts match the model
     */
    private static boolean watchParts(ServerSubLevel subLevel, KnownSubLevel known) {
        BoundingBox3ic bounds = subLevel.getPlot().getBoundingBox();
        MovingParts parts = MovingParts.of(subLevel, new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()));
        if (parts.contraptions().size() != known.partMotions().size()) {
            return false;
        }
        known.setParts(parts);
        return true;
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
        int request = known.requestModel(level.getServer().getTickCount());
        long lastFingerprint = known.fingerprint();
        CompletableFuture<Result> model = CompletableFuture.supplyAsync(
                () -> makeModelIfChanged(snapshot, partSnapshots, lastFingerprint), MODEL_THREAD);
        PendingModel next = new PendingModel(subLevel, known, request, parts, motions, model);
        pending.add(next);
        model.whenCompleteAsync((result, error) -> finish(next), level.getServer());
    }

    /** Only call this when the model is ready. */
    private void finish(PendingModel done) {
        if (!pending.remove(done)) {
            return;
        }
        long start = System.nanoTime();
        try {
            Result result = done.model.join();
            if (result != null) {
                done.known.finishModel(done.request, result.fingerprint(), result.model(), result.hash(),
                        result.center(), result.radius(), done.motions);
            }
            if (!done.subLevel.isRemoved()) {
                done.known.setParts(done.request, done.parts);
            }
            if (done.known.isLastRequest(done.request) && !outdated.contains(done.subLevel)) {
                done.known.setOutdated(false);
            }
        } catch (CompletionException e) {
            DistantShips.LOGGER.error("Could not make a model of {}", done.subLevel, e);
        }
        ServerCost.addSince(start);
    }

    static void finishAll(ServerLevel level) {
        RECORDERS.get(level).finishAll();
    }

    /** Saves the last changes when the server stops, because it does not run anything for this level after that. */
    private void finishAll() {
        long end = System.nanoTime() + MAX_NANOS_WHEN_STOPPING;
        for (ServerSubLevel subLevel : List.copyOf(outdated)) {
            KnownSubLevel known = store().find(subLevel.getUniqueId());
            if (known != null && known.isOutdated() && !subLevel.isRemoved() && System.nanoTime() < end) {
                outdated.remove(subLevel);
                record(subLevel);
            }
        }
        for (PendingModel next : List.copyOf(pending)) {
            try {
                next.model.get(Math.max(0, end - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                break;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (ExecutionException e) {
                // This is logged below.
            }
            finish(next);
        }
        store().save();
    }

    /** Returns null if the blocks have not changed. */
    @Nullable
    private static Result makeModelIfChanged(
            BlockSnapshot snapshot, List<BlockSnapshot> parts, long lastFingerprint) {
        long fingerprint = snapshot.fingerprint();
        for (BlockSnapshot part : parts) {
            fingerprint = fingerprint * 31 + part.fingerprint();
        }
        if (fingerprint == lastFingerprint) {
            return null;
        }
        return makeModel(snapshot, parts, fingerprint);
    }

    static Result makeModel(BlockSnapshot snapshot, List<BlockSnapshot> parts, long fingerprint) {
        LodAssembly model = new LodAssembly(
                LodModelBuilder.build(snapshot), parts.stream().map(LodModelBuilder::build).toList());
        byte[] bytes = LodModelCodec.encode(model);
        while (bytes.length > LodModelCodec.MAX_BYTES) {
            model = model.coarser();
            bytes = LodModelCodec.encode(model);
        }
        return new Result(
                fingerprint, bytes, ModelHash.of(bytes), model.body().center(), model.body().radius());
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

    private record PendingModel(ServerSubLevel subLevel, KnownSubLevel known, int request, MovingParts parts,
            List<LodPartMotion> motions, CompletableFuture<Result> model) {}

    record Result(long fingerprint, byte[] model, ModelHash hash, Vector3dc center, double radius) {}
}
