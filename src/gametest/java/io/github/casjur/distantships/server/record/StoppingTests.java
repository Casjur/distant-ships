package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.gametest.TestSubLevels;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** What is left after the server stops or crashes. */
@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class StoppingTests {
    @GameTest(template = "empty")
    public static void lastChangesAreSaved(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        AtomicReference<byte[]> before = new AtomicReference<>();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, subLevel), "There is no model yet"))
                .thenExecute(() -> {
                    before.set(store.find(subLevel.getUniqueId()).model());
                    BoundingBox3ic blocks = subLevel.getPlot().getBoundingBox();
                    helper.getLevel().setBlockAndUpdate(
                            new BlockPos(blocks.minX(), blocks.minY(), blocks.minZ()),
                            Blocks.GOLD_BLOCK.defaultBlockState());

                    // A crash after this would lose the new model, so it has to be made later.
                    store.save();
                    KnownSubLevel afterCrash = readSaved(helper, store, subLevel);
                    helper.assertTrue(afterCrash.isOutdated(), "Nobody knows that the model is outdated");

                    SubLevelRecorder.finishAll(helper.getLevel());
                    KnownSubLevel afterStop = readSaved(helper, store, subLevel);
                    helper.assertFalse(Arrays.equals(afterStop.model(), before.get()), "The change was not saved");
                    helper.assertFalse(afterStop.isOutdated(), "The new model is seen as outdated");
                    SubLevelContainer.getContainer(helper.getLevel())
                            .removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
                })
                .thenSucceed();
    }

    @GameTest(template = "empty")
    public static void damagedFileIsReadFromSableAgain(GameTestHelper helper) throws IOException {
        Path folder = Files.createTempDirectory("distantships");
        SubLevelFiles files = new SubLevelFiles(folder);
        files.setExistingRead();
        files.waitForWrites();
        CompoundTag tag = new CompoundTag();
        ListTag subLevels = new ListTag();
        subLevels.add(new CompoundTag());
        tag.put("sub_levels", subLevels);
        NbtIo.writeCompressed(tag, folder.resolve("0.0.dat"));
        helper.assertValueEqual(files.readAll().get("0.0"), List.of(), "sub-levels");
        helper.assertFalse(files.isExistingRead(), "The damaged sub-level stays unknown");

        files.setExistingRead();
        files.waitForWrites();
        Files.write(folder.resolve("0.1.dat"), new byte[] {1, 2, 3});
        files.readAll();
        helper.assertFalse(files.isExistingRead(), "The sub-levels in the damaged file stay unknown");
        helper.succeed();
    }

    private static boolean hasModel(SubLevelStore store, ServerSubLevel subLevel) {
        KnownSubLevel known = store.find(subLevel.getUniqueId());
        return known != null && known.model() != null && !known.isOutdated();
    }

    private static KnownSubLevel readSaved(GameTestHelper helper, SubLevelStore store, ServerSubLevel subLevel) {
        store.waitForWrites();
        return SubLevelStore.read(helper.getLevel()).find(subLevel.getUniqueId());
    }
}
