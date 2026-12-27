package io.github.casjur.distantships.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/** Covers the outside of a {@link LodModel} with as few rectangles as is practical. Safe to use on any thread. */
public final class LodMesher {
    private static final int NO_FACE = 0xFF000000;

    private LodMesher() {}

    @FunctionalInterface
    public interface FaceColors {
        int get(BlockState state, Direction face);
    }

    /** @param colors gives the colour of each side of a block, as 0xRRGGBB */
    public static List<LodQuad> mesh(LodModel model, LodLight light, FaceColors colors) {
        List<LodQuad> quads = new ArrayList<>();
        for (Direction face : Direction.values()) {
            meshFace(model, light, face, colors, quads);
        }
        return quads;
    }

    /** Handles all faces in one direction, one layer of cells at a time. */
    private static void meshFace(
            LodModel model, LodLight light, Direction face, FaceColors faceColors, List<LodQuad> quads) {
        int[] size = {model.sizeX(), model.sizeY(), model.sizeZ()};
        int axis = face.getAxis().ordinal();
        int widthAxis = (axis + 1) % 3;
        int heightAxis = (axis + 2) % 3;
        int[] colors = new int[size[widthAxis] * size[heightAxis]];
        int[] pos = new int[3];
        for (int layer = 0; layer < size[axis]; layer++) {
            pos[axis] = layer;
            for (int v = 0; v < size[heightAxis]; v++) {
                for (int u = 0; u < size[widthAxis]; u++) {
                    pos[widthAxis] = u;
                    pos[heightAxis] = v;
                    colors[v * size[widthAxis] + u] = look(model, light, face, faceColors, pos);
                }
            }
            mergeLayer(face, layer, colors, size[widthAxis], size[heightAxis], quads);
        }
    }

    /** Returns the colour and light of a face, packed into one number to compare them quickly. */
    private static int look(LodModel model, LodLight light, Direction face, FaceColors faceColors, int[] pos) {
        short cell = model.cell(pos[0], pos[1], pos[2]);
        int x = pos[0] + face.getStepX();
        int y = pos[1] + face.getStepY();
        int z = pos[2] + face.getStepZ();
        short neighbor = model.cell(x, y, z);
        if (cell == LodModel.EMPTY || neighbor != LodModel.EMPTY) {
            return NO_FACE;
        }
        return faceColors.get(model.block(cell), face) & 0xFFFFFF
                | roundLight(light.block(x, y, z)) << 24
                | roundLight(light.sky(x, y, z)) << 28;
    }

    /** Keeps only a few steps, so more faces can be merged. Returns 0 to 3. */
    private static int roundLight(int light) {
        return (light + 2) / 5;
    }

    /** Merges faces of the same colour and light, and clears them from {@code colors}. */
    private static void mergeLayer(Direction face, int layer, int[] colors, int sizeU, int sizeV, List<LodQuad> quads) {
        for (int v = 0; v < sizeV; v++) {
            for (int u = 0; u < sizeU; u++) {
                int color = colors[v * sizeU + u];
                if (color == NO_FACE) {
                    continue;
                }

                int width = 1;
                while (u + width < sizeU && colors[v * sizeU + u + width] == color) {
                    width++;
                }
                int height = 1;
                while (v + height < sizeV && isRow(colors, (v + height) * sizeU + u, width, color)) {
                    height++;
                }

                for (int row = v; row < v + height; row++) {
                    Arrays.fill(colors, row * sizeU + u, row * sizeU + u + width, NO_FACE);
                }
                quads.add(quad(face, layer, u, v, width, height, color));
            }
        }
    }

    private static boolean isRow(int[] colors, int start, int width, int color) {
        for (int i = start; i < start + width; i++) {
            if (colors[i] != color) {
                return false;
            }
        }
        return true;
    }

    private static LodQuad quad(Direction face, int layer, int u, int v, int width, int height, int look) {
        int color = look & 0xFFFFFF;
        int blockLight = (look >> 24 & 3) * 5;
        int skyLight = (look >> 28 & 3) * 5;
        return switch (face.getAxis()) {
            case X -> new LodQuad(face, layer, u, v, width, height, color, blockLight, skyLight);
            case Y -> new LodQuad(face, v, layer, u, width, height, color, blockLight, skyLight);
            case Z -> new LodQuad(face, u, v, layer, width, height, color, blockLight, skyLight);
        };
    }
}
