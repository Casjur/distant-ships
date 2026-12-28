package io.github.casjur.distantships.gametest;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;

public final class TestSubLevels {
    private TestSubLevels() {}

    /** Makes a real sub-level of 5 x 1 x 2 stone blocks. */
    public static ServerSubLevel assemble(GameTestHelper helper) {
        return assemble(helper, 5);
    }

    public static ServerSubLevel assemble(GameTestHelper helper, int length) {
        BlockPos start = helper.absolutePos(new BlockPos(0, 2, 0));
        BlockPos end = start.offset(length - 1, 0, 1);
        List<BlockPos> blocks = BlockPos.betweenClosedStream(start, end).map(BlockPos::immutable).toList();
        blocks.forEach(pos -> helper.getLevel().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState()));
        return SubLevelAssemblyHelper.assembleBlocks(helper.getLevel(), start, blocks,
                new BoundingBox3i(start.getX(), start.getY(), start.getZ(), end.getX(), end.getY(), end.getZ()));
    }
}
