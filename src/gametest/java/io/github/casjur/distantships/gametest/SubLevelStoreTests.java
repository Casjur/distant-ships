package io.github.casjur.distantships.gametest;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.server.record.KnownSubLevel;
import io.github.casjur.distantships.server.record.SubLevelStore;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class SubLevelStoreTests {
    @GameTest(template = "empty")
    public static void unloadedSubLevelIsRemembered(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, subLevel), "There is no model yet"))
                .thenExecute(() -> remove(helper, subLevel, SubLevelRemovalReason.UNLOADED))
                .thenIdle(5)
                .thenExecute(() -> {
                    helper.assertTrue(hasModel(store, subLevel), "The sub-level was forgotten");
                    store.forget(subLevel.getUniqueId());
                })
                .thenSucceed();
    }

    @GameTest(template = "empty")
    public static void debrisIsIgnored(GameTestHelper helper) {
        ServerSubLevel debris = TestSubLevels.assemble(helper, 2);
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        helper.startSequence()
                .thenIdle(40)
                .thenExecute(() -> {
                    helper.assertTrue(store.find(debris.getUniqueId()) == null, "The debris is remembered");
                    remove(helper, debris, SubLevelRemovalReason.UNLOADED);
                    helper.assertTrue(store.find(debris.getUniqueId()) == null, "The debris is remembered later");
                })
                .thenSucceed();
    }

    @GameTest(template = "empty")
    public static void deletedSubLevelIsForgotten(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, subLevel), "There is no model yet"))
                .thenExecute(() -> remove(helper, subLevel, SubLevelRemovalReason.REMOVED))
                .thenIdle(5)
                .thenExecute(() -> helper.assertTrue(
                        store.find(subLevel.getUniqueId()) == null, "The sub-level is still remembered"))
                .thenSucceed();
    }

    @GameTest(template = "empty")
    public static void storeSurvivesSaving(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, subLevel), "There is no model yet"))
                .thenExecute(() -> {
                    store.save();
                    store.waitForWrites();
                    KnownSubLevel before = store.find(subLevel.getUniqueId());
                    KnownSubLevel after = SubLevelStore.read(helper.getLevel()).find(subLevel.getUniqueId());
                    helper.assertTrue(after != null, "The sub-level was not saved");
                    helper.assertValueEqual(after.pose().toString(), before.pose().toString(), "pose");
                    helper.assertValueEqual(after.group(), before.group(), "group");
                    helper.assertTrue(Arrays.equals(after.model(), before.model()), "The model changed");

                    remove(helper, subLevel, SubLevelRemovalReason.REMOVED);
                    store.save();
                    store.waitForWrites();
                    helper.assertTrue(SubLevelStore.read(helper.getLevel()).find(subLevel.getUniqueId()) == null,
                            "The deleted sub-level is still saved");
                })
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void changedBlocksGiveANewModel(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        AtomicReference<byte[]> before = new AtomicReference<>();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, subLevel), "There is no model yet"))
                .thenExecute(() -> {
                    before.set(store.find(subLevel.getUniqueId()).model());
                    BoundingBox3ic blocks = subLevel.getPlot().getBoundingBox();
                    BlockPos corner = new BlockPos(blocks.minX(), blocks.minY(), blocks.minZ());
                    helper.getLevel().setBlockAndUpdate(corner, Blocks.GOLD_BLOCK.defaultBlockState());
                })
                .thenWaitUntil(() -> helper.assertTrue(
                        store.find(subLevel.getUniqueId()).model() != before.get(), "The change was not noticed"))
                .thenExecute(() -> remove(helper, subLevel, SubLevelRemovalReason.REMOVED))
                .thenSucceed();
    }

    private static boolean hasModel(SubLevelStore store, ServerSubLevel subLevel) {
        KnownSubLevel known = store.find(subLevel.getUniqueId());
        return known != null && known.model() != null;
    }

    private static void remove(GameTestHelper helper, ServerSubLevel subLevel, SubLevelRemovalReason reason) {
        SubLevelContainer.getContainer(helper.getLevel()).removeSubLevel(subLevel, reason);
    }
}
