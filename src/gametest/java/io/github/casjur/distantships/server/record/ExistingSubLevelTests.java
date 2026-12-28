package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.storage.holding.GlobalSavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.holding.SavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.holding.SubLevelHoldingChunk;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelSerializer;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelStorage;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.gametest.TestSubLevels;
import io.github.casjur.distantships.model.BlockSnapshot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.apache.commons.io.FileUtils;
import org.joml.Vector2i;

/** Lets Sable save sub-levels, and checks what can be read from its files. */
@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class ExistingSubLevelTests {
    private static final ChunkPos CHUNK = new ChunkPos(-3, 70);
    /** Sable saves larger sub-levels in a file of their own. */
    private static final int LARGE_BYTES = 2_000_000;

    @GameTest(template = "empty")
    public static void savedSubLevelsHaveTheSameBlocks(GameTestHelper helper) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(helper.getLevel());
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        BoundingBox3ic blocks = subLevel.getPlot().getBoundingBox();
        helper.getLevel().setBlockAndUpdate(new BlockPos(blocks.minX(), blocks.minY() + 1, blocks.minZ()),
                Blocks.OAK_STAIRS.defaultBlockState());

        SubLevelData small = SubLevelSerializer.toData(subLevel, List.of());
        SubLevelData large = SubLevelSerializer.toData(subLevel, List.of());
        byte[] filler = new byte[LARGE_BYTES];
        new Random(1).nextBytes(filler);
        large.fullTag().putByteArray("filler", filler);
        try {
            SableRegion region = saveAndRead(small, large);
            int[] pointers = region.readChunk(CHUNK.getRegionLocalX() + CHUNK.getRegionLocalZ() * 32);
            helper.assertValueEqual(pointers.length, 2, "sub-levels in the chunk");
            helper.assertValueEqual(region.large().size(), 1, "large sub-levels");
            for (int pointer : pointers) {
                CompoundTag tag = region.readSubLevel(pointer);
                helper.assertValueEqual(tag.getUUID("uuid"), subLevel.getUniqueId(), "id");
                Vector2i firstPlot = container.getOrigin();
                BlockSnapshot saved = ExistingSubLevels.readBlocks(
                        tag.getCompound("plot"), firstPlot, helper.getLevel().getMinSection());
                BlockSnapshot loaded = BlockSnapshot.of(subLevel);
                helper.assertValueEqual(saved.min(), loaded.min(), "lowest corner");
                helper.assertValueEqual(saved.max(), loaded.max(), "highest corner");
                helper.assertValueEqual(saved.fingerprint(), loaded.fingerprint(), "blocks");
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            container.removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
        }
        helper.succeed();
    }

    private static SableRegion saveAndRead(SubLevelData... subLevels) throws IOException {
        Path folder = Files.createTempDirectory("distantships");
        try (SubLevelStorage storage = new SubLevelStorage(folder)) {
            SubLevelHoldingChunk chunk = new SubLevelHoldingChunk(CHUNK);
            // Not in the chunk, like a sub-level that was moved to another one.
            storage.attemptSaveSubLevel(CHUNK, subLevels[0]);
            for (SubLevelData subLevel : subLevels) {
                GlobalSavedSubLevelPointer pointer = storage.attemptSaveSubLevel(CHUNK, subLevel);
                chunk.getSubLevelPointers().add(
                        new SavedSubLevelPointer(pointer.storageIndex(), pointer.subLevelIndex()));
            }
            storage.attemptSaveHoldingChunk(CHUNK, chunk);
            return SableRegion.readAll(folder).getFirst();
        } catch (IOException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        } finally {
            FileUtils.deleteDirectory(folder.toFile());
        }
    }
}
