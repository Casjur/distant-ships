package io.github.casjur.distantships.model;

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.AbstractBannerBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;

/** Turns blocks into a {@link LodModel}. Safe to use on any thread. */
public final class LodModelBuilder {
    /** Anything with a larger bounding box than this many blocks gets larger cells. */
    private static final long MAX_CELLS = 2_000_000;

    private static final Direction[] DIRECTIONS = Direction.values();

    private final BlockSnapshot blocks;
    private final int cellSize;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final short[] cells;
    private final List<LodBlock> palette = new ArrayList<>();
    private final Object2IntMap<LodBlock> paletteIndices = new Object2IntOpenHashMap<>();

    private LodModelBuilder(BlockSnapshot blocks) {
        this.blocks = blocks;
        int blocksX = blocks.max().getX() - blocks.min().getX() + 1;
        int blocksY = blocks.max().getY() - blocks.min().getY() + 1;
        int blocksZ = blocks.max().getZ() - blocks.min().getZ() + 1;
        cellSize = cellSize(blocksX, blocksY, blocksZ);
        sizeX = Math.ceilDiv(blocksX, cellSize);
        sizeY = Math.ceilDiv(blocksY, cellSize);
        sizeZ = Math.ceilDiv(blocksZ, cellSize);
        cells = new short[sizeX * sizeY * sizeZ];
    }

    public static LodModel build(BlockSnapshot blocks) {
        LodModelBuilder builder = new LodModelBuilder(blocks);
        builder.fillCells();
        builder.hideCells();
        builder.removeUnusedBlocks();
        return new LodModel(blocks.min(), builder.cellSize, builder.sizeX, builder.sizeY, builder.sizeZ,
                List.copyOf(builder.palette), builder.cells);
    }

    private static int cellSize(int blocksX, int blocksY, int blocksZ) {
        int size = 1;
        while ((long) Math.ceilDiv(blocksX, size) * Math.ceilDiv(blocksY, size) * Math.ceilDiv(blocksZ, size)
                > MAX_CELLS) {
            size *= 2;
        }
        return size;
    }

    private void fillCells() {
        Object2IntMap<LodBlock> counts = new Object2IntOpenHashMap<>();
        for (int y = 0; y < sizeY; y++) {
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    counts.clear();
                    countBlocks(x, y, z, counts);
                    if (!counts.isEmpty()) {
                        cells[LodModel.index(x, y, z, sizeX, sizeZ)] = paletteEntry(mostCommon(counts));
                    }
                }
            }
        }
    }

    private void countBlocks(int cellX, int cellY, int cellZ, Object2IntMap<LodBlock> counts) {
        BlockPos start = blocks.min().offset(cellX * cellSize, cellY * cellSize, cellZ * cellSize);
        for (int y = 0; y < cellSize; y++) {
            for (int z = 0; z < cellSize; z++) {
                for (int x = 0; x < cellSize; x++) {
                    LodBlock block = blocks.getBlock(start.getX() + x, start.getY() + y, start.getZ() + z);
                    if (isVisible(block.state())) {
                        counts.mergeInt(block, 1, Integer::sum);
                    }
                }
            }
        }
    }

    private boolean isVisible(BlockState state) {
        return !state.isAir() && isDrawn(state) && (cellSize == 1 || LodModel.isLarge(state));
    }

    /**
     * Blocks without a model are left out. Most are small or really invisible, such as signs and barriers. Liquids and
     * banners are the ones that can be seen from far away.
     */
    private static boolean isDrawn(BlockState state) {
        return state.getRenderShape() != RenderShape.INVISIBLE
                || state.getBlock() instanceof LiquidBlock
                || state.getBlock() instanceof AbstractBannerBlock;
    }

    private static LodBlock mostCommon(Object2IntMap<LodBlock> counts) {
        LodBlock best = null;
        int bestCount = 0;
        for (Object2IntMap.Entry<LodBlock> entry : counts.object2IntEntrySet()) {
            if (entry.getIntValue() > bestCount) {
                best = entry.getKey();
                bestCount = entry.getIntValue();
            }
        }
        return best;
    }

    private short paletteEntry(LodBlock block) {
        int entry = paletteIndices.getInt(block);
        if (entry == LodModel.EMPTY) {
            palette.add(block);
            entry = palette.size();
            paletteIndices.put(block, entry);
        }
        return (short) entry;
    }

    /** Hides every cell that cannot be seen from outside, also not through blocks like fences and glass. */
    private void hideCells() {
        boolean[] opaque = new boolean[palette.size() + 1];
        for (int i = 0; i < palette.size(); i++) {
            opaque[i + 1] = cellSize > 1 || LodModel.isOpaque(palette.get(i).state());
        }

        // The search runs on a grid with one extra cell on every side, so it can go around the model.
        int width = sizeX + 2;
        int height = sizeY + 2;
        int depth = sizeZ + 2;
        BitSet reached = new BitSet(width * height * depth);
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        reached.set(0);
        queue.enqueue(0);
        while (!queue.isEmpty()) {
            int current = queue.dequeueInt();
            int x = current % width;
            int z = current / width % depth;
            int y = current / width / depth;
            for (Direction direction : DIRECTIONS) {
                int nextX = x + direction.getStepX();
                int nextY = y + direction.getStepY();
                int nextZ = z + direction.getStepZ();
                if (nextX < 0 || nextY < 0 || nextZ < 0 || nextX >= width || nextY >= height || nextZ >= depth) {
                    continue;
                }
                int next = LodModel.index(nextX, nextY, nextZ, width, depth);
                if (!reached.get(next) && !opaque[cell(nextX - 1, nextY - 1, nextZ - 1)]) {
                    reached.set(next);
                    queue.enqueue(next);
                }
            }
        }

        for (int y = 0; y < sizeY; y++) {
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    int index = LodModel.index(x + 1, y + 1, z + 1, width, depth);
                    if (!reached.get(index) && !isTouched(reached, index, width, width * depth)) {
                        cells[LodModel.index(x, y, z, sizeX, sizeZ)] = LodModel.HIDDEN;
                    }
                }
            }
        }
    }

    private static boolean isTouched(BitSet reached, int index, int stepZ, int stepY) {
        return reached.get(index - 1) || reached.get(index + 1)
                || reached.get(index - stepZ) || reached.get(index + stepZ)
                || reached.get(index - stepY) || reached.get(index + stepY);
    }

    /** Blocks that were only used by hidden cells are not needed any more. */
    private void removeUnusedBlocks() {
        List<LodBlock> oldPalette = List.copyOf(palette);
        palette.clear();
        paletteIndices.clear();
        for (int i = 0; i < cells.length; i++) {
            if (cells[i] > LodModel.EMPTY) {
                cells[i] = paletteEntry(oldPalette.get(cells[i] - 1));
            }
        }
    }

    private short cell(int x, int y, int z) {
        return x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ
                ? LodModel.EMPTY
                : cells[LodModel.index(x, y, z, sizeX, sizeZ)];
    }
}
