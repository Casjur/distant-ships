package io.github.casjur.distantships.server.record;

import io.github.casjur.distantships.server.send.SubLevelIndex;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.util.List;
import javax.annotation.Nullable;

/**
 * What changed in a {@link SubLevelStore}, to update a {@link SubLevelIndex} on another thread.
 *
 * @param isAll   whether these are all sub-levels, so the index should forget all others
 * @param removed the network ids of the sub-levels that were forgotten
 * @param active  the network ids of all sub-levels that are loaded or were recently, or null if those are the same
 */
public record SubLevelChanges(
        boolean isAll, List<SubLevelState> changed, IntList removed, @Nullable IntSet active) {}
