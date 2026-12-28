package io.github.casjur.distantships.server.record;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.ModelHash;
import io.github.casjur.distantships.network.LodModelPayload;
import io.github.casjur.distantships.network.LodPose;
import io.github.casjur.distantships.network.LodPosesPayload;
import io.github.casjur.distantships.network.LodSubLevelPayload;
import io.github.casjur.distantships.server.send.PlayerView;
import io.github.casjur.distantships.server.send.SubLevelIndex;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/** What a player far away gets when a model changes. These need no real sub-levels. */
@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class ChangedModelTests {
    private static final int NETWORK_ID = 7;
    private static final UUID ID = new UUID(1, 2);
    private static final byte[] FIRST_MODEL = {1};
    private static final byte[] SECOND_MODEL = {2};
    /** So far away that changed models are only sent once in a while. */
    private static final Vec3 PLAYER = new Vec3(2000, 0, 0);
    private static final Vec3 AFTER_FLYING = PLAYER.add(200, 0, 0);

    /** The player never got the first model, so they must not wait for the second one. */
    @GameTest(template = "empty")
    public static void modelThatChangesBeforeItIsSentDoesNotWait(GameTestHelper helper) {
        SubLevelIndex index = new SubLevelIndex();
        PlayerView view = new PlayerView(10);
        index.apply(changedTo(FIRST_MODEL));
        helper.assertValueEqual(hashes(update(view, index, PLAYER)), List.of(ModelHash.of(FIRST_MODEL)), "first told");

        view.request(List.of(NETWORK_ID));
        index.apply(changedTo(SECOND_MODEL));
        helper.assertValueEqual(models(update(view, index, PLAYER)), 0, "old models");
        // Flying causes a full scan, which starts with a new list of what is missing.
        helper.assertValueEqual(
                hashes(update(view, index, AFTER_FLYING)), List.of(ModelHash.of(SECOND_MODEL)), "then told");
        view.request(List.of(NETWORK_ID));
        helper.assertValueEqual(models(update(view, index, AFTER_FLYING)), 1, "models");
        helper.succeed();
    }

    /** The player still has the first model, so the second one can wait. */
    @GameTest(template = "empty")
    public static void modelThatChangesAfterItIsSentWaits(GameTestHelper helper) {
        SubLevelIndex index = new SubLevelIndex();
        PlayerView view = new PlayerView(10);
        index.apply(changedTo(FIRST_MODEL));
        update(view, index, PLAYER);
        view.request(List.of(NETWORK_ID));
        helper.assertValueEqual(models(update(view, index, PLAYER)), 1, "models");

        index.apply(changedTo(SECOND_MODEL));
        helper.assertTrue(hashes(update(view, index, AFTER_FLYING)).isEmpty(), "The change was sent right away");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void changeNearbyIsSentInTheNextUpdate(GameTestHelper helper) {
        SubLevelIndex index = new SubLevelIndex();
        PlayerView view = new PlayerView(10);
        Vec3 player = new Vec3(500, 0, 0);
        index.apply(changedTo(FIRST_MODEL));
        update(view, index, player);
        index.apply(changedTo(SECOND_MODEL));
        helper.assertValueEqual(
                hashes(update(view, index, player)), List.of(ModelHash.of(SECOND_MODEL)), "told in the next update");
        index.apply(changedTo(SECOND_MODEL, 100));
        helper.assertTrue(hashes(update(view, index, player)).isEmpty(), "The same model was sent after moving");
        helper.succeed();
    }

    /** Clients see more than two seconds without updates as standing still, whatever the settings are. */
    @GameTest(template = "empty")
    public static void farAwayMovementIsSentEveryTwoSeconds(GameTestHelper helper) {
        for (int ticksBetweenUpdates : new int[] {10, 25, 40}) {
            SubLevelIndex index = new SubLevelIndex();
            PlayerView view = new PlayerView(ticksBetweenUpdates);
            index.apply(changedTo(FIRST_MODEL));
            update(view, index, PLAYER);
            int ticksSinceLast = 0;
            for (int i = 1; i <= 50; i++) {
                index.apply(changedTo(FIRST_MODEL, 20 * i));
                ticksSinceLast += ticksBetweenUpdates;
                if (update(view, index, PLAYER).stream().anyMatch(LodPosesPayload.class::isInstance)) {
                    ticksSinceLast = 0;
                }
                helper.assertTrue(ticksSinceLast < 40,
                        "No movement for " + ticksSinceLast + " ticks at a rate of " + ticksBetweenUpdates);
            }
        }
        helper.succeed();
    }

    private static SubLevelChanges changedTo(byte[] model) {
        return changedTo(model, 0);
    }

    private static SubLevelChanges changedTo(byte[] model, double z) {
        SubLevelState state = new SubLevelState(
                ID, ID, 50, new LodPose(NETWORK_ID, new Vector3d(0, 0, z), new Quaternionf()),
                model, ModelHash.of(model), 25, List.of(), List.of());
        return new SubLevelChanges(false, List.of(state), IntList.of(), IntSet.of(NETWORK_ID));
    }

    private static List<CustomPacketPayload> update(PlayerView view, SubLevelIndex index, Vec3 player) {
        List<CustomPacketPayload> sent = new ArrayList<>();
        view.update(index, player, 5000, 1_000_000, sent::add);
        return sent;
    }

    private static List<ModelHash> hashes(List<CustomPacketPayload> sent) {
        return sent.stream()
                .filter(LodSubLevelPayload.class::isInstance)
                .map(payload -> ((LodSubLevelPayload) payload).modelHash())
                .toList();
    }

    private static int models(List<CustomPacketPayload> sent) {
        return (int) sent.stream().filter(LodModelPayload.class::isInstance).count();
    }
}
