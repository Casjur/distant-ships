package io.github.casjur.distantships.server.send;

import io.github.casjur.distantships.server.record.SubLevelChanges;
import io.github.casjur.distantships.server.record.SubLevelState;
import io.github.casjur.distantships.server.record.SubLevelStore;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.DoubleUnaryOperator;
import javax.annotation.Nullable;
import net.minecraft.world.phys.Vec3;

/**
 * A copy of what is in a {@link SubLevelStore}, to find out what players have to be told without using the server
 * thread. It is not thread-safe itself, so only one thread may use it at the same time.
 */
public final class SubLevelIndex {
    private final Int2ObjectMap<SubLevelState> states = new Int2ObjectOpenHashMap<>();
    private final SubLevelGrid grid = new SubLevelGrid();
    private IntSet active = IntSets.EMPTY_SET;
    /** What got a new model in the last call of {@link #apply}. */
    private final List<SubLevelState> newModels = new ArrayList<>();
    /** The network ids that were removed in the last call of {@link #apply}. */
    private final IntList removed = new IntArrayList();

    public void apply(SubLevelChanges changes) {
        newModels.clear();
        removed.clear();
        for (SubLevelState state : changes.changed()) {
            SubLevelState last = states.put(state.networkId(), state);
            if (last == null || !Objects.equals(last.modelHash(), state.modelHash())) {
                newModels.add(state);
            }
            grid.update(state);
        }
        changes.removed().forEach(this::remove);
        if (changes.isAll()) {
            IntSet kept = new IntOpenHashSet(changes.changed().stream().mapToInt(SubLevelState::networkId).iterator());
            IntArrayList.toList(states.keySet().intStream().filter(networkId -> !kept.contains(networkId)))
                    .forEach(this::remove);
        }
        if (changes.active() != null) {
            active = changes.active();
        }
    }

    private void remove(int networkId) {
        if (states.remove(networkId) != null) {
            grid.remove(networkId);
            removed.add(networkId);
        }
    }

    /** Returns null if the sub-level was forgotten. */
    @Nullable
    SubLevelState find(int networkId) {
        return states.get(networkId);
    }

    /**
     * The sub-levels of which players may not have the last model and position: those that are loaded or were a few
     * minutes ago. All others cannot change.
     */
    List<SubLevelState> active() {
        List<SubLevelState> found = new ArrayList<>(active.size());
        active.forEach(networkId -> {
            SubLevelState state = states.get(networkId);
            if (state != null) {
                found.add(state);
            }
        });
        return found;
    }

    /** The sub-levels that are new or have a different model since the last round. */
    List<SubLevelState> newModels() {
        return newModels;
    }

    /** See {@link SubLevelGrid#findNear}. */
    List<SubLevelState> findNear(Vec3 position, DoubleUnaryOperator rangeOfSize) {
        List<SubLevelState> found = new ArrayList<>();
        grid.findNear(position, rangeOfSize, networkId -> found.add(states.get(networkId)));
        return found;
    }

    /** The network ids of the sub-levels that were forgotten since the last round. */
    IntList removed() {
        return removed;
    }
}
