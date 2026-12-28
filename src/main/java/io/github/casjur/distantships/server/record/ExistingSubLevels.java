package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.util.SableNBTUtils;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.BlockSnapshot;
import io.github.casjur.distantships.server.ServerConfig;
import io.github.casjur.distantships.server.ServerCost;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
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
 * level. Moving parts, such as propellers, are only known after a sub-level was loaded.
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
    /** What is known already, or was loaded in the meantime. The files can be outdated then. */
    private final Set<UUID> skipped = ConcurrentHashMap.newKeySet();
    private volatile boolean isStopped;
    private int found;

    private ExistingSubLevels(ServerLevel level, SubLevelStore store, List<SableRegion> regions) {
        this.level = level;
        this.store = store;
        this.regions = new ArrayDeque<>(regions);
        firstPlot = new Vector2i(SubLevelContainer.getContainer(level).getOrigin());
        lowestSection = level.getMinSection();
        minSize = ServerConfig.MIN_SIZE.get();
        store.subLevels().forEach(subLevel -> skipped.add(subLevel.id()));
    }

    /** Returns null if there is nothing to do. Has to be called before Sable can write to its files. */
    @Nullable
    static ExistingSubLevels start(ServerLevel level, SubLevelStore store) {
        if (!ServerConfig.READ_EXISTING.get() || store.isExistingRead()) {
            return null;
        }
        long start = System.nanoTime();
        Path world = level.getServer().getWorldPath(LevelResource.ROOT);
        List<SableRegion> regions;
        try {
            regions = SableRegion.readAll(
                    DimensionType.getStorageFolder(level.dimension(), world).resolve(FOLDER));
        } catch (IOException e) {
            DistantShips.LOGGER.error("Could not read the files of Sable, so existing sub-levels stay unknown", e);
            return null;
        }
        if (!regions.isEmpty()) {
            DistantShips.LOGGER.info("Read {} KB from the files of Sable for {} in {} ms",
                    regions.stream().mapToLong(SableRegion::size).sum() / 1024, level.dimension().location(),
                    (System.nanoTime() - start) / 1_000_000);
        }
        ExistingSubLevels existing = new ExistingSubLevels(level, store, regions);
        existing.findNext();
        return existing;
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
        CompletableFuture.supplyAsync(this::readNextChunk, SubLevelRecorder.MODEL_THREAD)
                .thenAcceptAsync(this::add, level.getServer())
                .exceptionally(error -> {
                    // Also when an update of Sable has changed what this uses.
                    DistantShips.LOGGER.error("Could not find all sub-levels in the files of Sable", error);
                    return null;
                });
    }

    /** Has to be called on the server thread. */
    private void add(@Nullable List<SavedSubLevel> subLevels) {
        if (isStopped) {
            return;
        }
        long start = System.nanoTime();
        if (subLevels == null) {
            stop();
            store.finishExisting();
            if (found > 0) {
                DistantShips.LOGGER.info("Found {} sub-levels in the files of Sable for {}",
                        found, level.dimension().location());
            }
        } else {
            for (SavedSubLevel subLevel : subLevels) {
                if (skipped.add(subLevel.id())) {
                    store.addExisting(subLevel);
                    found++;
                }
            }
            findNext();
        }
        ServerCost.addSince(start);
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

    private static List<CompoundTag> readChunk(SableRegion region, int index) {
        List<CompoundTag> tags = new ArrayList<>();
        try {
            for (int pointer : region.readChunk(index)) {
                try {
                    CompoundTag tag = region.readSubLevel(pointer);
                    if (tag != null) {
                        tags.add(tag);
                    }
                } catch (IOException | RuntimeException e) {
                    DistantShips.LOGGER.warn("Could not read a sub-level from the files of Sable", e);
                }
            }
        } catch (IOException | RuntimeException e) {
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
            double size = SubLevelRecorder.size(group.stream().filter(bounds::containsKey).map(bounds::get).toList());
            if (size < minSize) {
                continue;
            }
            try {
                SavedSubLevel subLevel = makeModel(tag, id, group.stream().min(UUID::compareTo).orElseThrow(), size);
                if (subLevel != null) {
                    subLevels.add(subLevel);
                }
            } catch (RuntimeException e) {
                DistantShips.LOGGER.warn("Could not make a model of sub-level {} from the files of Sable", id, e);
            }
        }
        return subLevels;
    }

    @Nullable
    private SavedSubLevel makeModel(CompoundTag tag, UUID id, UUID group, double size) {
        Pose3d pose = SableNBTUtils.readPose3d(tag.getCompound("pose"));
        CompoundTag plot = tag.getCompound("plot");
        BlockSnapshot snapshot = readBlocks(plot, firstPlot, lowestSection);
        if (snapshot.sections().isEmpty() || !pose.position().isFinite() || !pose.rotationPoint().isFinite()) {
            return null;
        }
        SubLevelRecorder.Result model = SubLevelRecorder.makeModel(snapshot, List.of(), 0);
        return new SavedSubLevel(
                id, group, size, size, pose, false, model.model(), new Vector3d(model.center()), model.radius(),
                List.of());
    }

    static BlockSnapshot readBlocks(CompoundTag plot, Vector2i firstPlot, int lowestSection) {
        int plotSize = plot.getInt("log_size");
        ChunkPos firstChunk = new ChunkPos(
                plot.getInt("plot_x") + firstPlot.x << plotSize, plot.getInt("plot_z") + firstPlot.y << plotSize);
        return BlockSnapshot.ofSaved(plot, firstChunk, lowestSection);
    }
}
