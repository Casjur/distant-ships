package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.SubLevel;
import io.github.casjur.distantships.server.ServerConfig;
import java.util.Collection;
import java.util.List;
import net.minecraft.core.BlockPos;

/** The size of sub-levels in blocks, which decides whether to remember them and from how far away they are sent. */
final class SubLevelSize {
    private SubLevelSize() {}

    /** Whether it is ignored, such as debris. */
    static boolean isTooSmall(double size) {
        return size < ServerConfig.MIN_SIZE.get();
    }

    /** Returns the longest side of a sub-level, however it is turned. */
    static double of(SubLevel subLevel) {
        BoundingBox3ic bounds = subLevel.getPlot().getBoundingBox();
        return of(new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()),
                new BlockPos(bounds.maxX(), bounds.maxY(), bounds.maxZ()));
    }

    /** Returns the longest side of the space between two blocks, including those. */
    static double of(BlockPos min, BlockPos max) {
        BlockPos size = max.subtract(min);
        return 1 + Math.max(size.getX(), Math.max(size.getY(), size.getZ()));
    }

    /** Returns the longest side of everything that is connected to each other. */
    static double ofGroup(Collection<SubLevel> connected) {
        return connected.size() == 1
                ? of(connected.iterator().next())
                : ofSpaces(connected.stream().map(SubLevel::boundingBox).toList());
    }

    /** Returns the longest side of the space around several others. */
    static double ofSpaces(List<? extends BoundingBox3dc> spaces) {
        BoundingBox3d all = new BoundingBox3d(spaces.getFirst());
        spaces.forEach(all::expandTo);
        return Math.max(all.maxX() - all.minX(), Math.max(all.maxY() - all.minY(), all.maxZ() - all.minZ()));
    }
}
