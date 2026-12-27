package io.github.casjur.distantships.model;

import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * A copy of a group of blocks that can be read from any thread.
 *
 * @param min      the lowest corner of the blocks, in the coordinates of Sable's plot
 * @param max      the highest corner of the blocks, inclusive
 * @param sections the blocks, by {@link SectionPos#asLong(int, int, int)}
 */
public record BlockSnapshot(BlockPos min, BlockPos max, Long2ObjectMap<PalettedContainer<BlockState>> sections) {
    /** Copies the blocks of a sub-level. Must be called on the thread that owns its level. */
    public static BlockSnapshot of(SubLevel subLevel) {
        Long2ObjectMap<PalettedContainer<BlockState>> sections = new Long2ObjectOpenHashMap<>();
        for (PlotChunkHolder holder : subLevel.getPlot().getLoadedChunks()) {
            LevelChunk chunk = holder.getChunk();
            for (int i = 0; i < chunk.getSectionsCount(); i++) {
                LevelChunkSection section = chunk.getSection(i);
                if (!section.hasOnlyAir()) {
                    int sectionY = chunk.getSectionYFromSectionIndex(i);
                    long pos = SectionPos.asLong(chunk.getPos().x, sectionY, chunk.getPos().z);
                    sections.put(pos, section.getStates().copy());
                }
            }
        }

        BoundingBox3ic bounds = subLevel.getPlot().getBoundingBox();
        return new BlockSnapshot(
                new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()),
                new BlockPos(bounds.maxX(), bounds.maxY(), bounds.maxZ()),
                sections);
    }

    /** Copies all blocks between two corners. Must be called on the thread that owns them. */
    public static BlockSnapshot of(BlockGetter blocks, BlockPos min, BlockPos max) {
        Long2ObjectMap<PalettedContainer<BlockState>> sections = new Long2ObjectOpenHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            BlockState state = blocks.getBlockState(pos);
            if (!state.isAir()) {
                sections.computeIfAbsent(SectionPos.asLong(pos), unused -> new PalettedContainer<>(
                                Block.BLOCK_STATE_REGISTRY, Blocks.AIR.defaultBlockState(),
                                PalettedContainer.Strategy.SECTION_STATES))
                        .set(SectionPos.sectionRelative(pos.getX()), SectionPos.sectionRelative(pos.getY()),
                                SectionPos.sectionRelative(pos.getZ()), state);
            }
        }
        return new BlockSnapshot(min, max, sections);
    }

    /** Returns a number that is practically always different if the blocks are. Only valid until the game stops. */
    public long fingerprint() {
        long result = min.asLong() * 31 + max.asLong();
        for (Long2ObjectMap.Entry<PalettedContainer<BlockState>> section : sections.long2ObjectEntrySet()) {
            long hash = section.getLongKey();
            for (int i = 0; i < LevelChunkSection.SECTION_SIZE; i++) {
                int block = Block.getId(section.getValue().get(i & 15, i >> 8, i >> 4 & 15));
                hash = HashCommon.mix(hash + block);
            }
            // Adding makes the order of the sections irrelevant.
            result += hash;
        }
        return result;
    }

    public BlockState getBlockState(int x, int y, int z) {
        long pos = SectionPos.asLong(
                SectionPos.blockToSectionCoord(x),
                SectionPos.blockToSectionCoord(y),
                SectionPos.blockToSectionCoord(z));
        PalettedContainer<BlockState> section = sections.get(pos);
        if (section == null) {
            return Blocks.AIR.defaultBlockState();
        }
        return section.get(
                SectionPos.sectionRelative(x), SectionPos.sectionRelative(y), SectionPos.sectionRelative(z));
    }
}
