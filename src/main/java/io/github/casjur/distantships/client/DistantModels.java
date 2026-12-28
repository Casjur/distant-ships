package io.github.casjur.distantships.client;

import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.client.mesh.DetailedMesher;
import io.github.casjur.distantships.client.mesh.LodLevel;
import io.github.casjur.distantships.client.render.FarProjection;
import io.github.casjur.distantships.client.render.LodBatch;
import io.github.casjur.distantships.client.render.LodDraw;
import io.github.casjur.distantships.client.render.LodMesh;
import io.github.casjur.distantships.client.render.LodTerrain;
import io.github.casjur.distantships.client.render.RealFog;
import io.github.casjur.distantships.client.render.ShaderPacks;
import io.github.casjur.distantships.client.render.WorldDepth;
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
import javax.annotation.Nullable;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/** Receives models from the server and shows them while Sable does not show the sub-level itself. */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.CLIENT)
final class DistantModels {
    /** By network id. */
    private static final Int2ObjectMap<DistantModel> MODELS = new Int2ObjectOpenHashMap<>();

    /** The network ids of models that the server still has to be asked for. */
    private static final IntList REQUESTS = new IntArrayList();

    private static final ModelCache CACHE =
            new ModelCache(FMLPaths.GAMEDIR.get().resolve(DistantShips.MODID).resolve("models"),
                    () -> ClientConfig.CACHE_MEGABYTES.get() * 1024L * 1024);

    /** Models do not get close quickly enough to look at this in every frame. */
    private static final long MILLIS_BETWEEN_TEXTURE_UPDATES = 100;
    private static long lastTextureUpdateMillis;

    private static final StillModels STILL_MODELS = new StillModels();
    private static final LodBatch BATCH = new LodBatch();

    /** Null until it is needed. */
    @Nullable
    private static WorldDepth worldDepth;

    private DistantModels() {}

    @SubscribeEvent
    static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        LodPayloads.registerToClient(event, DistantModels::onSubLevel, DistantModels::onModel, DistantModels::onPoses,
                DistantModels::onParts, DistantModels::onRemove, (payload, context) -> clear());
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
        if (!REQUESTS.isEmpty() && ClientConfig.SHOW.get()) {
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
            clear();
        }
    }

    private static void clear() {
        MODELS.values().forEach(DistantModel::close);
        MODELS.clear();
        REQUESTS.clear();
        STILL_MODELS.clear();
    }

    /** Resource packs change the colours of blocks, and where their textures are. */
    @SubscribeEvent
    static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> MODELS.forEach((networkId, model) -> {
            if (model.encodedModel() != null && !model.isWaiting()) {
                loadModel(networkId, model, model.encodedModel());
            }
        }));
    }

    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || MODELS.isEmpty() || level == null
                || !ClientConfig.SHOW.get()) {
            return;
        }

        // Shader packs use the depth to add fog, and other mods have terrain with a depth of its own.
        boolean isSqueezed = LodTerrain.HAS_VOXY || LodTerrain.HAS_DISTANT_HORIZONS || ShaderPacks.areUsed();
        Matrix4f projection = isSqueezed
                ? squeezedProjection(event.getProjectionMatrix())
                : farProjection(event.getProjectionMatrix());
        long now = Util.getMillis();
        Vec3 camera = event.getCamera().getPosition();
        Frustum frustum = new Frustum(event.getModelViewMatrix(), projection);
        frustum.prepare(camera.x, camera.y, camera.z);
        double pixelsPerBlockAtOneBlock =
                event.getProjectionMatrix().m11() * Minecraft.getInstance().getWindow().getHeight() / 2;
        STILL_MODELS.update(MODELS.values(), camera, pixelsPerBlockAtOneBlock, now);

        followConnected(followReal(level, camera, now), now);
        hideUnwanted(camera, pixelsPerBlockAtOneBlock, now);
        if (now - lastTextureUpdateMillis >= MILLIS_BETWEEN_TEXTURE_UPDATES) {
            lastTextureUpdateMillis = now;
            for (DistantModel model : MODELS.values()) {
                model.updateTexturedMesh(camera, pixelsPerBlockAtOneBlock, now, DistantModels::loadTexturedMesh);
            }
        }

        List<LodDraw> draws = new ArrayList<>();
        STILL_MODELS.prepare(camera, event.getModelViewMatrix(), frustum, draws);
        for (DistantModel model : MODELS.values()) {
            model.prepare(camera, event.getModelViewMatrix(), pixelsPerBlockAtOneBlock, frustum, now, draws, BATCH);
        }
        BATCH.finish(event.getModelViewMatrix(), draws);
        if (draws.isEmpty()) {
            return;
        }
        if (isSqueezed) {
            if (worldDepth == null) {
                worldDepth = new WorldDepth();
            }
            worldDepth.squeeze(event.getProjectionMatrix(), projection, LodTerrain.current());
            LodMesh.drawAll(draws, projection);
            worldDepth.restore();
        } else {
            LodMesh.drawAll(draws, projection);
        }
    }

    private static void hideUnwanted(Vec3 camera, double pixelsPerBlockAtOneBlock, long nowMillis) {
        int maxDistance = ClientConfig.MAX_DISTANCE.get();
        int minPixels = ClientConfig.MIN_PIXELS.get();
        // There can be thousands of models, so do not look at them if everything is shown.
        if (maxDistance < ClientConfig.MAX_DISTANCE.getDefault() || minPixels > 0) {
            for (DistantModel model : MODELS.values()) {
                model.hideIfUnwanted(camera, maxDistance, minPixels, pixelsPerBlockAtOneBlock, nowMillis);
            }
        }
    }

    private static Matrix4f farProjection(Matrix4f projection) {
        GameRenderer renderer = Minecraft.getInstance().gameRenderer;
        return FarProjection.extend(projection, renderer.getDepthFar(), renderer.getRenderDistance());
    }

    /**
     * Most shader packs hide everything beyond the render distance in fog, using the depth. Distant Horizons does the
     * same with its terrain. Voxy moves the fog and the far plane further away.
     */
    private static Matrix4f squeezedProjection(Matrix4f projection) {
        GameRenderer renderer = Minecraft.getInstance().gameRenderer;
        float limit = LodTerrain.HAS_VOXY ? renderer.getDepthFar() * 0.75f : renderer.getRenderDistance() * 0.6f;
        return FarProjection.squeeze(projection, renderer.getDepthFar(), limit);
    }

    /**
     * Prepares all models for this frame. They move to where Sable has the sub-level itself, and hide if it is visible.
     *
     * @return the models that Sable has the sub-level of
     */
    private static Set<DistantModel> followReal(ClientLevel level, Vec3 camera, long nowMillis) {
        Set<DistantModel> following = new HashSet<>();
        ClientSubLevelContainer container = SubLevelContainer.getContainer(level);
        RealFog fog = RealFog.current();
        for (DistantModel model : MODELS.values()) {
            if (container != null && container.getSubLevel(model.subLevelId()) instanceof ClientSubLevel subLevel
                    && subLevel.isFinalized()) {
                model.startFrame(subLevel, camera, fog, nowMillis);
                following.add(model);
            } else {
                model.startFrame();
            }
        }
        return following;
    }

    /**
     * Sable decides for each sub-level whether a player can see it, so only half of a dragon may be there. The models
     * of the other half follow the nearest segment that is.
     */
    private static void followConnected(Set<DistantModel> following, long nowMillis) {
        Map<UUID, List<DistantModel>> followingByGroup =
                following.stream().collect(Collectors.groupingBy(DistantModel::group));
        if (followingByGroup.isEmpty()) {
            return;
        }
        for (DistantModel model : MODELS.values()) {
            List<DistantModel> connected = followingByGroup.get(model.group());
            if (connected != null && !following.contains(model)) {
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
