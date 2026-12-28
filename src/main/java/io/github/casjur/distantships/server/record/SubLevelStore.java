package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.server.ServerCost;
import io.github.casjur.distantships.server.send.PlayerView;
import io.github.casjur.distantships.server.send.SubLevelIndex;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Vector3dc;

/**
 * All sub-levels in a level that the server knows about, saved with the world. Only use it on the server thread.
 *
 * <p>There is a file for each area of the level, and only files with changes are written. A sub-level stays in the file
 * of the area where it was first seen, because moving it to another file could lose it in a crash.
 */
public final class SubLevelStore {
    private static final String FOLDER = "distantships";
    private static final int FILE_BLOCKS = 512;

    /**
     * How long an unloaded sub-level stays active, so everyone can get its last model and position. Has to be longer
     * than {@link PlayerView} waits before it sends a new model of something far away.
     */
    private static final int ACTIVE_TICKS_AFTER_UNLOAD = 6 * 60 * 20;

    private static final Map<ServerLevel, SubLevelStore> STORES = new HashMap<>();

    private final ServerLevel level;
    private final SubLevelFiles files;
    private final Map<UUID, KnownSubLevel> subLevels = new HashMap<>();
    private final Map<String, Set<KnownSubLevel>> subLevelsByFile = new HashMap<>();
    private final Set<String> changedFiles = new HashSet<>();
    private final Map<KnownSubLevel, ServerSubLevel> loaded = new LinkedHashMap<>();
    /** The sub-levels with the tick in which they were unloaded, earliest first. */
    private final Map<KnownSubLevel, Integer> recentlyUnloaded = new LinkedHashMap<>();

    /** What changed since the last call of {@link #takeChanges}. */
    private final Set<KnownSubLevel> changed = new LinkedHashSet<>();
    private final IntList removed = new IntArrayList();
    private boolean isActiveChanged = true;

    private int nextNetworkId;

    private SubLevelStore(ServerLevel level) {
        this.level = level;
        Path world = level.getServer().getWorldPath(LevelResource.ROOT);
        files = new SubLevelFiles(
                DimensionType.getStorageFolder(level.dimension(), world).resolve("data").resolve(FOLDER));
    }

    @EventBusSubscriber(modid = DistantShips.MODID)
    private static final class Events {
        /** Reads the files now, so that does not happen while people are playing. */
        @SubscribeEvent
        static void onLevelLoad(LevelEvent.Load event) {
            if (event.getLevel() instanceof ServerLevel level) {
                get(level);
            }
        }

        @SubscribeEvent
        static void onLevelSave(LevelEvent.Save event) {
            if (event.getLevel() instanceof ServerLevel level && STORES.containsKey(level)) {
                STORES.get(level).save();
            }
        }

        @SubscribeEvent
        static void onLevelUnload(LevelEvent.Unload event) {
            if (event.getLevel() instanceof ServerLevel level && STORES.containsKey(level)) {
                STORES.remove(level).files.waitForWrites();
            }
        }
    }

    public static SubLevelStore get(ServerLevel level) {
        SubLevelStore store = STORES.get(level);
        if (store == null) {
            store = read(level);
            STORES.put(level, store);
        }
        return store;
    }

    /** Makes a new store from the files. Only for {@link #get} and tests. */
    public static SubLevelStore read(ServerLevel level) {
        SubLevelStore store = new SubLevelStore(level);
        store.files.readAll().forEach((file, saved) -> saved.forEach(subLevel -> {
            if (store.subLevels.containsKey(subLevel.id())) {
                // It was forgotten and found again elsewhere, and only one of the files was written before a crash.
                store.changedFiles.add(file);
            } else {
                store.add(file, subLevel);
            }
        }));
        return store;
    }

    public Collection<KnownSubLevel> subLevels() {
        return Collections.unmodifiableCollection(subLevels.values());
    }

    @Nullable
    public KnownSubLevel find(UUID id) {
        return subLevels.get(id);
    }

    /** Notices which loaded sub-levels, or parts of them, have moved. */
    void updatePoses() {
        loaded.forEach((known, subLevel) -> {
            known.setPose(subLevel.logicalPose());
            known.updateParts();
        });
        int now = level.getServer().getTickCount();
        isActiveChanged |= recentlyUnloaded.values().removeIf(tick -> now - tick > ACTIVE_TICKS_AFTER_UNLOAD);
    }

    /** Everything that changed since the last call. */
    public SubLevelChanges takeChanges() {
        SubLevelChanges changes = new SubLevelChanges(false, changed.stream().map(KnownSubLevel::state).toList(),
                new IntArrayList(removed), isActiveChanged ? activeIds() : null);
        changed.clear();
        removed.clear();
        isActiveChanged = false;
        return changes;
    }

    /** Everything that is known now, for a {@link SubLevelIndex} that is new or has missed changes. */
    public SubLevelChanges all() {
        return new SubLevelChanges(true,
                subLevels.values().stream().map(KnownSubLevel::state).toList(), IntList.of(), activeIds());
    }

    private IntSet activeIds() {
        IntSet active = new IntOpenHashSet(loaded.size() + recentlyUnloaded.size());
        loaded.keySet().forEach(subLevel -> active.add(subLevel.networkId()));
        recentlyUnloaded.keySet().forEach(subLevel -> active.add(subLevel.networkId()));
        return active;
    }

    public int loadedCount() {
        return loaded.size();
    }

    void onLoaded(KnownSubLevel subLevel, ServerSubLevel loadedSubLevel) {
        isActiveChanged |= loaded.put(subLevel, loadedSubLevel) == null;
        recentlyUnloaded.remove(subLevel);
    }

    void onUnloaded(UUID id) {
        KnownSubLevel subLevel = subLevels.get(id);
        if (subLevel != null) {
            subLevel.forgetParts();
            loaded.remove(subLevel);
            recentlyUnloaded.put(subLevel, level.getServer().getTickCount());
            isActiveChanged = true;
        }
    }

    /** Remembers the current position of a sub-level, and the sub-level itself if it is new. */
    KnownSubLevel update(ServerSubLevel subLevel) {
        KnownSubLevel known = subLevels.get(subLevel.getUniqueId());
        if (known == null) {
            String file = fileAt(subLevel.logicalPose().position());
            known = new KnownSubLevel(this, file, subLevel.getUniqueId(), nextNetworkId++);
            add(known);
            changedFiles.add(file);
        }
        onLoaded(known, subLevel);
        known.setPose(subLevel.logicalPose());
        return known;
    }

    /** Adds a sub-level that is not loaded. */
    KnownSubLevel add(String file, SavedSubLevel saved) {
        KnownSubLevel subLevel = new KnownSubLevel(this, file, saved, nextNetworkId++);
        add(subLevel);
        return subLevel;
    }

    /** Adds or replaces a sub-level that was found in the files of Sable. */
    void addExisting(SavedSubLevel saved) {
        forget(saved.id());
        String file = fileAt(saved.pose().position());
        KnownSubLevel subLevel = add(file, saved);
        changedFiles.add(file);
        // Otherwise, players who are already here only get it after they move.
        recentlyUnloaded.put(subLevel, level.getServer().getTickCount());
        isActiveChanged = true;
    }

    boolean isExistingRead() {
        return files.isExistingRead();
    }

    /** Saves everything, and remembers that the files of Sable do not have to be read again. */
    void finishExisting() {
        save();
        files.setExistingRead();
    }

    private void add(KnownSubLevel subLevel) {
        subLevels.put(subLevel.id(), subLevel);
        subLevelsByFile.computeIfAbsent(subLevel.file(), unused -> new HashSet<>()).add(subLevel);
        changed.add(subLevel);
    }

    private static String fileAt(Vector3dc position) {
        return Mth.floor(position.x() / FILE_BLOCKS) + "." + Mth.floor(position.z() / FILE_BLOCKS);
    }

    public void forget(UUID id) {
        KnownSubLevel subLevel = subLevels.remove(id);
        if (subLevel != null) {
            subLevelsByFile.get(subLevel.file()).remove(subLevel);
            changedFiles.add(subLevel.file());
            loaded.remove(subLevel);
            recentlyUnloaded.remove(subLevel);
            changed.remove(subLevel);
            removed.add(subLevel.networkId());
        }
    }

    /** Whether no other sub-level is in the same group. This looks at all of them, so do not use it often. */
    boolean isAlone(KnownSubLevel subLevel) {
        return subLevels.values().stream()
                .noneMatch(other -> other != subLevel && other.group().equals(subLevel.group()));
    }

    boolean isKnown(KnownSubLevel subLevel) {
        return subLevels.get(subLevel.id()) == subLevel;
    }

    /** Has to be called when anything about a sub-level changes that is saved. */
    void onChanged(KnownSubLevel subLevel) {
        // A model can be finished after its sub-level was forgotten.
        if (isKnown(subLevel)) {
            changedFiles.add(subLevel.file());
            changed.add(subLevel);
        }
    }

    /** Has to be called when something changes that is saved, but that players do not have to know. */
    void onUnsentChange(KnownSubLevel subLevel) {
        if (isKnown(subLevel)) {
            changedFiles.add(subLevel.file());
        }
    }

    /** Has to be called when anything else changes that is in its {@link SubLevelState}. */
    void onUnsavedChange(KnownSubLevel subLevel) {
        if (isKnown(subLevel)) {
            changed.add(subLevel);
        }
    }

    /** Starts writing the files with changes. Only makes a copy on this thread. */
    public void save() {
        long start = System.nanoTime();
        updatePoses();
        for (String file : changedFiles) {
            List<SavedSubLevel> saved = subLevelsByFile.getOrDefault(file, Set.of()).stream()
                    .map(KnownSubLevel::toSaved)
                    .toList();
            if (saved.isEmpty()) {
                subLevelsByFile.remove(file);
            }
            files.write(file, saved, () -> level.getServer().execute(() -> changedFiles.add(file)));
        }
        changedFiles.clear();
        ServerCost.addSince(start);
    }

    public void waitForWrites() {
        files.waitForWrites();
    }
}
