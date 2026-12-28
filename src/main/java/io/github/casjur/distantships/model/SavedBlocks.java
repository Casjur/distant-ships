package io.github.casjur.distantships.model;

import com.mojang.serialization.Codec;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;

/** Reads the blocks of a sub-level that is not loaded, from what Sable saved about it. Safe to use on any thread. */
public final class SavedBlocks {
    private static final Codec<PalettedContainer<BlockState>> SECTION_CODEC = PalettedContainer.codecRW(
            Block.BLOCK_STATE_REGISTRY, BlockState.CODEC, PalettedContainer.Strategy.SECTION_STATES,
            Blocks.AIR.defaultBlockState());

    private final Long2ObjectMap<PalettedContainer<BlockState>> sections = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectMap<CompoundTag> data = new Long2ObjectOpenHashMap<>();
    private final BlockPos.MutableBlockPos min =
            new BlockPos.MutableBlockPos(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
    private final BlockPos.MutableBlockPos max =
            new BlockPos.MutableBlockPos(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);

    private SavedBlocks() {}

    /**
     * @param plot          what Sable saved about the plot
     * @param firstChunk    the first chunk of the plot
     * @param lowestSection the height of the lowest section in the level
     */
    public static BlockSnapshot read(CompoundTag plot, ChunkPos firstChunk, int lowestSection) {
        SavedBlocks blocks = new SavedBlocks();
        CompoundTag chunks = plot.getCompound("chunks");
        for (String key : chunks.getAllKeys()) {
            ChunkPos local = new ChunkPos(Long.parseLong(key));
            blocks.readChunk(chunks.getCompound(key),
                    new ChunkPos(firstChunk.x + local.x, firstChunk.z + local.z), lowestSection);
        }
        return blocks.sections.isEmpty()
                ? new BlockSnapshot(BlockPos.ZERO, BlockPos.ZERO, blocks.sections, blocks.data)
                : new BlockSnapshot(blocks.min.immutable(), blocks.max.immutable(), blocks.sections, blocks.data);
    }

    private void readChunk(CompoundTag chunk, ChunkPos pos, int lowestSection) {
        CompoundTag savedSections = chunk.getCompound("sections");
        for (String index : savedSections.getAllKeys()) {
            readSection(savedSections.getCompound(index),
                    SectionPos.of(pos, lowestSection + Integer.parseInt(index)));
        }
        for (Tag blockEntity : chunk.getList("block_entities", Tag.TAG_COMPOUND)) {
            readBlockEntity((CompoundTag) blockEntity);
        }
    }

    private void readSection(CompoundTag saved, SectionPos pos) {
        // Blocks of mods that were removed become air, just like when the sub-level is loaded.
        PalettedContainer<BlockState> section = SECTION_CODEC
                .parse(NbtOps.INSTANCE, saved.getCompound("block_states"))
                .promotePartial(error -> {})
                .getOrThrow();
        boolean isEmpty = true;
        for (int y = 0; y < SectionPos.SECTION_SIZE; y++) {
            for (int z = 0; z < SectionPos.SECTION_SIZE; z++) {
                for (int x = 0; x < SectionPos.SECTION_SIZE; x++) {
                    if (!section.get(x, y, z).isAir()) {
                        include(pos.minBlockX() + x, pos.minBlockY() + y, pos.minBlockZ() + z);
                        isEmpty = false;
                    }
                }
            }
        }
        if (!isEmpty) {
            sections.put(pos.asLong(), section);
        }
    }

    private void include(int x, int y, int z) {
        min.set(Math.min(min.getX(), x), Math.min(min.getY(), y), Math.min(min.getZ(), z));
        max.set(Math.max(max.getX(), x), Math.max(max.getY(), y), Math.max(max.getZ(), z));
    }

    private void readBlockEntity(CompoundTag blockEntity) {
        BlockPos pos = BlockEntity.getPosFromTag(blockEntity);
        PalettedContainer<BlockState> section = sections.get(SectionPos.asLong(pos));
        if (section != null) {
            BlockState state = section.get(SectionPos.sectionRelative(pos.getX()),
                    SectionPos.sectionRelative(pos.getY()), SectionPos.sectionRelative(pos.getZ()));
            CompoundTag imitated = ImitatedBlocks.ofSaved(state, blockEntity);
            if (imitated != null) {
                data.put(pos.asLong(), imitated);
            }
        }
    }
}
