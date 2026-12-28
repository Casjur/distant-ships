package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.gametest.TestSubLevels;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class MissingSubLevelTests {
    private static final double SIZE = 5;
    private static final int CHUNKS_AROUND = 6;

    @GameTest(template = "empty")
    public static void onlyMissingSubLevelIsForgotten(GameTestHelper helper) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(helper.getLevel());
        ServerSubLevel real = TestSubLevels.assemble(helper);
        Vec3 here = helper.absoluteVec(Vec3.ZERO);
        ChunkPos chunk = new ChunkPos(helper.absolutePos(BlockPos.ZERO));
        for (int x = -CHUNKS_AROUND; x <= CHUNKS_AROUND; x++) {
            for (int z = -CHUNKS_AROUND; z <= CHUNKS_AROUND; z++) {
                helper.getLevel().getChunk(chunk.x + x, chunk.z + z);
            }
        }

        // Not the one of the level itself, so this does not interfere with other tests.
        SubLevelStore store = SubLevelStore.read(helper.getLevel());
        store.subLevels().stream().map(KnownSubLevel::id).toList().forEach(store::forget);
        UUID deleted = UUID.randomUUID();
        UUID farAway = UUID.randomUUID();
        UUID nextToHugeOne = UUID.randomUUID();
        add(store, deleted, here, 0);
        add(store, farAway, here.add(100_000, 0, 0), 0);
        add(store, nextToHugeOne, here, 5000);
        add(store, real.getUniqueId(), here, 0);

        MissingSubLevels missing = new MissingSubLevels(store, container, 0);
        int now = checkRound(missing, store, 0);
        helper.assertTrue(store.find(deleted) != null, "The sub-level was forgotten too soon");
        checkRound(missing, store, now);
        helper.assertTrue(store.find(deleted) == null, "The deleted sub-level is still known");
        helper.assertTrue(store.find(farAway) != null, "A sub-level in chunks that are not loaded was forgotten");
        helper.assertTrue(store.find(real.getUniqueId()) != null, "A sub-level that exists was forgotten");
        helper.assertTrue(store.find(nextToHugeOne) != null,
                "A sub-level was forgotten that can be in a chunk that is not loaded");
        container.removeSubLevel(real, SubLevelRemovalReason.REMOVED);
        helper.succeed();
    }

    private static int checkRound(MissingSubLevels missing, SubLevelStore store, int now) {
        int end = now + MissingSubLevels.TICKS_BETWEEN_ROUNDS;
        // One is checked per tick.
        for (int tick = now + 1; tick <= end + store.subLevels().size(); tick++) {
            missing.checkNext(tick);
        }
        return end;
    }

    private static void add(SubLevelStore store, UUID id, Vec3 position, double reach) {
        Pose3d pose = new Pose3d();
        pose.position().set(position.x, position.y, position.z);
        store.add("test", new SavedSubLevel(id, id, SIZE, reach, pose, false, null, new Vector3d(), 0, List.of()));
    }
}
