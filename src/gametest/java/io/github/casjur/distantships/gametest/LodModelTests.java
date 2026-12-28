package io.github.casjur.distantships.gametest;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.BlockSnapshot;
import io.github.casjur.distantships.model.LodAssembly;
import io.github.casjur.distantships.model.LodBlock;
import io.github.casjur.distantships.model.LodLight;
import io.github.casjur.distantships.model.LodMesher;
import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodModelBuilder;
import io.github.casjur.distantships.model.LodModelCodec;
import io.github.casjur.distantships.model.LodQuad;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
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
        helper.assertValueEqual(model.palette(), List.of(new LodBlock(Blocks.STONE.defaultBlockState())), "blocks");
        helper.assertValueEqual(model.cell(2, 2, 2), LodModel.HIDDEN, "cell in the middle");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void blocksBehindGlassAreVisible(GameTestHelper helper) {
        BlockPos window = new BlockPos(2, 2, 0);
        LodModel model = LodModelBuilder.build(cube(5, pos -> pos.equals(window)
                ? Blocks.GLASS.defaultBlockState() : Blocks.STONE.defaultBlockState()));
        helper.assertTrue(model.cell(2, 2, 1) > LodModel.EMPTY, "The block behind the window is hidden");
        helper.assertValueEqual(model.cell(2, 2, 2), LodModel.HIDDEN, "cell behind that");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void lampsLightTheInside(GameTestHelper helper) {
        BlockPos window = new BlockPos(4, 4, 0);
        BlockPos lamp = new BlockPos(4, 4, 4);
        LodModel model = LodModelBuilder.build(cube(9, pos -> pos.equals(lamp) ? Blocks.GLOWSTONE.defaultBlockState()
                : isShell(pos, 9) && !pos.equals(window) ? Blocks.STONE.defaultBlockState()
                : Blocks.AIR.defaultBlockState()));
        LodLight light = LodLight.of(model);
        helper.assertValueEqual(light.block(4, 4, 1), 12, "lamp light near the window");
        helper.assertValueEqual(light.sky(4, 4, 0), 14, "sky light in the window");
        helper.assertValueEqual(light.sky(4, 4, 3), 11, "sky light inside");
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

    /** Otherwise players have to download it again when the server has restarted. */
    @GameTest(template = "empty")
    public static void firstBlockWinsWhenEquallyCommon(GameTestHelper helper) {
        List<Block> row = List.of(Blocks.STONE, Blocks.DIRT, Blocks.SAND, Blocks.CLAY, Blocks.GOLD_BLOCK,
                Blocks.IRON_BLOCK, Blocks.OAK_LOG, Blocks.BRICKS, Blocks.MUD, Blocks.OBSIDIAN);
        LodModel model = LodModelBuilder.build(cube(130, pos ->
                (pos.getY() == 0 && pos.getZ() == 0 && pos.getX() < row.size() ? row.get(pos.getX()) : Blocks.AIR)
                        .defaultBlockState()));
        helper.assertValueEqual(model.cellSize(), 2, "cell size");
        helper.assertValueEqual(model.palette().stream().map(block -> block.state().getBlock()).toList(),
                List.of(Blocks.STONE, Blocks.SAND, Blocks.GOLD_BLOCK, Blocks.OAK_LOG, Blocks.MUD), "blocks");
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
        helper.assertValueEqual(model.palette(), List.of(new LodBlock(Blocks.STONE.defaultBlockState())), "blocks");
        helper.assertValueEqual(mesh(model).size(), 6, "quads");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void modelSurvivesEncoding(GameTestHelper helper) throws IOException {
        LodModel body = LodModelBuilder.build(stoneCube(5, pos -> isShell(pos, 5)));
        LodModel part = LodModelBuilder.build(stoneCube(3, pos -> true));
        byte[] bytes = LodModelCodec.encode(new LodAssembly(body, List.of(part)));
        LodAssembly decoded = LodModelCodec.decode(bytes, helper.getLevel().holderLookup(Registries.BLOCK));
        helper.assertValueEqual(decoded.body().palette(), body.palette(), "blocks");
        helper.assertTrue(Arrays.equals(decoded.body().cells(), body.cells()), "The cells changed");
        helper.assertValueEqual(decoded.parts().size(), 1, "parts");
        helper.assertTrue(Arrays.equals(decoded.parts().getFirst().cells(), part.cells()), "The part changed");
        helper.assertTrue(Arrays.equals(LodModelCodec.encode(decoded), bytes), "The same model gave other bytes");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void copycatsKeepTheirMaterial(GameTestHelper helper) throws IOException {
        BlockPos pos = helper.absolutePos(new BlockPos(0, 1, 0));
        ServerLevel level = helper.getLevel();
        level.setBlockAndUpdate(pos, block("create:copycat_panel").defaultBlockState());
        CompoundTag planks = NbtUtils.writeBlockState(Blocks.OAK_PLANKS.defaultBlockState());
        CompoundTag tag = new CompoundTag();
        tag.put("Item", new ItemStack(Items.OAK_PLANKS).save(level.registryAccess()));
        tag.put("Material", planks);
        BlockSnapshot before = BlockSnapshot.of(level, pos, pos);
        level.getBlockEntity(pos).loadWithComponents(tag, level.registryAccess());
        BlockSnapshot after = BlockSnapshot.of(level, pos, pos);

        LodModel model = LodModelBuilder.build(after);
        CompoundTag expected = new CompoundTag();
        expected.put("Material", planks);
        helper.assertValueEqual(model.block(model.cell(0, 0, 0)).data(), expected, "what is kept");
        helper.assertTrue(before.fingerprint() != after.fingerprint(), "The new material was not noticed");
        byte[] bytes = LodModelCodec.encode(new LodAssembly(model, List.of()));
        LodAssembly decoded = LodModelCodec.decode(bytes, level.holderLookup(Registries.BLOCK));
        helper.assertValueEqual(decoded.body().palette(), model.palette(), "blocks after encoding");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void onlySmallBlocksDisappearFarAway(GameTestHelper helper) {
        for (String large : List.of("aeronautics:levitite", "create:copycat_panel", "minecraft:redstone_lamp")) {
            helper.assertTrue(isVisibleFarAway(large), large + " is missing");
        }
        for (String small : List.of("minecraft:lever", "minecraft:torch", "minecraft:repeater", "minecraft:glass")) {
            helper.assertFalse(isVisibleFarAway(small), small + " is a whole block");
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void liquidsAndBannersAreKept(GameTestHelper helper) {
        BlockState water = Blocks.WATER.defaultBlockState();
        BlockState thinWater = water.setValue(LiquidBlock.LEVEL, 7);
        BlockState banner = Blocks.RED_BANNER.defaultBlockState();
        BlockState sign = Blocks.OAK_SIGN.defaultBlockState();
        List<BlockState> blocks = List.of(water, thinWater, banner, sign);
        LodModel model = LodModelBuilder.build(cube(4, pos -> pos.getY() == 0 && pos.getZ() == 0
                ? blocks.get(pos.getX()) : Blocks.AIR.defaultBlockState()));
        helper.assertValueEqual(model.palette(),
                List.of(new LodBlock(water), new LodBlock(thinWater), new LodBlock(banner)), "blocks");
        LodModel far = model.withoutSmallBlocks();
        helper.assertTrue(far.cell(0, 0, 0) != LodModel.EMPTY, "Water is missing far away");
        helper.assertValueEqual(far.cell(1, 0, 0), LodModel.EMPTY, "cell with a thin layer of water");
        helper.assertTrue(far.cell(2, 0, 0) != LodModel.EMPTY, "The banner is missing far away");
        helper.succeed();
    }

    private static boolean isVisibleFarAway(String name) {
        LodModel model = LodModel.of(new LodBlock(block(name).defaultBlockState()));
        return model.withoutSmallBlocks().cell(0, 0, 0) != LodModel.EMPTY;
    }

    private static Block block(String name) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(name)).orElseThrow();
    }

    private static boolean isShell(BlockPos pos, int size) {
        return pos.getX() % (size - 1) == 0 || pos.getY() % (size - 1) == 0 || pos.getZ() % (size - 1) == 0;
    }

    private static List<LodQuad> mesh(LodModel model) {
        return LodMesher.mesh(model, LodLight.of(model), (state, face) -> 0xFFFFFF);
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
        return new BlockSnapshot(BlockPos.ZERO, max, sections, Long2ObjectMaps.emptyMap());
    }
}
