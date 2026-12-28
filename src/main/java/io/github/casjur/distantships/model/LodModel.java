package io.github.casjur.distantships.model;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.common.Tags;
import org.joml.Vector3d;

/**
 * A simplified version of a group of blocks: a grid of cells that each stand for a cube of blocks.
 *
 * <p>Cells that cannot be seen from outside are {@link #HIDDEN}, whether or not there are blocks in them. That keeps
 * interiors out of the mesh, and does not tell players what is inside.
 *
 * @param origin   the lowest corner of the grid, in the coordinates of Sable's plot
 * @param cellSize the width of a cell in blocks
 * @param palette  the blocks used by the cells
 * @param cells    for each cell, {@link #EMPTY}, {@link #HIDDEN} or the index of its block in the palette plus one
 */
public record LodModel(
        BlockPos origin, int cellSize, int sizeX, int sizeY, int sizeZ, List<LodBlock> palette, short[] cells) {
    public static final short EMPTY = 0;
    public static final short HIDDEN = -1;

    /** How full a cell must be for blocks without a colour on maps. A panel of 3 pixels thick is just enough. */
    private static final double MIN_LARGE_VOLUME = 3 / 16.0;

    private static final double MIN_LIQUID_HEIGHT = 0.5;

    /** Makes a model of a single block. */
    public static LodModel of(LodBlock block) {
        return new LodModel(BlockPos.ZERO, 1, 1, 1, 1, List.of(block), new short[] {1});
    }

    /** Returns the cell at a position in the grid. Everything outside the grid is empty. */
    public short cell(int x, int y, int z) {
        return contains(x, y, z) ? cells[index(x, y, z)] : EMPTY;
    }

    boolean contains(int x, int y, int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < sizeX && y < sizeY && z < sizeZ;
    }

    int index(int x, int y, int z) {
        return index(x, y, z, sizeX, sizeZ);
    }

    /** Whether nothing can be seen through a block. False for blocks like fences, stairs and glass. */
    public static boolean isOpaque(BlockState state) {
        return state.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    /** Whether a block is worth showing as a whole cell. Leaves out small ones, such as levers, and clear glass. */
    static boolean isLarge(BlockState state) {
        if (state.getBlock() instanceof LiquidBlock) {
            return state.getFluidState().getOwnHeight() >= MIN_LIQUID_HEIGHT;
        }
        if (state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) != MapColor.NONE) {
            return true;
        }
        // Not everything without a colour on maps is small. Levitite and cannons do not have one either.
        return !state.isAir() && !state.is(Tags.Blocks.GLASS_BLOCKS) && !state.is(Tags.Blocks.GLASS_PANES)
                && collisionVolume(state) >= MIN_LARGE_VOLUME;
    }

    private static double collisionVolume(BlockState state) {
        try {
            return state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs().stream()
                    .mapToDouble(box -> box.getXsize() * box.getYsize() * box.getZsize())
                    .sum();
        } catch (RuntimeException e) {
            // Blocks can come from any mod, and the shape of some may depend on more than their state.
            return 0;
        }
    }

    /** Returns the block of a cell that is not empty or hidden. */
    public LodBlock block(short cell) {
        return palette.get(cell - 1);
    }

    /** Returns the middle of the grid, in the coordinates of Sable's plot. */
    public Vector3d center() {
        return new Vector3d(sizeX, sizeY, sizeZ).mul(cellSize / 2.0).add(origin.getX(), origin.getY(), origin.getZ());
    }

    /** Returns the distance from the middle of the grid to its corners, in blocks. */
    public double radius() {
        return new Vector3d(sizeX, sizeY, sizeZ).length() * cellSize / 2;
    }

    /** Returns the same model without blocks that would look too large as a whole cell, such as glass and levers. */
    public LodModel withoutSmallBlocks() {
        boolean[] isLarge = new boolean[palette.size() + 1];
        for (int i = 0; i < palette.size(); i++) {
            isLarge[i + 1] = isLarge(palette.get(i).state());
        }
        short[] newCells = cells.clone();
        for (int i = 0; i < newCells.length; i++) {
            if (newCells[i] > EMPTY && !isLarge[newCells[i]]) {
                newCells[i] = EMPTY;
            }
        }
        return new LodModel(origin, cellSize, sizeX, sizeY, sizeZ, palette, newCells);
    }

    /** Returns the same model with cells that are twice as wide. */
    public LodModel coarser() {
        int newX = Math.ceilDiv(sizeX, 2);
        int newY = Math.ceilDiv(sizeY, 2);
        int newZ = Math.ceilDiv(sizeZ, 2);
        short[] newCells = new short[newX * newY * newZ];
        short[] group = new short[8];
        for (int y = 0; y < newY; y++) {
            for (int z = 0; z < newZ; z++) {
                for (int x = 0; x < newX; x++) {
                    for (int i = 0; i < group.length; i++) {
                        group[i] = cell(2 * x + (i & 1), 2 * y + (i >> 1 & 1), 2 * z + (i >> 2));
                    }
                    newCells[index(x, y, z, newX, newZ)] = combine(group);
                }
            }
        }
        return new LodModel(origin, cellSize * 2, newX, newY, newZ, palette, newCells);
    }

    /** Returns the most common block. Only gives an empty or hidden cell if there are no blocks. */
    private static short combine(short[] group) {
        short best = EMPTY;
        int bestCount = 0;
        for (short cell : group) {
            if (cell == HIDDEN && best == EMPTY) {
                best = HIDDEN;
            } else if (cell > EMPTY) {
                int count = 0;
                for (short other : group) {
                    count += other == cell ? 1 : 0;
                }
                if (count > bestCount) {
                    best = cell;
                    bestCount = count;
                }
            }
        }
        return best;
    }

    static int index(int x, int y, int z, int sizeX, int sizeZ) {
        return (y * sizeZ + z) * sizeX + x;
    }
}
