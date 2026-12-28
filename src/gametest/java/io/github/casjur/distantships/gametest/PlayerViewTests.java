package io.github.casjur.distantships.gametest;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.plot.ServerLevelPlot;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.ModelHash;
import io.github.casjur.distantships.network.LodModelPayload;
import io.github.casjur.distantships.network.LodPartMotion;
import io.github.casjur.distantships.network.LodPartsPayload;
import io.github.casjur.distantships.network.LodPose;
import io.github.casjur.distantships.network.LodPosesPayload;
import io.github.casjur.distantships.network.LodRemovePayload;
import io.github.casjur.distantships.network.LodRequestPayload;
import io.github.casjur.distantships.network.LodSubLevelPayload;
import io.github.casjur.distantships.server.record.KnownSubLevel;
import io.github.casjur.distantships.server.record.SubLevelStore;
import io.github.casjur.distantships.server.send.PlayerView;
import io.github.casjur.distantships.server.send.SubLevelIndex;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class PlayerViewTests {
    private static final int PLENTY_OF_BYTES = 1_000_000;
    /** One for each view, because an index only remembers what was new since its last update. */
    private static final Map<PlayerView, SubLevelIndex> INDEXES = new HashMap<>();

    @GameTest(template = "empty")
    public static void modelIsSentOnceAndRemovedWhenFar(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        UUID id = subLevel.getUniqueId();
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        PlayerView view = new PlayerView(10);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, id), "There is no model yet"))
                .thenExecute(() -> {
                    Vec3 near = new Vec3(subLevel.logicalPose().position().x, 0, subLevel.logicalPose().position().z);
                    Vec3 far = near.add(5000, 0, 0);
                    helper.assertValueEqual(modelsOf(id, update(view, store, far)), 0L, "models sent when far away");
                    helper.assertValueEqual(modelsOf(id, update(view, store, near)), 1L, "models sent when near");
                    helper.assertValueEqual(modelsOf(id, update(view, store, near)), 0L, "models sent again");
                    helper.assertTrue(update(view, store, far).stream().anyMatch(LodRemovePayload.class::isInstance),
                            "The model was not removed");
                    SubLevelContainer.getContainer(helper.getLevel())
                            .removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
                })
                .thenSucceed();
    }

    @GameTest(template = "empty")
    public static void smallSubLevelIsNotSentFarAway(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        UUID id = subLevel.getUniqueId();
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        PlayerView view = new PlayerView(10);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, id), "There is no model yet"))
                .thenExecute(() -> {
                    Vec3 near = new Vec3(subLevel.logicalPose().position().x, 0, subLevel.logicalPose().position().z);
                    helper.assertValueEqual(
                            modelsOf(id, update(view, store, near.add(3000, 0, 0), 5000)), 0L, "models sent at 3000");
                    helper.assertValueEqual(
                            modelsOf(id, update(view, store, near.add(900, 0, 0), 5000)), 1L, "models sent at 900");
                    SubLevelContainer.getContainer(helper.getLevel())
                            .removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
                })
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void changedSpeedOfPropellerIsSent(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        Vector3dc center = subLevel.logicalPose().rotationPoint();
        TestPropeller propeller = new TestPropeller(center);
        propeller.turnPerTick = 0.1;
        ((ServerLevelPlot) subLevel.getPlot()).addContraption(propeller);

        UUID id = subLevel.getUniqueId();
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        PlayerView view = new PlayerView(10);
        Vec3 player = new Vec3(subLevel.logicalPose().position().x, 0, subLevel.logicalPose().position().z);
        PlayerView farView = new PlayerView(10);
        Vec3 far = player.add(1100, 0, 0);
        AtomicLong farModels = new AtomicLong();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, id), "There is no model yet"))
                .thenExecute(() -> {
                    List<LodPartMotion> motions = update(view, store, player).stream()
                            .filter(payload -> payload instanceof LodSubLevelPayload told
                                    && told.subLevelId().equals(id))
                            .flatMap(payload -> ((LodSubLevelPayload) payload).motions().stream())
                            .toList();
                    helper.assertValueEqual(motions.size(), 1, "parts");
                    // 0.1 radians per tick is 2 per second.
                    helper.assertTrue(motions.getFirst().spin().equals(new Vector3f(2, 0, 0), 0.001f),
                            "The spin is " + motions.getFirst().spin());
                    // The propeller is about 5 blocks wide, so its speed cannot be seen from 1100 blocks away.
                    farModels.set(modelsOf(id, update(farView, store, far, 5000)));
                    propeller.turnPerTick = 0.2;
                })
                .thenWaitUntil(() -> helper.assertTrue(
                        update(view, store, player).stream().anyMatch(payload ->
                                payload instanceof LodPartsPayload parts
                                        && parts.motions().getFirst().spin().equals(new Vector3f(4, 0, 0), 0.001f)),
                        "The new speed was not sent"))
                .thenExecute(() -> {
                    helper.assertValueEqual(farModels.get(), 1L, "models sent far away");
                    helper.assertTrue(IntStream.range(0, 20).noneMatch(i -> update(farView, store, far, 5000).stream()
                            .anyMatch(LodPartsPayload.class::isInstance)), "The new speed was sent too far away");
                })
                .thenExecute(() -> SubLevelContainer.getContainer(helper.getLevel())
                        .removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED))
                .thenSucceed();
    }

    /** Only one sub-level is checked per tick, so at least two of these are unloaded before that. */
    @GameTest(template = "empty")
    public static void uncheckedSubLevelsAreNotSentFarAway(GameTestHelper helper) {
        List<ServerSubLevel> subLevels = Stream.generate(() -> TestSubLevels.assemble(helper)).limit(3).toList();
        List<UUID> ids = subLevels.stream().map(ServerSubLevel::getUniqueId).toList();
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        PlayerView view = new PlayerView(10);
        Vector3dc position = subLevels.getFirst().logicalPose().position();
        Vec3 far = new Vec3(position.x() + 3000, 0, position.z());
        helper.startSequence()
                .thenIdle(1)
                .thenExecute(() -> subLevels.forEach(subLevel -> unload(helper, subLevel)))
                .thenWaitUntil(() -> ids.forEach(
                        id -> helper.assertTrue(hasModel(store, id), "There is no model yet")))
                .thenExecute(() -> {
                    List<CustomPacketPayload> sent = update(view, store, far, 5000);
                    ids.forEach(id -> helper.assertValueEqual(modelsOf(id, sent), 0L, "models sent at 3000"));
                    ids.forEach(store::forget);
                })
                .thenSucceed();
    }

    /** The player does not move, so there is no full scan that could find it. */
    @GameTest(template = "empty")
    public static void unloadedSubLevelIsSentToPlayerWhoStandsStill(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        UUID id = subLevel.getUniqueId();
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        PlayerView view = new PlayerView(10);
        Vec3 player = new Vec3(subLevel.logicalPose().position().x, 0, subLevel.logicalPose().position().z);
        update(view, store, player);
        helper.startSequence()
                .thenIdle(1)
                .thenExecute(() -> unload(helper, subLevel))
                .thenWaitUntil(() -> helper.assertValueEqual(
                        modelsOf(id, update(view, store, player)), 1L, "models sent"))
                .thenExecute(() -> store.forget(id))
                .thenSucceed();
    }

    @GameTest(template = "empty")
    public static void movementAndDeletionAreSent(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        UUID id = subLevel.getUniqueId();
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        PlayerView view = new PlayerView(10);
        Vec3 player = new Vec3(subLevel.logicalPose().position().x, 0, subLevel.logicalPose().position().z);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, id), "There is no model yet"))
                .thenExecute(() -> {
                    helper.assertValueEqual(modelsOf(id, update(view, store, player)), 1L, "models sent");
                    // Sable's physics decide the position, so it has to be changed there.
                    SubLevelContainer.getContainer(helper.getLevel()).physicsSystem().getPipeline().teleport(subLevel,
                            subLevel.logicalPose().position().add(0, 5, 0, new Vector3d()),
                            subLevel.logicalPose().orientation());
                })
                .thenWaitUntil(() -> helper.assertTrue(
                        update(view, store, player).stream().anyMatch(LodPosesPayload.class::isInstance),
                        "The movement was not sent"))
                .thenExecute(() -> {
                    SubLevelContainer.getContainer(helper.getLevel())
                            .removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
                    helper.assertTrue(update(view, store, player).stream().anyMatch(LodRemovePayload.class::isInstance),
                            "The deletion was not sent");
                })
                .thenSucceed();
    }

    @GameTest(template = "empty")
    public static void poseSurvivesTheNetwork(GameTestHelper helper) {
        LodPose pose = new LodPose(300, new Vector3d(-5000.25, 120.5, 4999.75), new Quaternionf().rotateXYZ(1, 2, 3));
        ByteBuf buffer = Unpooled.buffer();
        LodPose.STREAM_CODEC.encode(buffer, pose);
        helper.assertValueEqual(buffer.readableBytes(), 22, "bytes");
        LodPose received = LodPose.STREAM_CODEC.decode(buffer);
        helper.assertValueEqual(received.networkId(), 300, "network id");
        helper.assertValueEqual(received.center(), pose.center(), "center");
        helper.assertTrue(received.rotation().equals(pose.rotation(), 0.001f), "The rotation changed");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void modelIsOnlySentWhenRequested(GameTestHelper helper) {
        ServerSubLevel subLevel = TestSubLevels.assemble(helper);
        UUID id = subLevel.getUniqueId();
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        PlayerView view = new PlayerView(10);
        Vec3 player = new Vec3(subLevel.logicalPose().position().x, 0, subLevel.logicalPose().position().z);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasModel(store, id), "There is no model yet"))
                .thenExecute(() -> {
                    byte[] model = store.find(id).model();
                    LodSubLevelPayload told = find(id, update(view, store, player));
                    helper.assertValueEqual(told.modelHash(), ModelHash.of(model), "hash");
                    int networkId = told.pose().networkId();

                    helper.assertTrue(requestedModels(update(view, store, player)).isEmpty(), "Sent without a request");
                    view.request(List.of(networkId, networkId, -1, Integer.MAX_VALUE));
                    List<LodModelPayload> models = requestedModels(update(view, store, player));
                    helper.assertValueEqual(models.size(), 1, "models");
                    helper.assertValueEqual(models.getFirst().networkId(), networkId, "network id");
                    helper.assertTrue(Arrays.equals(models.getFirst().model(), model), "The model is different");

                    view.request(List.of(networkId));
                    helper.assertTrue(requestedModels(update(view, store, player)).isEmpty(), "Sent twice");

                    // Another player has to be told about the sub-level first.
                    PlayerView other = new PlayerView(10);
                    other.request(List.of(networkId));
                    helper.assertTrue(requestedModels(update(other, store, player)).isEmpty(), "Sent too early");

                    // Someone who comes back can ask again, because the model may be gone from the disk.
                    update(view, store, player.add(5000, 0, 0));
                    helper.assertValueEqual(
                            modelsOf(id, update(view, store, player)), 1L, "times told after returning");
                    view.request(List.of(networkId));
                    helper.assertValueEqual(
                            requestedModels(update(view, store, player)).size(), 1, "models after returning");
                    SubLevelContainer.getContainer(helper.getLevel())
                            .removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
                })
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 300)
    public static void requestedModelsAreSpreadOverTime(GameTestHelper helper) {
        List<ServerSubLevel> subLevels = Stream.generate(() -> TestSubLevels.assemble(helper)).limit(3).toList();
        List<UUID> ids = subLevels.stream().map(ServerSubLevel::getUniqueId).toList();
        SubLevelStore store = SubLevelStore.get(helper.getLevel());
        PlayerView view = new PlayerView(10);
        Vector3dc position = subLevels.getFirst().logicalPose().position();
        Vec3 player = new Vec3(position.x(), 0, position.z());
        helper.startSequence()
                .thenWaitUntil(() -> ids.forEach(
                        id -> helper.assertTrue(hasModel(store, id), "There is no model yet")))
                .thenExecute(() -> {
                    List<CustomPacketPayload> told = update(view, store, player);
                    view.request(ids.stream().map(id -> find(id, told).pose().networkId()).toList());
                    for (int i = 0; i < 3; i++) {
                        List<CustomPacketPayload> sent = new ArrayList<>();
                        view.update(index(view, store), player, 1000, 1, sent::add);
                        helper.assertValueEqual(requestedModels(sent).size(), 1, "models in one update");
                    }
                    subLevels.forEach(subLevel -> SubLevelContainer.getContainer(helper.getLevel())
                            .removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED));
                })
                .thenSucceed();
    }

    @GameTest(template = "empty")
    public static void messagesSurviveTheNetwork(GameTestHelper helper) {
        LodPose pose = new LodPose(5, new Vector3d(1, 2, 3), new Quaternionf());
        byte[] model = {1, 2};
        LodSubLevelPayload subLevel = new LodSubLevelPayload(
                UUID.randomUUID(), UUID.randomUUID(), pose, ModelHash.of(model), List.of());
        LodSubLevelPayload subLevelCopy = copy(LodSubLevelPayload.STREAM_CODEC, subLevel);
        helper.assertValueEqual(subLevelCopy.subLevelId(), subLevel.subLevelId(), "id");
        helper.assertValueEqual(subLevelCopy.group(), subLevel.group(), "group");
        helper.assertValueEqual(subLevelCopy.modelHash(), subLevel.modelHash(), "hash");

        LodModelPayload modelCopy = copy(LodModelPayload.STREAM_CODEC, new LodModelPayload(5, model));
        helper.assertValueEqual(modelCopy.networkId(), 5, "network id");
        helper.assertTrue(Arrays.equals(modelCopy.model(), model), "The model is different");

        LodRequestPayload request = new LodRequestPayload(List.of(5, 300));
        helper.assertValueEqual(copy(LodRequestPayload.STREAM_CODEC, request), request, "request");
        helper.succeed();
    }

    private static <T> T copy(StreamCodec<ByteBuf, T> codec, T payload) {
        ByteBuf buffer = Unpooled.buffer();
        codec.encode(buffer, payload);
        return codec.decode(buffer);
    }

    private static List<LodModelPayload> requestedModels(List<CustomPacketPayload> payloads) {
        return payloads.stream()
                .filter(LodModelPayload.class::isInstance)
                .map(LodModelPayload.class::cast)
                .toList();
    }

    private static LodSubLevelPayload find(UUID id, List<CustomPacketPayload> payloads) {
        return payloads.stream()
                .filter(LodSubLevelPayload.class::isInstance)
                .map(LodSubLevelPayload.class::cast)
                .filter(told -> told.subLevelId().equals(id))
                .findFirst().orElseThrow();
    }

    private static void unload(GameTestHelper helper, ServerSubLevel subLevel) {
        SubLevelContainer.getContainer(helper.getLevel()).removeSubLevel(subLevel, SubLevelRemovalReason.UNLOADED);
    }

    private static List<CustomPacketPayload> update(PlayerView view, SubLevelStore store, Vec3 player) {
        return update(view, store, player, 1000);
    }

    private static List<CustomPacketPayload> update(
            PlayerView view, SubLevelStore store, Vec3 player, double maxDistance) {
        List<CustomPacketPayload> sent = new ArrayList<>();
        view.update(index(view, store), player, maxDistance, PLENTY_OF_BYTES, sent::add);
        return sent;
    }

    private static SubLevelIndex index(PlayerView view, SubLevelStore store) {
        SubLevelIndex index = INDEXES.computeIfAbsent(view, unused -> new SubLevelIndex());
        index.apply(store.all());
        return index;
    }

    private static long modelsOf(UUID id, List<CustomPacketPayload> payloads) {
        return payloads.stream()
                .filter(payload -> payload instanceof LodSubLevelPayload told && told.subLevelId().equals(id))
                .count();
    }

    private static boolean hasModel(SubLevelStore store, UUID id) {
        KnownSubLevel known = store.find(id);
        return known != null && known.model() != null;
    }
}
