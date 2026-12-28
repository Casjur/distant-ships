package io.github.casjur.distantships.client.mesh;

import io.github.casjur.distantships.model.LodModel;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.level.material.FluidState;

/** Shows the cells of a model as if they were blocks in a level, for blocks that look at the ones next to them. */
record LodModelView(LodModel model) implements BlockAndTintGetter {
    @Override
    public BlockState getBlockState(BlockPos pos) {
        short cell = model.cell(pos.getX(), pos.getY(), pos.getZ());
        if (cell == LodModel.HIDDEN) {
            // What is there is not known, but it cannot be seen through.
            return Blocks.STONE.defaultBlockState();
        }
        return cell == LodModel.EMPTY ? Blocks.AIR.defaultBlockState() : model.block(cell).state();
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        return getBlockState(pos).getFluidState();
    }

    @Nullable
    @Override
    public BlockEntity getBlockEntity(BlockPos pos) {
        return null;
    }

    @Override
    public float getShade(Direction direction, boolean isShaded) {
        return 1;
    }

    @Override
    public LevelLightEngine getLightEngine() {
        return Minecraft.getInstance().level.getLightEngine();
    }

    @Override
    public int getBrightness(LightLayer layer, BlockPos pos) {
        return LightEngine.MAX_LEVEL;
    }

    @Override
    public int getRawBrightness(BlockPos pos, int darkness) {
        return LightEngine.MAX_LEVEL - darkness;
    }

    @Override
    public int getBlockTint(BlockPos pos, ColorResolver resolver) {
        return -1;
    }

    @Override
    public int getHeight() {
        return model.sizeY();
    }

    @Override
    public int getMinBuildHeight() {
        return 0;
    }
}
