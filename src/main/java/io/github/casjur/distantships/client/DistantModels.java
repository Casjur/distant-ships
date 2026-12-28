package io.github.casjur.distantships.client;

import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.LodAssembly;
import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodModelCodec;
import io.github.casjur.distantships.model.ModelHash;
import io.github.casjur.distantships.network.LodModelPayload;
import io.github.casjur.distantships.network.LodPartsPayload;
import io.github.casjur.distantships.network.LodPayloads;
import io.github.casjur.distantships.network.LodPose;
import io.github.casjur.distantships.network.LodPosesPayload;
import io.github.casjur.distantships.network.LodRemovePayload;
import io.github.casjur.distantships.network.LodRequestPayload;
import io.github.casjur.distantships.network.LodSubLevelPayload;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.joml.Vector3d;

/** Receives models from the server and shows them while Sable does not show the sub-level itself. */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.CLIENT)
final class DistantModels {
    /** By network id. */
    private static final Int2ObjectMap<DistantModel> MODELS = new Int2ObjectOpenHashMap<>();

    /** The network ids of models that the server still has to be asked for. */
    private static final IntList REQUESTS = new IntArrayList();

    private static final long MAX_CACHE_BYTES = 100 * 1024 * 1024;
    private static final ModelCache CACHE =
            new ModelCache(FMLPaths.GAMEDIR.get().resolve(DistantShips.MODID).resolve("models"), MAX_CACHE_BYTES);

    private static final StillModels STILL_MODELS = new StillModels();
    private static final LodBatch BATCH = new LodBatch();

    private static final boolean HAS_VOXY = ModList.get().isLoaded("voxy");

    private DistantModels() {}

    @SubscribeEvent
    static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        LodPayloads.registerToClient(event, DistantModels::onSubLevel, DistantModels::onModel, DistantModels::onPoses,
                DistantModels::onParts, DistantModels::onRemove);
    }

    /** The server only has to send models over a real connection, so the host of a world does not need the cache. */
    @SubscribeEvent
    static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        if (!event.getConnection().isMemoryConnection()) {
            CACHE.clean();
        }
    }

    private static void onSubLevel(LodSubLevelPayload payload, IPayloadContext context) {
        LodPose pose = payload.pose();
        DistantModel model = MODELS.get(pose.networkId());
        if (model == null) {
            model = new DistantModel(payload.subLevelId(), payload.group(), pose, Util.getMillis());
            MODELS.put(pose.networkId(), model);
        } else {
            model.setGroup(payload.group());
            model.motion().moveTo(pose, Util.getMillis());
        }
        if (model.hasReceived(payload.modelHash())) {
            model.changePartMotions(payload.motions(), Util.getMillis());
        } else {
            findModel(pose.networkId(), model, payload, context.connection().isMemoryConnection());
        }
    }

    /** Uses the model from the disk, or asks the server for it. */
    private static void findModel(
            int networkId, DistantModel target, LodSubLevelPayload payload, boolean isMemoryConnection) {
        int request = target.startModel(payload.modelHash(), payload.motions());
        if (isMemoryConnection) {
            REQUESTS.add(networkId);
            return;
        }
        CACHE.read(payload.modelHash()).thenAcceptAsync(bytes -> {
            // The sub-level may have been removed or changed in the meantime.
            if (MODELS.get(networkId) == target && target.isCurrent(request)) {
                if (bytes == null) {
                    REQUESTS.add(networkId);
                } else {
                    loadModel(networkId, target, bytes);
                }
            }
        }, Minecraft.getInstance());
    }

    @SubscribeEvent
    static void onClientTick(ClientTickEvent.Post event) {
        if (!REQUESTS.isEmpty()) {
            IntList next = REQUESTS.subList(0, Math.min(REQUESTS.size(), LodRequestPayload.MAX_IDS));
            PacketDistributor.sendToServer(new LodRequestPayload(List.copyOf(next)));
            next.clear();
        }
    }

    private static void onModel(LodModelPayload payload, IPayloadContext context) {
        DistantModel target = MODELS.get(payload.networkId());
        ModelHash hash = ModelHash.of(payload.model());
        if (target != null && target.isWaitingFor(hash)) {
            loadModel(payload.networkId(), target, payload.model());
            if (!context.connection().isMemoryConnection()) {
                CACHE.write(hash, payload.model());
            }
        }
    }

    private static void loadModel(int networkId, DistantModel target, byte[] bytes) {
        int request = target.stopWaiting();
        HolderGetter<Block> blocks = BuiltInRegistries.BLOCK.asLookup();
        CompletableFuture
                .supplyAsync(() -> {
                    LodAssembly model = decode(bytes, blocks);
                    return new Result(model, pieces(model).map(LodLevel::of).toList());
                }, Util.backgroundExecutor())
                .thenAcceptAsync(result -> {
                    // The sub-level may have been removed in the meantime.
                    if (MODELS.get(networkId) == target) {
                        target.finishModel(request, bytes, result.model(), result.levels(), Util.getMillis());
                    }
                }, Minecraft.getInstance())
                .exceptionally(error -> {
                    DistantShips.LOGGER.error("Could not load the model of {}", target.subLevelId(), error);
                    return null;
                });
    }

    private static void loadTexturedMesh(DistantModel target) {
        byte[] bytes = target.encodedModel();
        HolderGetter<Block> blocks = BuiltInRegistries.BLOCK.asLookup();
        CompletableFuture
                .supplyAsync(() -> {
                    return pieces(decode(bytes, blocks)).map(DistantModels::makeTexturedMesh).toList();
                }, Util.backgroundExecutor())
                .thenAcceptAsync(meshes -> target.finishTexturedMeshes(bytes, meshes), Minecraft.getInstance())
                .exceptionally(error -> {
                    DistantShips.LOGGER.error("Could not make textures for {}", target.subLevelId(), error);
                    return null;
                });
    }

    private static Stream<LodModel> pieces(LodAssembly model) {
        return Stream.concat(Stream.of(model.body()), model.parts().stream());
    }

    /** Very large models have cells of several blocks, and those have no textures. */
    private static Optional<LodMesh.Data> makeTexturedMesh(LodModel model) {
        return model.cellSize() > 1
                ? Optional.empty()
                : Optional.ofNullable(LodMesh.Data.of(builder -> DetailedMesher.mesh(model, builder)));
    }

    private static LodAssembly decode(byte[] bytes, HolderGetter<Block> blocks) {
        try {
            return LodModelCodec.decode(bytes, blocks);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void onPoses(LodPosesPayload payload, IPayloadContext context) {
        for (LodPose pose : payload.poses()) {
            DistantModel model = MODELS.get(pose.networkId());
            if (model != null) {
                model.motion().moveTo(pose, Util.getMillis());
            }
        }
    }

    private static void onParts(LodPartsPayload payload, IPayloadContext context) {
        DistantModel model = MODELS.get(payload.networkId());
        if (model != null) {
            model.changePartMotions(payload.motions(), Util.getMillis());
        }
    }

    private static void onRemove(LodRemovePayload payload, IPayloadContext context) {
        for (int networkId : payload.networkIds()) {
            DistantModel model = MODELS.remove(networkId);
            if (model != null) {
                model.close();
            }
        }
    }

    @SubscribeEvent
    static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel) {
            MODELS.values().forEach(DistantModel::close);
            MODELS.clear();
            REQUESTS.clear();
            STILL_MODELS.clear();
        }
    }

    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || MODELS.isEmpty() || level == null) {
            return;
        }

        double maxDistance = maxDrawDistance();
        long now = Util.getMillis();
        Vec3 camera = event.getCamera().getPosition();
        double pixelsPerBlockAtOneBlock =
                event.getProjectionMatrix().m11() * Minecraft.getInstance().getWindow().getHeight() / 2;
        STILL_MODELS.update(MODELS.values(), camera, pixelsPerBlockAtOneBlock, now);

        Set<DistantModel> hidden = findShownBySable(level, now);
        followConnected(hidden, now);

        Set<DistantModel> separate = new HashSet<>();
        for (DistantModel model : MODELS.values()) {
            if (!hidden.contains(model) && model.updateTexturedMesh(
                    camera, pixelsPerBlockAtOneBlock, now, DistantModels::loadTexturedMesh)) {
                separate.add(model);
            }
        }

        List<LodDraw> draws = new ArrayList<>();
        Set<DistantModel> combined = STILL_MODELS.prepare(camera, event.getModelViewMatrix(), event.getFrustum(),
                maxDistance, model -> !hidden.contains(model) && !separate.contains(model), draws);
        for (DistantModel model : MODELS.values()) {
            if (!hidden.contains(model)) {
                model.prepare(camera, event.getModelViewMatrix(), pixelsPerBlockAtOneBlock, event.getFrustum(),
                        maxDistance, now, combined.contains(model), draws, BATCH);
            }
        }
        BATCH.finish(event.getModelViewMatrix(), draws);
        LodMesh.drawAll(draws, event.getProjectionMatrix());
    }

    /**
     * Minecraft cannot draw beyond its far plane, and most shader packs hide everything beyond the render distance in
     * fog. Voxy moves both of them further away, and drawing models where they really are lets its terrain hide them.
     */
    private static double maxDrawDistance() {
        return HAS_VOXY
                ? Minecraft.getInstance().gameRenderer.getDepthFar() * 0.75
                : Minecraft.getInstance().gameRenderer.getRenderDistance() * 0.6;
    }

    /** Returns the models that must be hidden, because the sub-level itself is visible. */
    private static Set<DistantModel> findShownBySable(ClientLevel level, long nowMillis) {
        Set<DistantModel> shown = new HashSet<>();
        ClientSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) {
            return shown;
        }
        for (DistantModel model : MODELS.values()) {
            if (container.getSubLevel(model.subLevelId()) instanceof ClientSubLevel subLevel
                    && subLevel.isFinalized()) {
                model.followReal(subLevel.renderPose(), nowMillis);
                shown.add(model);
            }
        }
        return shown;
    }

    /**
     * Sable decides for each sub-level whether a player can see it, so only half of a dragon may be there. The models
     * of the other half follow the nearest segment that is.
     */
    private static void followConnected(Set<DistantModel> shownBySable, long nowMillis) {
        Map<UUID, List<DistantModel>> shownByGroup =
                shownBySable.stream().collect(Collectors.groupingBy(DistantModel::group));
        if (shownByGroup.isEmpty()) {
            return;
        }
        for (DistantModel model : MODELS.values()) {
            List<DistantModel> connected = shownByGroup.get(model.group());
            if (connected != null && !shownBySable.contains(model)) {
                Vector3d center = model.motion().center(nowMillis);
                connected.stream()
                        .min(Comparator.comparingDouble(
                                other -> other.motion().center(nowMillis).distanceSquared(center)))
                        .ifPresent(model::follow);
            }
        }
    }

    private record Result(LodAssembly model, List<List<LodLevel>> levels) {}
}
