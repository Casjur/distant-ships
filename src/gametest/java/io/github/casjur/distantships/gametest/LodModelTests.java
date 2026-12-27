package io.github.casjur.distantships.gametest;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.BlockSnapshot;
import io.github.casjur.distantships.model.LodMesher;
import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodModelBuilder;
import io.github.casjur.distantships.model.LodModelCodec;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class LodModelTests {
    @GameTest(template = "empty")
    public static void sidesAreMergedIntoOneQuad(GameTestHelper helper) {
        LodModel model = LodModelBuilder.build(stoneCube(20, pos -> true));
        helper.assertValueEqual(model.cellSize(), 1, "cell size");
        helper.assertValueEqual(LodMesher.mesh(model).size(), 6, "quads");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void closedInteriorIsHidden(GameTestHelper helper) {
        LodModel model = LodModelBuilder.build(stoneCube(5, pos -> isShell(pos, 5)));
        helper.assertValueEqual(LodMesher.mesh(model).size(), 6, "quads");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void openInteriorIsVisible(GameTestHelper helper) {
        BlockPos hole = new BlockPos(2, 4, 2);
        LodModel model = LodModelBuilder.build(stoneCube(5, pos -> isShell(pos, 5) && !pos.equals(hole)));
        helper.assertValueEqual(model.cell(2, 2, 2), LodModel.EMPTY, "cell in the middle");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void largeModelsGetLargerCells(GameTestHelper helper) {
        LodModel model = LodModelBuilder.build(stoneCube(65, pos -> true));
        helper.assertValueEqual(model.cellSize(), 2, "cell size");
        helper.assertValueEqual(model.sizeX(), 33, "width");
        helper.assertValueEqual(LodMesher.mesh(model).size(), 6, "quads");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void realSubLevelCanBeRead(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        LodModel model = LodModelBuilder.build(BlockSnapshot.of(subLevel));
        SubLevelContainer.getContainer(helper.getLevel()).removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);

        helper.assertValueEqual(model.sizeX() * model.sizeY() * model.sizeZ(), 6, "cells");
        helper.assertValueEqual(model.palette(), List.of(Blocks.STONE.defaultBlockState()), "blocks");
        helper.assertValueEqual(LodMesher.mesh(model).size(), 6, "quads");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void modelSurvivesEncoding(GameTestHelper helper) throws IOException {
        LodModel model = LodModelBuilder.build(stoneCube(5, pos -> isShell(pos, 5)));
        byte[] bytes = LodModelCodec.encode(model);
        LodModel decoded = LodModelCodec.decode(bytes, helper.getLevel().holderLookup(Registries.BLOCK));
        helper.assertValueEqual(decoded.palette(), model.palette(), "blocks");
        helper.assertTrue(Arrays.equals(decoded.cells(), model.cells()), "The cells changed");
        helper.assertTrue(Arrays.equals(LodModelCodec.encode(decoded), bytes), "The same model gave other bytes");
        helper.succeed();
    }

    private static boolean isShell(BlockPos pos, int size) {
        return pos.getX() % (size - 1) == 0 || pos.getY() % (size - 1) == 0 || pos.getZ() % (size - 1) == 0;
    }

    /** Makes a cube of stone with its lowest corner at 0, 0, 0, containing only the chosen positions. */
    private static BlockSnapshot stoneCube(int size, Predicate<BlockPos> hasBlock) {
        Long2ObjectMap<PalettedContainer<BlockState>> sections = new Long2ObjectOpenHashMap<>();
        BlockPos max = new BlockPos(size - 1, size - 1, size - 1);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.ZERO, max)) {
            if (hasBlock.test(pos)) {
                sections.computeIfAbsent(SectionPos.asLong(pos), key -> new PalettedContainer<>(
                                Block.BLOCK_STATE_REGISTRY, Blocks.AIR.defaultBlockState(),
                                PalettedContainer.Strategy.SECTION_STATES))
                        .set(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, Blocks.STONE.defaultBlockState());
            }
        }
        return new BlockSnapshot(BlockPos.ZERO, max, sections);
    }
}
