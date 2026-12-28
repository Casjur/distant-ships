package io.github.casjur.distantships.client.mesh;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.LodBlock;
import io.github.casjur.distantships.model.LodModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.data.ModelData;

/** Gives the average colour of the texture on each side of a block. Safe to use on any thread. */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.CLIENT)
final class BlockFaceColors {
    private static final Map<LodBlock, int[]> COLORS = new ConcurrentHashMap<>();

    /** Where a vertex has its texture coordinates, and how long a vertex is, in {@link BakedQuad#getVertices}. */
    private static final int U_OFFSET = 4;
    private static final int V_OFFSET = 5;
    private static final int VERTEX_LENGTH = 8;

    private BlockFaceColors() {}

    /** @return the colour as 0xRRGGBB */
    static int get(LodBlock block, Direction face) {
        return COLORS.computeIfAbsent(block, BlockFaceColors::compute)[face.ordinal()];
    }

    /** Resource packs can change the textures. */
    @SubscribeEvent
    static void onModelsLoaded(ModelEvent.BakingCompleted event) {
        COLORS.clear();
    }

    private static int[] compute(LodBlock block) {
        BlockState state = block.state();
        ModelData data = ImitatedModelData.get(block, new LodModelView(LodModel.of(block)), BlockPos.ZERO);
        int mapColor = state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).col;
        int[] colors = new int[Direction.values().length];
        for (Direction face : Direction.values()) {
            try {
                colors[face.ordinal()] = compute(block, data, face, mapColor);
            } catch (RuntimeException e) {
                // Models can come from any mod, and some may not work without a level.
                DistantShips.LOGGER.debug("Using the map colour for the {} side of {}", face, state, e);
                colors[face.ordinal()] = mapColor;
            }
        }
        return colors;
    }

    private static int compute(LodBlock block, ModelData data, Direction face, int fallback) {
        BlockState state = block.state();
        Average average = new Average();
        if (state.getBlock() instanceof LiquidBlock) {
            average.add(LiquidShapes.texture(state.getFluidState()), LiquidShapes.tint(state.getFluidState()));
            return average.isEmpty() ? fallback : average.get();
        }
        BakedModel model = BlockShapes.get(block);
        TextureAtlasSprite furniture = FurnitureShapes.texture(state);
        if (furniture != null) {
            average.add(furniture, FurnitureShapes.tint(state));
            return average.isEmpty() ? fallback : average.get();
        }
        for (BakedQuad quad : quads(model, state, data, face)) {
            int tint = quad.isTinted()
                    ? Minecraft.getInstance().getBlockColors().getColor(state, null, null, quad.getTintIndex())
                    : -1;
            average.add(quad, tint);
        }
        if (average.isEmpty()) {
            // Some blocks are drawn by code instead of a model, but still have a texture for their particles.
            average.add(model.getParticleIcon(data), -1);
        }
        return average.isEmpty() ? fallback : average.get();
    }

    private static List<BakedQuad> quads(BakedModel model, BlockState state, ModelData data, Direction face) {
        List<BakedQuad> quads =
                new ArrayList<>(model.getQuads(state, face, RandomSource.create(0), data, null));
        // Quads that do not touch the side of the block are listed separately.
        for (BakedQuad quad : model.getQuads(state, null, RandomSource.create(0), data, null)) {
            if (quad.getDirection() == face) {
                quads.add(quad);
            }
        }
        return quads;
    }

    private static final class Average {
        private long red;
        private long green;
        private long blue;
        private long weight;

        /** Adds the part of the texture that the quad uses. */
        void add(BakedQuad quad, int tint) {
            float minU = Float.MAX_VALUE;
            float minV = Float.MAX_VALUE;
            float maxU = -Float.MAX_VALUE;
            float maxV = -Float.MAX_VALUE;
            int[] vertices = quad.getVertices();
            for (int vertex = 0; vertex < vertices.length; vertex += VERTEX_LENGTH) {
                float u = Float.intBitsToFloat(vertices[vertex + U_OFFSET]);
                float v = Float.intBitsToFloat(vertices[vertex + V_OFFSET]);
                minU = Math.min(minU, u);
                minV = Math.min(minV, v);
                maxU = Math.max(maxU, u);
                maxV = Math.max(maxV, v);
            }

            TextureAtlasSprite sprite = quad.getSprite();
            int width = sprite.contents().width();
            int height = sprite.contents().height();
            int startX = pixel(minU, sprite.getU0(), sprite.getU1(), width, 0, width - 1);
            int startY = pixel(minV, sprite.getV0(), sprite.getV1(), height, 0, height - 1);
            int endX = pixel(maxU, sprite.getU0(), sprite.getU1(), width, startX + 1, width);
            int endY = pixel(maxV, sprite.getV0(), sprite.getV1(), height, startY + 1, height);
            add(sprite, startX, startY, endX, endY, tint);
        }

        void add(TextureAtlasSprite sprite, int tint) {
            add(sprite, 0, 0, sprite.contents().width(), sprite.contents().height(), tint);
        }

        private static int pixel(float coordinate, float start, float end, int size, int min, int max) {
            return Mth.clamp(Math.round((coordinate - start) / (end - start) * size), min, max);
        }

        private void add(TextureAtlasSprite sprite, int startX, int startY, int endX, int endY, int tint) {
            for (int y = startY; y < endY; y++) {
                for (int x = startX; x < endX; x++) {
                    int color = sprite.getPixelRGBA(0, x, y);
                    int alpha = FastColor.ABGR32.alpha(color);
                    red += (long) alpha * FastColor.ABGR32.red(color) * FastColor.ARGB32.red(tint) / 255;
                    green += (long) alpha * FastColor.ABGR32.green(color) * FastColor.ARGB32.green(tint) / 255;
                    blue += (long) alpha * FastColor.ABGR32.blue(color) * FastColor.ARGB32.blue(tint) / 255;
                    weight += alpha;
                }
            }
        }

        boolean isEmpty() {
            return weight == 0;
        }

        int get() {
            return FastColor.ARGB32.color(0, (int) (red / weight), (int) (green / weight), (int) (blue / weight));
        }
    }
}
