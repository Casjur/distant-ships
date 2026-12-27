package io.github.casjur.distantships.model;

import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * A copy of a ship's blocks that can be read from any thread.
 *
 * @param min      the lowest corner of the ship, in the coordinates of Sable's plot
 * @param max      the highest corner of the ship, inclusive
 * @param sections the ship's blocks, by {@link SectionPos#asLong(int, int, int)}
 */
public record ShipSnapshot(BlockPos min, BlockPos max, Long2ObjectMap<PalettedContainer<BlockState>> sections) {
    /** Copies the blocks of a ship. Must be called on the thread that owns the ship's level. */
    public static ShipSnapshot of(SubLevel ship) {
        Long2ObjectMap<PalettedContainer<BlockState>> sections = new Long2ObjectOpenHashMap<>();
        for (PlotChunkHolder holder : ship.getPlot().getLoadedChunks()) {
            LevelChunk chunk = holder.getChunk();
            for (int i = 0; i < chunk.getSectionsCount(); i++) {
                LevelChunkSection section = chunk.getSection(i);
                if (!section.hasOnlyAir()) {
                    long pos = SectionPos.asLong(chunk.getPos().x, chunk.getSectionYFromSectionIndex(i), chunk.getPos().z);
                    sections.put(pos, section.getStates().copy());
                }
            }
        }

        BoundingBox3ic bounds = ship.getPlot().getBoundingBox();
        return new ShipSnapshot(
                new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()),
                new BlockPos(bounds.maxX(), bounds.maxY(), bounds.maxZ()),
                sections);
    }

    public BlockState getBlockState(int x, int y, int z) {
        PalettedContainer<BlockState> section = sections.get(SectionPos.asLong(
                SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(y), SectionPos.blockToSectionCoord(z)));
        if (section == null) {
            return Blocks.AIR.defaultBlockState();
        }
        return section.get(
                SectionPos.sectionRelative(x), SectionPos.sectionRelative(y), SectionPos.sectionRelative(z));
    }
}
