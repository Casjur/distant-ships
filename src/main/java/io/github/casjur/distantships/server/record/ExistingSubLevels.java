package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.util.SableNBTUtils;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.BlockSnapshot;
import io.github.casjur.distantships.model.LodAssembly;
import io.github.casjur.distantships.model.LodModelCodec;
import io.github.casjur.distantships.model.SavedBlocks;
import io.github.casjur.distantships.server.ServerConfig;
import io.github.casjur.distantships.server.ServerCost;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import org.joml.Vector2i;
import org.joml.Vector3d;

/**
 * Finds the sub-levels that existed before this mod was installed, in the files of Sable. This is done once for each
 * level, and when an operator asks for it. Moving parts, such as propellers, are only known after a sub-level was
 * loaded.
 *
 * <p>The files are read while the server starts. Making the models takes longer, so that happens on the thread for
 * models while people can play already, one chunk with sub-levels at a time. Other models can be made in between.
 */
final class ExistingSubLevels {
    private static final String FOLDER = "sublevels";

    private final ServerLevel level;
    private final SubLevelStore store;
    private final Vector2i firstPlot;
    private final int lowestSection;
    private final int minSize;
    /** Only used on the thread for models, like the index. */
    private final Queue<SableRegion> regions;
    private int nextChunk;
    /** What was known or loaded before its turn, so the files can be outdated, and what was found. */
    private final Set<UUID> skipped = ConcurrentHashMap.newKeySet();
    /** What was known before a reload, by id. */
    private final Map<UUID, SavedSubLevel> last;
    private final CompletableFuture<ReloadResult> result = new CompletableFuture<>();
    private volatile boolean isStopped;
    /** Whether something in the files could not be read. */
    private volatile boolean isIncomplete;
    private int found;

    private ExistingSubLevels(ServerLevel level, SubLevelStore store, List<SableRegion> regions,
            Collection<UUID> skipped, Map<UUID, SavedSubLevel> last) {
        this.level = level;
        this.store = store;
        this.regions = new ArrayDeque<>(regions);
        firstPlot = new Vector2i(SubLevelContainer.getContainer(level).getOrigin());
        lowestSection = level.getMinSection();
        minSize = ServerConfig.MIN_SIZE.get();
        this.skipped.addAll(skipped);
        this.last = last;
    }

    /** Returns null if there is nothing to do. Has to be called before Sable can write to its files. */
    @Nullable
    static ExistingSubLevels start(ServerLevel level, SubLevelStore store) {
        if (!ServerConfig.READ_EXISTING.get() || store.isExistingRead()) {
            return null;
        }
        long start = System.nanoTime();
        List<SableRegion> regions;
        try {
            regions = SableRegion.readAll(folder(level));
        } catch (IOException e) {
            DistantShips.LOGGER.error("Could not read the files of Sable, so existing sub-levels stay unknown", e);
            return null;
        }
        if (!regions.isEmpty()) {
            DistantShips.LOGGER.info("Read {} KB from the files of Sable for {} in {} ms",
                    regions.stream().mapToLong(SableRegion::size).sum() / 1024, level.dimension().location(),
                    (System.nanoTime() - start) / 1_000_000);
        }
        ExistingSubLevels existing = new ExistingSubLevels(level, store, regions,
                store.subLevels().stream().map(KnownSubLevel::id).toList(), Map.of());
        existing.findNext();
        return existing;
    }

    /**
     * Reads everything again while people are playing, and forgets what does not exist any more. Sable only writes to
     * its files when the world is saved, so do that first.
     */
    static ExistingSubLevels reload(ServerLevel level, SubLevelStore store, Collection<UUID> loaded) {
        Map<UUID, SavedSubLevel> last = store.subLevels().stream()
                .collect(Collectors.toMap(KnownSubLevel::id, KnownSubLevel::toSaved));
        ExistingSubLevels existing = new ExistingSubLevels(level, store, List.of(), loaded, last);
        Path folder = folder(level);
        CompletableFuture.runAsync(() -> {
            try {
                existing.regions.addAll(SableRegion.readAll(folder));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, ModelMaker.THREAD).thenRunAsync(existing::findNext, level.getServer())
                .exceptionally(existing::fail);
        return existing;
    }

    private static Path folder(ServerLevel level) {
        Path world = level.getServer().getWorldPath(LevelResource.ROOT);
        return DimensionType.getStorageFolder(level.dimension(), world).resolve(FOLDER);
    }

    CompletableFuture<ReloadResult> result() {
        return result;
    }

    boolean isStopped() {
        return isStopped;
    }

    /** Has to be called when a sub-level is loaded, because it can change or be deleted from then on. */
    void skip(UUID id) {
        if (!isStopped) {
            skipped.add(id);
        }
    }

    void stop() {
        isStopped = true;
        skipped.clear();
    }

    private void findNext() {
        CompletableFuture.supplyAsync(this::readNextChunk, ModelMaker.THREAD)
                .thenAcceptAsync(this::add, level.getServer())
                .exceptionally(this::fail);
    }

    /** Also when an update of Sable has changed what this uses. Everything that is known stays. */
    @Nullable
    private Void fail(Throwable error) {
        DistantShips.LOGGER.error("Could not find all sub-levels in the files of Sable", error);
        isStopped = true;
        result.completeExceptionally(error);
        return null;
    }

    /** Has to be called on the server thread. */
    private void add(@Nullable List<SavedSubLevel> subLevels) {
        if (isStopped) {
            return;
        }
        long start = System.nanoTime();
        if (subLevels == null) {
            int forgotten = forgetOthers();
            stop();
            store.finishExisting();
            if (found > 0) {
                DistantShips.LOGGER.info("Found {} sub-levels in the files of Sable for {}",
                        found, level.dimension().location());
            }
            result.complete(new ReloadResult(found, forgotten));
        } else {
            for (SavedSubLevel subLevel : subLevels) {
                if (skipped.add(subLevel.id())) {
                    KnownSubLevel known = store.find(subLevel.id());
                    if (known == null || !known.isSame(subLevel)) {
                        store.addExisting(subLevel);
                    }
                    found++;
                }
            }
            findNext();
        }
        ServerCost.addSince(start);
    }

    /** Forgets what was known before a reload and does not exist any more. Returns how many there were. */
    private int forgetOthers() {
        List<UUID> others = last.keySet().stream()
                .filter(id -> !skipped.contains(id) && store.find(id) != null)
                .toList();
        if (isIncomplete || found == 0) {
            // Maybe they exist, but could not be read.
            return 0;
        }
        others.forEach(store::forget);
        return others.size();
    }

    /** Returns null if there are no more chunks with sub-levels. */
    @Nullable
    private List<SavedSubLevel> readNextChunk() {
        while (!regions.isEmpty() && !isStopped) {
            SableRegion region = regions.element();
            while (nextChunk < SableRegion.ENTRIES) {
                List<CompoundTag> tags = readChunk(region, nextChunk++);
                if (!tags.isEmpty()) {
                    return makeModels(tags);
                }
            }
            regions.remove();
            nextChunk = 0;
        }
        return null;
    }

    private List<CompoundTag> readChunk(SableRegion region, int index) {
        List<CompoundTag> tags = new ArrayList<>();
        try {
            for (int pointer : region.readChunk(index)) {
                try {
                    CompoundTag tag = region.readSubLevel(pointer);
                    if (tag != null) {
                        tags.add(tag);
                    }
                } catch (IOException | RuntimeException e) {
                    isIncomplete = true;
                    DistantShips.LOGGER.warn("Could not read a sub-level from the files of Sable", e);
                }
            }
        } catch (IOException | RuntimeException e) {
            isIncomplete = true;
            DistantShips.LOGGER.warn("Could not read a chunk from the files of Sable", e);
        }
        return tags;
    }

    /** Sable always saves sub-levels that are connected to each other in the same chunk. */
    private List<SavedSubLevel> makeModels(List<CompoundTag> tags) {
        Map<UUID, BoundingBox3d> bounds = tags.stream().collect(Collectors.toMap(tag -> tag.getUUID("uuid"),
                tag -> SableNBTUtils.readBoundingBox(tag.getCompound("world_bounds")), (first, second) -> first));
        List<SavedSubLevel> subLevels = new ArrayList<>();
        for (CompoundTag tag : tags) {
            UUID id = tag.getUUID("uuid");
            if (isStopped || skipped.contains(id)) {
                continue;
            }
            List<UUID> group = new ArrayList<>(List.of(id));
            tag.getList("loading_dependencies", Tag.TAG_INT_ARRAY)
                    .forEach(other -> group.add(NbtUtils.loadUUID(other)));
            List<BoundingBox3d> parts = group.stream().distinct().filter(bounds::containsKey).map(bounds::get).toList();
            double groupSize = parts.size() == 1 ? 0 : SubLevelSize.ofSpaces(parts);
            try {
                SavedSubLevel subLevel = makeModel(
                        tag, id, group.stream().min(UUID::compareTo).orElseThrow(), groupSize);
                if (subLevel != null) {
                    subLevels.add(subLevel);
                }
            } catch (RuntimeException e) {
                isIncomplete = true;
                DistantShips.LOGGER.warn("Could not make a model of sub-level {} from the files of Sable", id, e);
            }
        }
        return subLevels;
    }

    /**
     * Returns null if it should be ignored.
     *
     * @param groupSize the size of everything that it touches together, or 0 if that is nothing
     */
    @Nullable
    private SavedSubLevel makeModel(CompoundTag tag, UUID id, UUID group, double groupSize) {
        Pose3d pose = SableNBTUtils.readPose3d(tag.getCompound("pose"));
        CompoundTag plot = tag.getCompound("plot");
        BlockSnapshot snapshot = readBlocks(plot, firstPlot, lowestSection);
        if (snapshot.sections().isEmpty() || !pose.position().isFinite() || !pose.rotationPoint().isFinite()) {
            return null;
        }
        SavedSubLevel known = last.get(id);
        double ownSize = SubLevelSize.of(snapshot.min(), snapshot.max());
        double size = Math.max(ownSize, groupSize);
        // Debris can touch something larger without being a part of it. When reading again, the list tells that.
        boolean isDebris = ownSize < minSize && !last.isEmpty() && known == null;
        if (size < minSize || isDebris) {
            return null;
        }
        ModelMaker.Result model = ModelMaker.make(snapshot, List.of(), 0);
        boolean isSame = known != null && known.model() != null && hasSameBody(known.model(), model.model());
        return new SavedSubLevel(
                id, group, size, size, pose, false, isSame ? known.model() : model.model(),
                new Vector3d(model.center()), model.radius(), isSame ? known.partMotions() : List.of());
    }

    /** Then the known model is better, because it can also have moving parts. */
    static boolean hasSameBody(byte[] known, byte[] withoutParts) {
        try {
            LodAssembly model = LodModelCodec.decode(known, BuiltInRegistries.BLOCK.asLookup());
            return Arrays.equals(LodModelCodec.encode(new LodAssembly(model.body(), List.of())), withoutParts);
        } catch (IOException | RuntimeException e) {
            // It is damaged, which can be the reason for the reload.
            return false;
        }
    }

    static BlockSnapshot readBlocks(CompoundTag plot, Vector2i firstPlot, int lowestSection) {
        int plotSize = plot.getInt("log_size");
        ChunkPos firstChunk = new ChunkPos(
                plot.getInt("plot_x") + firstPlot.x << plotSize, plot.getInt("plot_z") + firstPlot.y << plotSize);
        return SavedBlocks.read(plot, firstChunk, lowestSection);
    }
}
