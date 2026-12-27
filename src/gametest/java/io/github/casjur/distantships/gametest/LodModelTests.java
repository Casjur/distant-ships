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
import io.github.casjur.distantships.model.LodQuad;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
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
        helper.assertValueEqual(mesh(model).size(), 6, "quads");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void closedInteriorIsHidden(GameTestHelper helper) {
        LodModel model = LodModelBuilder.build(stoneCube(5, pos -> isShell(pos, 5)));
        helper.assertValueEqual(mesh(model).size(), 6, "quads");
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
    public static void hiddenBlocksAreLeftOut(GameTestHelper helper) {
        BlockState gold = Blocks.GOLD_BLOCK.defaultBlockState();
        LodModel model = LodModelBuilder.build(cube(5, pos ->
                pos.equals(new BlockPos(2, 2, 2)) ? gold : Blocks.STONE.defaultBlockState()));
        helper.assertValueEqual(model.palette(), List.of(Blocks.STONE.defaultBlockState()), "blocks");
        helper.assertValueEqual(model.cell(2, 2, 2), LodModel.HIDDEN, "cell in the middle");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void coarserModelHasLargerCells(GameTestHelper helper) {
        LodModel model = LodModelBuilder.build(stoneCube(65, pos -> isShell(pos, 65))).coarser();
        helper.assertValueEqual(model.cellSize(), 2, "cell size");
        helper.assertValueEqual(model.sizeX(), 33, "width");
        helper.assertValueEqual(mesh(model).size(), 6, "quads");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void hugeModelsGetLargerCells(GameTestHelper helper) {
        LodModel model = LodModelBuilder.build(stoneCube(130, pos -> isShell(pos, 130)));
        helper.assertValueEqual(model.cellSize(), 2, "cell size");
        helper.assertValueEqual(mesh(model).size(), 6, "quads");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void fingerprintNoticesChanges(GameTestHelper helper) {
        long before = stoneCube(20, pos -> true).fingerprint();
        helper.assertValueEqual(stoneCube(20, pos -> true).fingerprint(), before, "fingerprint of the same blocks");
        helper.assertTrue(stoneCube(20, pos -> !pos.equals(new BlockPos(3, 17, 5))).fingerprint() != before,
                "The missing block was not noticed");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void realSubLevelCanBeRead(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        LodModel model = LodModelBuilder.build(BlockSnapshot.of(subLevel));
        SubLevelContainer.getContainer(helper.getLevel()).removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);

        helper.assertValueEqual(model.sizeX() * model.sizeY() * model.sizeZ(), 10, "cells");
        helper.assertValueEqual(model.palette(), List.of(Blocks.STONE.defaultBlockState()), "blocks");
        helper.assertValueEqual(mesh(model).size(), 6, "quads");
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

    private static List<LodQuad> mesh(LodModel model) {
        return LodMesher.mesh(model, (state, face) -> 0xFFFFFF);
    }

    private static BlockSnapshot stoneCube(int size, Predicate<BlockPos> hasBlock) {
        return cube(size, pos -> (hasBlock.test(pos) ? Blocks.STONE : Blocks.AIR).defaultBlockState());
    }

    /** Makes a cube of blocks with its lowest corner at 0, 0, 0. */
    private static BlockSnapshot cube(int size, Function<BlockPos, BlockState> blocks) {
        Long2ObjectMap<PalettedContainer<BlockState>> sections = new Long2ObjectOpenHashMap<>();
        BlockPos max = new BlockPos(size - 1, size - 1, size - 1);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.ZERO, max)) {
            sections.computeIfAbsent(SectionPos.asLong(pos), key -> new PalettedContainer<>(
                            Block.BLOCK_STATE_REGISTRY, Blocks.AIR.defaultBlockState(),
                            PalettedContainer.Strategy.SECTION_STATES))
                    .set(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, blocks.apply(pos));
        }
        return new BlockSnapshot(BlockPos.ZERO, max, sections);
    }
}
