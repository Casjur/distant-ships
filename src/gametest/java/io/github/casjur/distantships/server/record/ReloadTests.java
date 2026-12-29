package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.gametest.TestSubLevels;
import io.github.casjur.distantships.model.BlockSnapshot;
import io.github.casjur.distantships.model.LodAssembly;
import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodModelBuilder;
import io.github.casjur.distantships.model.LodModelCodec;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

/** Repairs the list of sub-levels while the server runs. */
@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class ReloadTests {
    /** Reading files does not get faster when the ticks do, and a tick can take less than 1 ms here. */
    @GameTest(template = "empty", batch = "reload", timeoutTicks = 6000)
    public static void reloadRepairsEverything(GameTestHelper helper) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(helper.getLevel());
        ServerSubLevel loaded = TestSubLevels.assemble(helper, 7);
        ServerSubLevel unloaded = TestSubLevels.assemble(helper, 5);
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        UUID deleted = UUID.randomUUID();
        AtomicReference<SavedSubLevel> before = new AtomicReference<>();
        AtomicReference<CompletableFuture<ReloadResult>> reload = new AtomicReference<>();
        helper.startSequence()
                .thenWaitUntil(() -> {
                    helper.assertTrue(hasModel(store, loaded), "There is no model yet");
                    helper.assertTrue(hasModel(store, unloaded), "There is no second model yet");
                })
                .thenExecute(() -> {
                    container.getHoldingChunkMap().saveAll();
                    container.removeSubLevel(unloaded, SubLevelRemovalReason.UNLOADED);
                    before.set(store.find(unloaded.getUniqueId()).toSaved());

                    store.forget(unloaded.getUniqueId());
                    store.add("test", damaged(unloaded.getUniqueId()));
                    store.add("test", damaged(deleted));
                    store.forget(loaded.getUniqueId());
                    reload.set(SubLevelRecorder.reload(helper.getLevel()));
                })
                .thenWaitUntil(() -> helper.assertTrue(reload.get().isDone(), "The reload is not finished"))
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, loaded), "The loaded one is still unknown"))
                .thenExecute(() -> {
                    SavedSubLevel after = store.find(unloaded.getUniqueId()).toSaved();
                    helper.assertTrue(after.pose().position().distance(before.get().pose().position()) < 1,
                            "The position is still wrong");
                    helper.assertTrue(Arrays.equals(after.model(), before.get().model()), "The model is still wrong");
                    helper.assertTrue(store.find(deleted) == null, "The deleted sub-level is still known");
                    store.forget(unloaded.getUniqueId());
                    container.removeSubLevel(loaded, SubLevelRemovalReason.REMOVED);
                })
                .thenSucceed();
    }

    /** The files of Sable do not have moving parts, so a model with those has to be recognised. */
    @GameTest(template = "empty")
    public static void modelWithPropellerIsKept(GameTestHelper helper) {
        helper.setBlock(1, 2, 1, Blocks.STONE);
        helper.setBlock(1, 3, 1, Blocks.OAK_PLANKS);
        LodModel body = LodModelBuilder.build(snapshot(helper, 2));
        LodModel propeller = LodModelBuilder.build(snapshot(helper, 3));
        byte[] complete = LodModelCodec.encode(new LodAssembly(body, List.of(propeller)));
        helper.assertTrue(ExistingSubLevels.hasSameBody(
                complete, LodModelCodec.encode(new LodAssembly(body, List.of()))), "The propeller would be lost");
        helper.assertFalse(ExistingSubLevels.hasSameBody(
                complete, LodModelCodec.encode(new LodAssembly(propeller, List.of()))), "The old blocks would stay");
        helper.succeed();
    }

    private static BlockSnapshot snapshot(GameTestHelper helper, int y) {
        BlockPos pos = helper.absolutePos(new BlockPos(1, y, 1));
        return BlockSnapshot.of(helper.getLevel(), pos, pos);
    }

    private static SavedSubLevel damaged(UUID id) {
        Pose3d pose = new Pose3d();
        pose.position().set(50_000, 100, 50_000);
        return new SavedSubLevel(id, id, 5, 0, pose, false, new byte[] {1, 2, 3}, new Vector3d(), 1, List.of());
    }

    private static boolean hasModel(SubLevelStore store, ServerSubLevel subLevel) {
        KnownSubLevel known = store.find(subLevel.getUniqueId());
        return known != null && known.model() != null;
    }
}
