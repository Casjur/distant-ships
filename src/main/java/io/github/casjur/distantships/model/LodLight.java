package io.github.casjur.distantships.model;

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import net.minecraft.core.Direction;

/**
 * The light in each cell of a model, worked out from its blocks alone. Safe to use on any thread.
 *
 * <p>It is close to the light that Minecraft gives the real blocks, so windows glow at night and the inside of a hull
 * is dark. The surroundings have no influence.
 */
public final class LodLight {
    private static final int MAX = 15;
    private static final Direction[] DIRECTIONS = Direction.values();

    private final LodModel model;
    private final byte[] block;
    private final byte[] sky;

    private LodLight(LodModel model, byte[] block, byte[] sky) {
        this.model = model;
        this.block = block;
        this.sky = sky;
    }

    public static LodLight of(LodModel model) {
        LodLight light = new LodLight(model, new byte[model.cells().length], new byte[model.cells().length]);
        light.addLamps();
        light.addSky();
        return light;
    }

    /** From 0 to 15. */
    public int block(int x, int y, int z) {
        return model.contains(x, y, z) ? block[model.index(x, y, z)] : 0;
    }

    /** From 0 to 15. */
    public int sky(int x, int y, int z) {
        return model.contains(x, y, z) ? sky[model.index(x, y, z)] : MAX;
    }

    /** Returns the light for {@link LodModel#coarser}. */
    public LodLight coarser(LodModel coarserModel) {
        byte[] newBlock = new byte[coarserModel.cells().length];
        byte[] newSky = new byte[coarserModel.cells().length];
        for (int y = 0; y < model.sizeY(); y++) {
            for (int z = 0; z < model.sizeZ(); z++) {
                for (int x = 0; x < model.sizeX(); x++) {
                    int from = model.index(x, y, z);
                    int to = coarserModel.index(x / 2, y / 2, z / 2);
                    newBlock[to] = (byte) Math.max(newBlock[to], block[from]);
                    newSky[to] = (byte) Math.max(newSky[to], sky[from]);
                }
            }
        }
        return new LodLight(coarserModel, newBlock, newSky);
    }

    private void addLamps() {
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        for (int i = 0; i < block.length; i++) {
            short cell = model.cells()[i];
            if (cell > LodModel.EMPTY) {
                block[i] = (byte) model.block(cell).state().getLightEmission();
                if (block[i] > 0) {
                    queue.enqueue(i);
                }
            }
        }
        spread(block, queue);
    }

    /** Lets the sky shine straight down, and in from the sides. */
    private void addSky() {
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        for (int z = 0; z < model.sizeZ(); z++) {
            for (int x = 0; x < model.sizeX(); x++) {
                boolean open = true;
                boolean side = x == 0 || z == 0 || x == model.sizeX() - 1 || z == model.sizeZ() - 1;
                for (int y = model.sizeY() - 1; y >= 0; y--) {
                    int i = model.index(x, y, z);
                    boolean opaque = isOpaque(model.cells()[i]);
                    open &= !opaque;
                    if (!opaque && (open || side)) {
                        sky[i] = (byte) (open ? MAX : MAX - 1);
                        queue.enqueue(i);
                    }
                }
            }
        }
        spread(sky, queue);
    }

    private void spread(byte[] light, IntArrayFIFOQueue queue) {
        while (!queue.isEmpty()) {
            int current = queue.dequeueInt();
            int x = current % model.sizeX();
            int z = current / model.sizeX() % model.sizeZ();
            int y = current / model.sizeX() / model.sizeZ();
            int next = light[current] - model.cellSize();
            for (Direction direction : DIRECTIONS) {
                int nextX = x + direction.getStepX();
                int nextY = y + direction.getStepY();
                int nextZ = z + direction.getStepZ();
                if (model.contains(nextX, nextY, nextZ)) {
                    int i = model.index(nextX, nextY, nextZ);
                    if (light[i] < next && !isOpaque(model.cells()[i])) {
                        light[i] = (byte) next;
                        queue.enqueue(i);
                    }
                }
            }
        }
    }

    private boolean isOpaque(short cell) {
        return cell == LodModel.HIDDEN || cell > LodModel.EMPTY && LodModel.isOpaque(model.block(cell).state());
    }
}
