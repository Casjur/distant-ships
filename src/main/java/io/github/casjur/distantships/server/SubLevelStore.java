package io.github.casjur.distantships.server;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** All sub-levels in a level that the server knows about, saved with the world. Only use it on the server thread. */
public final class SubLevelStore extends SavedData {
    private static final String NAME = "distantships_sub_levels";

    private final ServerLevel level;
    private final Map<UUID, KnownSubLevel> subLevels = new HashMap<>();

    private SubLevelStore(ServerLevel level) {
        this.level = level;
    }

    public static SubLevelStore get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new Factory<>(() -> new SubLevelStore(level), (tag, registries) -> load(level, tag)), NAME);
    }

    public Collection<KnownSubLevel> all() {
        return Collections.unmodifiableCollection(subLevels.values());
    }

    @Nullable
    public KnownSubLevel find(UUID id) {
        return subLevels.get(id);
    }

    /** Remembers the current position of a sub-level, and the sub-level itself if it is new. */
    KnownSubLevel update(ServerSubLevel subLevel) {
        KnownSubLevel known = subLevels.computeIfAbsent(subLevel.getUniqueId(), KnownSubLevel::new);
        known.setPose(subLevel.logicalPose());
        setDirty();
        return known;
    }

    public void forget(UUID id) {
        subLevels.remove(id);
        setDirty();
    }

    /** Loaded sub-levels can move at any time, so with any of those there is always something to save. */
    @Override
    public boolean isDirty() {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        return super.isDirty() || (container != null && container.getLoadedCount() > 0);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container != null) {
            container.getAllSubLevels().stream().filter(subLevel -> !subLevel.isRemoved()).forEach(this::update);
        }

        ListTag list = new ListTag();
        subLevels.values().forEach(subLevel -> list.add(subLevel.save()));
        tag.put("sub_levels", list);
        return tag;
    }

    public static SubLevelStore load(ServerLevel level, CompoundTag tag) {
        SubLevelStore store = new SubLevelStore(level);
        for (Tag entry : tag.getList("sub_levels", Tag.TAG_COMPOUND)) {
            KnownSubLevel subLevel = KnownSubLevel.load((CompoundTag) entry);
            store.subLevels.put(subLevel.id(), subLevel);
        }
        return store;
    }
}
