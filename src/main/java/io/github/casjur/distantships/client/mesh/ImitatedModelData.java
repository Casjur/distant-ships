package io.github.casjur.distantships.client.mesh;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.LodBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.client.model.data.ModelData;

/**
 * Tells the model of a block like a copycat which blocks it imitates. It lets the block entity do that, so this works
 * for every mod. Safe to use on any thread.
 */
final class ImitatedModelData {
    private ImitatedModelData() {}

    static ModelData get(LodBlock block, BlockAndTintGetter blocks, BlockPos pos) {
        ClientLevel level = Minecraft.getInstance().level;
        if (block.data() == null || level == null || !(block.state().getBlock() instanceof EntityBlock entityBlock)) {
            return ModelData.EMPTY;
        }
        try {
            BlockEntity blockEntity = entityBlock.newBlockEntity(pos, block.state());
            if (blockEntity == null) {
                return ModelData.EMPTY;
            }
            blockEntity.handleUpdateTag(block.data().copy(), level.registryAccess());
            return Minecraft.getInstance().getBlockRenderer().getBlockModel(block.state())
                    .getModelData(blocks, pos, block.state(), blockEntity.getModelData());
        } catch (RuntimeException e) {
            // One block that does not work this way should not stop the rest of the model.
            DistantShips.LOGGER.debug("Could not find out what {} looks like", block, e);
            return ModelData.EMPTY;
        }
    }
}
