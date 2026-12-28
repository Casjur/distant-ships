package io.github.casjur.distantships.client.mesh;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.casjur.distantships.model.LodBlock;
import io.github.casjur.distantships.model.LodLight;
import io.github.casjur.distantships.model.LodModel;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.client.model.data.ModelData;

/**
 * Draws a model with the real shapes and textures of its blocks, for models that are nearby. Safe to use on any thread.
 *
 * <p>Only for models with cells of one block. Most things that a block entity draws itself, such as water wheels, are
 * missing.
 */
public final class DetailedMesher {
    private static final Direction[] DIRECTIONS = Direction.values();

    /** How much darker a corner gets for each block around it, like Minecraft does. */
    private static final float SHADOW = 0.2f;

    private final LodModel model;
    private final LodModelView blocks;
    private final LodLight light;
    private final BufferBuilder builder;
    private final PoseStack pose = new PoseStack();
    private final RandomSource random = RandomSource.create();
    private final FurnitureShapes furnitureShapes = new FurnitureShapes();

    private final float[] cornerBrightness = new float[4];
    private final int[] cornerLight = new int[4];

    private DetailedMesher(LodModel model, BufferBuilder builder) {
        this.model = model;
        this.blocks = new LodModelView(model);
        this.light = LodLight.of(model);
        this.builder = builder;
    }

    public static void mesh(LodModel model, BufferBuilder builder) {
        DetailedMesher mesher = new DetailedMesher(model, builder);
        for (int y = 0; y < model.sizeY(); y++) {
            for (int z = 0; z < model.sizeZ(); z++) {
                for (int x = 0; x < model.sizeX(); x++) {
                    if (model.cell(x, y, z) > LodModel.EMPTY) {
                        mesher.addBlock(model.block(model.cell(x, y, z)), x, y, z);
                    }
                }
            }
        }
    }

    private void addBlock(LodBlock block, int x, int y, int z) {
        BlockState state = block.state();
        if (state.getBlock() instanceof LiquidBlock) {
            addLiquid(state, x, y, z);
            return;
        }
        pose.pushPose();
        pose.translate(x, y, z);
        TextureAtlasSprite furniture = FurnitureShapes.texture(state);
        if (furniture == null) {
            addShape(block, x, y, z);
        } else {
            furnitureShapes.draw(state, furniture, pose, builder, lightInside(x, y, z));
        }
        pose.popPose();
    }

    private void addShape(LodBlock block, int x, int y, int z) {
        BlockState state = block.state();
        BakedModel shape = BlockShapes.get(block);
        long seed = state.getSeed(model.origin().offset(x, y, z));
        ModelData data = ImitatedModelData.get(block, blocks, new BlockPos(x, y, z));
        for (Direction side : DIRECTIONS) {
            if (isSideVisible(state, x, y, z, side)) {
                addQuads(state, quads(shape, state, data, side, seed), x, y, z, side);
            }
        }
        addQuads(state, quads(shape, state, data, null, seed), x, y, z, null);
    }

    private void addLiquid(BlockState state, int x, int y, int z) {
        FluidState liquid = state.getFluidState();
        short above = model.cell(x, y + 1, z);
        boolean isCovered = above > LodModel.EMPTY
                && model.block(above).state().getFluidState().getType().isSame(liquid.getType());
        float height = isCovered ? 1 : liquid.getOwnHeight();
        pose.pushPose();
        pose.translate(x, y, z);
        for (Direction side : DIRECTIONS) {
            if (isSideVisible(state, x, y, z, side)) {
                LiquidShapes.drawSide(liquid, side, height, pose.last(), builder, lightInside(x, y, z));
            }
        }
        pose.popPose();
    }

    private List<BakedQuad> quads(
            BakedModel shape, BlockState state, ModelData data, @Nullable Direction side, long seed) {
        random.setSeed(seed);
        return shape.getQuads(state, side, random, data, null);
    }

    private boolean isSideVisible(BlockState state, int x, int y, int z, Direction side) {
        short neighbor = model.cell(x + side.getStepX(), y + side.getStepY(), z + side.getStepZ());
        if (neighbor <= LodModel.EMPTY) {
            return neighbor == LodModel.EMPTY;
        }
        BlockState neighborState = model.block(neighbor).state();
        return !LodModel.isOpaque(neighborState) && !state.skipRendering(neighborState, side);
    }

    /** @param side the side of the block that the quads lie against, or null if they are somewhere inside it */
    private void addQuads(BlockState state, List<BakedQuad> quads, int x, int y, int z, @Nullable Direction side) {
        for (BakedQuad quad : quads) {
            for (int corner = 0; corner < 4; corner++) {
                if (side == null) {
                    cornerBrightness[corner] = 1;
                    cornerLight[corner] = lightInside(x, y, z);
                } else {
                    lightCorner(quad, corner, x, y, z, side);
                }
            }

            int tint = quad.isTinted()
                    ? Minecraft.getInstance().getBlockColors().getColor(state, null, null, quad.getTintIndex())
                    : -1;
            builder.putBulkData(pose.last(), quad, cornerBrightness, (tint >> 16 & 255) / 255f,
                    (tint >> 8 & 255) / 255f, (tint & 255) / 255f, 1, cornerLight, OverlayTexture.NO_OVERLAY, false);
        }
    }

    private int lightInside(int x, int y, int z) {
        return LightTexture.pack(light.block(x, y, z), light.sky(x, y, z));
    }

    /** Averages the light of the four cells that touch the corner, on the outside of the side. */
    private void lightCorner(BakedQuad quad, int corner, int x, int y, int z, Direction side) {
        int[] vertices = quad.getVertices();
        int start = corner * vertices.length / 4;
        int cornerX = side.getStepX() != 0 ? 0 : outward(vertices[start]);
        int cornerY = side.getStepY() != 0 ? 0 : outward(vertices[start + 1]);
        int cornerZ = side.getStepZ() != 0 ? 0 : outward(vertices[start + 2]);

        int blockLight = 0;
        int skyLight = 0;
        int open = 0;
        for (int i = 0; i < 4; i++) {
            // The two directions along the side are the ones in which the corner is not 0.
            boolean first = (i & 1) != 0;
            boolean second = (i & 2) != 0;
            int offsetX = cornerX != 0 && first ? cornerX : 0;
            int offsetY = cornerY != 0 && (cornerX != 0 ? second : first) ? cornerY : 0;
            int offsetZ = cornerZ != 0 && second ? cornerZ : 0;
            int cellX = x + side.getStepX() + offsetX;
            int cellY = y + side.getStepY() + offsetY;
            int cellZ = z + side.getStepZ() + offsetZ;
            if (!isOpaque(cellX, cellY, cellZ)) {
                blockLight += light.block(cellX, cellY, cellZ);
                skyLight += light.sky(cellX, cellY, cellZ);
                open++;
            }
        }
        cornerBrightness[corner] = 1 - SHADOW * (4 - open);
        cornerLight[corner] = open == 0 ? 0 : LightTexture.pack(blockLight / open, skyLight / open);
    }

    private boolean isOpaque(int x, int y, int z) {
        short cell = model.cell(x, y, z);
        return cell == LodModel.HIDDEN || cell > LodModel.EMPTY && LodModel.isOpaque(model.block(cell).state());
    }

    private static int outward(int coordinate) {
        return Float.intBitsToFloat(coordinate) < 0.5f ? -1 : 1;
    }
}
