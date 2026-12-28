package io.github.casjur.distantships.server.send;

import io.github.casjur.distantships.server.record.SubLevelState;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.util.HashMap;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;
import java.util.function.IntConsumer;
import javax.annotation.Nullable;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3dc;

/**
 * Finds the sub-levels that may be visible from a position, without looking at each of them.
 *
 * <p>Sub-levels are grouped by position and by size. Most are small and only visible from nearby, so the cells with
 * small ones can be skipped sooner than those with large ones.
 */
final class SubLevelGrid {
    private static final int CELL_BLOCKS = 512;

    /** The network ids of the sub-levels in each cell. */
    private final Map<Cell, IntSet> cells = new HashMap<>();
    private final Int2ObjectMap<Cell> cellOf = new Int2ObjectOpenHashMap<>();

    /** Adds a sub-level, or moves it to the right cell. */
    void update(SubLevelState subLevel) {
        Cell cell = Cell.of(subLevel);
        Cell last = cellOf.put(subLevel.networkId(), cell);
        if (!cell.equals(last)) {
            removeFrom(last, subLevel.networkId());
            cells.computeIfAbsent(cell, unused -> new IntOpenHashSet()).add(subLevel.networkId());
        }
    }

    void remove(int networkId) {
        removeFrom(cellOf.remove(networkId), networkId);
    }

    private void removeFrom(@Nullable Cell cell, int networkId) {
        IntSet networkIds = cells.get(cell);
        if (networkIds != null && networkIds.remove(networkId) && networkIds.isEmpty()) {
            cells.remove(cell);
        }
    }

    /**
     * Finds at least all sub-levels that are in range.
     *
     * @param rangeOfSize how far away a sub-level is visible for its {@link SubLevelState#groupSize}. Larger ones must
     *                    not have a smaller range.
     */
    void findNear(Vec3 position, DoubleUnaryOperator rangeOfSize, IntConsumer action) {
        cells.forEach((cell, networkIds) -> {
            if (cell.distance(position) <= rangeOfSize.applyAsDouble(cell.maxSize())) {
                networkIds.forEach(action);
            }
        });
    }

    /** @param sizeExponent the size is at least two to the power of this, and less than twice that */
    private record Cell(int x, int z, int sizeExponent) {
        static Cell of(SubLevelState subLevel) {
            Vector3dc center = subLevel.pose().center();
            return new Cell(Mth.floor(center.x() / CELL_BLOCKS), Mth.floor(center.z() / CELL_BLOCKS),
                    Math.getExponent(subLevel.groupSize()));
        }

        double maxSize() {
            return Math.scalb(2.0, sizeExponent);
        }

        /** The horizontal distance to the nearest side, or 0 if the position is inside. */
        double distance(Vec3 position) {
            double middle = CELL_BLOCKS / 2.0;
            double distanceX = Math.abs(position.x - (double) x * CELL_BLOCKS - middle) - middle;
            double distanceZ = Math.abs(position.z - (double) z * CELL_BLOCKS - middle) - middle;
            return Math.hypot(Math.max(0, distanceX), Math.max(0, distanceZ));
        }
    }
}
