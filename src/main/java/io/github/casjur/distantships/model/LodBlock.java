package io.github.casjur.distantships.model;

import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A block in a model.
 *
 * @param data the blocks that it imitates, see {@link ImitatedBlocks}, or null for normal blocks. Do not change it.
 */
public record LodBlock(BlockState state, @Nullable CompoundTag data) {
    public LodBlock(BlockState state) {
        this(state, null);
    }
}
