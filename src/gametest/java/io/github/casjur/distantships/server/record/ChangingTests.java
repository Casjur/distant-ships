package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.gametest.TestSubLevels;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

/** Changes to sub-levels that are not made by a player who places a block. */
@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class ChangingTests {
    /** Much less than the time after a normal change. */
    private static final int SOON_TICKS = 200;

    /** Like an assembler that stands on a sub-level. */
    @GameTest(template = "empty", batch = "take_off", timeoutTicks = SOON_TICKS)
    public static void bothPartsAreRightSoonAfterTakingOneOff(GameTestHelper helper) {
        checkBothParts(helper, subLevel -> {
            BoundingBox3ic all = subLevel.getPlot().getBoundingBox();
            BlockPos start = new BlockPos(all.minX() + 5, all.minY(), all.minZ());
            BlockPos end = new BlockPos(all.maxX(), all.maxY(), all.maxZ());
            List<BlockPos> blocks = BlockPos.betweenClosedStream(start, end).map(BlockPos::immutable).toList();
            SubLevelAssemblyHelper.assembleBlocks(helper.getLevel(), start, blocks, new BoundingBox3i(
                    start.getX(), start.getY(), start.getZ(), end.getX(), end.getY(), end.getZ()));
        });
    }

    @GameTest(template = "empty", batch = "break_in_two", timeoutTicks = SOON_TICKS)
    public static void bothPartsAreRightSoonAfterBreakingInTwo(GameTestHelper helper) {
        checkBothParts(helper, subLevel -> {
            BoundingBox3ic all = subLevel.getPlot().getBoundingBox();
            for (int z = all.minZ(); z <= all.maxZ(); z++) {
                helper.getLevel().setBlockAndUpdate(
                        new BlockPos(all.minX() + 5, all.minY(), z), Blocks.AIR.defaultBlockState());
            }
        });
    }

    private static void checkBothParts(GameTestHelper helper, Consumer<ServerSubLevel> split) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper, 12);
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        SubLevelContainer container = SubLevelContainer.getContainer(helper.getLevel());
        AtomicReference<byte[]> before = new AtomicReference<>();
        AtomicReference<ServerSubLevel> other = new AtomicReference<>();
        Set<SubLevel> old = Set.copyOf(container.getAllSubLevels());
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, subLevel), "There is no model yet"))
                .thenExecute(() -> {
                    before.set(store.find(subLevel.getUniqueId()).model());
                    split.accept(subLevel);
                })
                .thenWaitUntil(() -> {
                    container.getAllSubLevels().stream()
                            .filter(next -> !old.contains(next))
                            .forEach(next -> other.set((ServerSubLevel) next));
                    helper.assertTrue(other.get() != null && hasModel(store, other.get()), "The new part has no model");
                    helper.assertTrue(hasModel(store, subLevel)
                                    && store.find(subLevel.getUniqueId()).model() != before.get(),
                            "The old part still has the model of the whole");
                })
                .thenExecute(() -> {
                    // Otherwise, someone far away sees the whole and a part of it at the same time.
                    int ticksBetween = Math.abs(store.find(subLevel.getUniqueId()).lastModelTick()
                            - store.find(other.get().getUniqueId()).lastModelTick());
                    helper.assertTrue(
                            ticksBetween < 5, "The parts changed " + ticksBetween + " ticks after each other");
                    container.removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
                    container.removeSubLevel(other.get(), SubLevelRemovalReason.REMOVED);
                })
                .thenSucceed();
    }

    @GameTest(template = "empty", batch = "explosion")
    public static void explosionIsNoticed(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper, 9);
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, subLevel), "There is no model yet"))
                .thenExecute(() -> {
                    BoundingBox3ic blocks = subLevel.getPlot().getBoundingBox();
                    helper.getLevel().explode(null, blocks.minX() + 0.5, blocks.minY() + 1.5, blocks.minZ() + 0.5, 3,
                            Level.ExplosionInteraction.TNT);
                })
                .thenExecute(() -> {
                    helper.assertTrue(store.find(subLevel.getUniqueId()).isOutdated(), "The explosion was not noticed");
                    SubLevelContainer.getContainer(helper.getLevel())
                            .removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
                })
                .thenSucceed();
    }

    /** Debris can lose more blocks, and be unloaded before the next check. */
    @GameTest(template = "empty", batch = "shrink")
    public static void subLevelThatBecameTooSmallIsForgotten(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, subLevel), "There is no model yet"))
                .thenExecute(() -> {
                    BoundingBox3ic all = subLevel.getPlot().getBoundingBox();
                    BlockPos.betweenClosedStream(new BlockPos(all.minX() + 1, all.minY(), all.minZ()),
                            new BlockPos(all.maxX(), all.maxY(), all.maxZ())).map(BlockPos::immutable).toList()
                            .forEach(pos -> helper.getLevel().setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState()));
                    SubLevelContainer.getContainer(helper.getLevel())
                            .removeSubLevel(subLevel, SubLevelRemovalReason.UNLOADED);
                    helper.assertTrue(store.find(subLevel.getUniqueId()) == null, "The debris is remembered");
                })
                .thenSucceed();
    }

    /** Sable can unload a sub-level right after a teleport, because nobody is there. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void teleportedSubLevelIsNotLeftBehind(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        Vector3d destination = new Vector3d(90_000, 200, 0);
        helper.startSequence()
                // Until it is not new any more, because the blocks and position of new ones are always checked.
                .thenIdle(1300)
                .thenExecute(() -> {
                    subLevel.logicalPose().position().set(destination);
                    SubLevelContainer.getContainer(helper.getLevel())
                            .removeSubLevel(subLevel, SubLevelRemovalReason.UNLOADED);
                    Vector3d position = new Vector3d(store.find(subLevel.getUniqueId()).pose().position());
                    store.forget(subLevel.getUniqueId());
                    helper.assertValueEqual(position, destination, "position");
                })
                .thenSucceed();
    }

    private static boolean hasModel(SubLevelStore store, ServerSubLevel subLevel) {
        KnownSubLevel known = store.find(subLevel.getUniqueId());
        return known != null && known.model() != null && !known.isOutdated();
    }
}
