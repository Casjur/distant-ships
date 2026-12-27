package io.github.casjur.distantships.server;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.DoubleUnaryOperator;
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

    private final Map<Cell, Set<KnownSubLevel>> cells = new HashMap<>();
    private final Map<KnownSubLevel, Cell> cellOf = new HashMap<>();

    /** Adds a sub-level, or moves it to the right cell. */
    void update(KnownSubLevel subLevel) {
        Cell cell = Cell.of(subLevel);
        Cell last = cellOf.put(subLevel, cell);
        if (!cell.equals(last)) {
            removeFrom(last, subLevel);
            cells.computeIfAbsent(cell, unused -> new HashSet<>()).add(subLevel);
        }
    }

    void remove(KnownSubLevel subLevel) {
        removeFrom(cellOf.remove(subLevel), subLevel);
    }

    private void removeFrom(Cell cell, KnownSubLevel subLevel) {
        Set<KnownSubLevel> subLevels = cells.get(cell);
        if (subLevels != null && subLevels.remove(subLevel) && subLevels.isEmpty()) {
            cells.remove(cell);
        }
    }

    /**
     * Finds at least all sub-levels that are in range.
     *
     * @param rangeOfSize how far away a sub-level is visible for its {@link KnownSubLevel#groupSize}. Larger ones must
     *                    not have a smaller range.
     */
    void forEachNear(Vec3 position, DoubleUnaryOperator rangeOfSize, Consumer<KnownSubLevel> action) {
        cells.forEach((cell, subLevels) -> {
            if (cell.distance(position) <= rangeOfSize.applyAsDouble(cell.maxSize())) {
                subLevels.forEach(action);
            }
        });
    }

    /** @param sizeExponent the size is at least two to the power of this, and less than twice that */
    private record Cell(int x, int z, int sizeExponent) {
        static Cell of(KnownSubLevel subLevel) {
            Vector3dc center = subLevel.networkPose().center();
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
