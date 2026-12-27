package io.github.casjur.distantships.model;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;

/**
 * A simplified version of a group of blocks: a grid of cells that each stand for a cube of blocks.
 *
 * <p>Cells that cannot be seen from outside are filled, whether or not there are blocks in them. That
 * keeps interiors out of the mesh. The block of such a cell has no meaning.
 *
 * @param origin   the lowest corner of the grid, in the coordinates of Sable's plot
 * @param cellSize the width of a cell in blocks
 * @param palette  the blocks used by the cells
 * @param cells    for each cell, 0 if it is empty and otherwise its index in the palette plus one
 */
public record LodModel(
        BlockPos origin, int cellSize, int sizeX, int sizeY, int sizeZ, List<BlockState> palette, short[] cells) {
    public static final short EMPTY = 0;

    /** Returns the cell at a position in the grid. Everything outside the grid is empty. */
    public short cell(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
            return EMPTY;
        }
        return cells[index(x, y, z, sizeX, sizeZ)];
    }

    /** Returns the block of a cell that is not empty. */
    public BlockState block(short cell) {
        return palette.get(cell - 1);
    }

    /** Returns the middle of the grid, in the coordinates of Sable's plot. */
    public Vector3d center() {
        return new Vector3d(sizeX, sizeY, sizeZ).mul(cellSize / 2.0).add(origin.getX(), origin.getY(), origin.getZ());
    }

    static int index(int x, int y, int z, int sizeX, int sizeZ) {
        return (y * sizeZ + z) * sizeX + x;
    }
}
