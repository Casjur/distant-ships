package io.github.casjur.distantships.model;

import io.github.casjur.distantships.DistantShips;
import javax.annotation.Nullable;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Finds out what blocks like copycats look like. They keep the blocks that they imitate in their block entity. */
final class ImitatedBlocks {
    /** Server owners can add blocks of other mods to this tag. */
    private static final TagKey<Block> IMITATES_BLOCKS = TagKey.create(
            Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(DistantShips.MODID, "imitates_blocks"));

    private ImitatedBlocks() {}

    /**
     * Returns the part of the data of a block entity that names other blocks, or null if there is none. The rest, such
     * as items, is left out. Must be called on the thread that owns the block entity.
     */
    @Nullable
    static CompoundTag of(@Nullable BlockEntity blockEntity) {
        if (blockEntity == null || blockEntity.getLevel() == null
                || !blockEntity.getBlockState().is(IMITATES_BLOCKS)) {
            return null;
        }
        // This is what players nearby get, so it has nothing that they are not supposed to know.
        CompoundTag blocks = onlyBlocks(blockEntity.getUpdateTag(blockEntity.getLevel().registryAccess()));
        return blocks.isEmpty() ? null : blocks;
    }

    /** The same for a block entity that is not loaded. Safe to use on any thread. */
    @Nullable
    static CompoundTag ofSaved(BlockState state, CompoundTag blockEntity) {
        CompoundTag blocks = state.is(IMITATES_BLOCKS) ? onlyBlocks(blockEntity) : new CompoundTag();
        return blocks.isEmpty() ? null : blocks;
    }

    private static CompoundTag onlyBlocks(CompoundTag tag) {
        CompoundTag result = new CompoundTag();
        for (String key : tag.getAllKeys()) {
            if (tag.get(key) instanceof CompoundTag child) {
                CompoundTag blocks = isBlock(child) ? child.copy() : onlyBlocks(child);
                if (!blocks.isEmpty()) {
                    result.put(key, blocks);
                }
            }
        }
        return result;
    }

    /** Whether this was made by {@link net.minecraft.nbt.NbtUtils#writeBlockState}. */
    private static boolean isBlock(CompoundTag tag) {
        ResourceLocation name = tag.contains("Name", Tag.TAG_STRING)
                ? ResourceLocation.tryParse(tag.getString("Name")) : null;
        return name != null && BuiltInRegistries.BLOCK.containsKey(name);
    }
}
