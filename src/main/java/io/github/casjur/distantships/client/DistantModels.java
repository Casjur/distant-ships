package io.github.casjur.distantships.client;

import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.LodMesher;
import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodModelCodec;
import io.github.casjur.distantships.model.LodQuad;
import io.github.casjur.distantships.network.LodModelPayload;
import io.github.casjur.distantships.network.LodPayloads;
import io.github.casjur.distantships.network.LodPose;
import io.github.casjur.distantships.network.LodPosesPayload;
import io.github.casjur.distantships.network.LodRemovePayload;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Receives models from the server and shows them while Sable does not show the sub-level itself. */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.CLIENT)
final class DistantModels {
    /** By network id. */
    private static final Int2ObjectMap<DistantModel> MODELS = new Int2ObjectOpenHashMap<>();

    private DistantModels() {}

    @SubscribeEvent
    static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        LodPayloads.register(event, DistantModels::onModel, DistantModels::onPoses, DistantModels::onRemove);
    }

    private static void onModel(LodModelPayload payload, IPayloadContext context) {
        LodPose pose = payload.pose();
        DistantModel model = MODELS.get(pose.networkId());
        if (model == null) {
            model = new DistantModel(payload.subLevelId(), pose, Util.getMillis());
            MODELS.put(pose.networkId(), model);
        } else {
            model.motion().moveTo(pose, Util.getMillis());
        }
        loadModel(model, payload.model());
    }

    private static void loadModel(DistantModel target, byte[] bytes) {
        int request = target.requestModel();
        HolderGetter<Block> blocks = BuiltInRegistries.BLOCK.asLookup();
        CompletableFuture
                .supplyAsync(() -> {
                    LodModel model = decode(bytes, blocks);
                    return new Result(model, LodMesher.mesh(model));
                }, Util.backgroundExecutor())
                .thenAcceptAsync(result -> {
                    // The model may have been removed in the meantime.
                    if (MODELS.containsValue(target)) {
                        target.finishModel(request, result.model(), result.quads());
                    }
                }, Minecraft.getInstance())
                .exceptionally(error -> {
                    DistantShips.LOGGER.error("Could not load the model of {}", target.subLevelId(), error);
                    return null;
                });
    }

    private static LodModel decode(byte[] bytes, HolderGetter<Block> blocks) {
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
        }
    }

    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || MODELS.isEmpty() || level == null) {
            return;
        }

        ClientSubLevelContainer container = SubLevelContainer.getContainer(level);
        float farPlane = Minecraft.getInstance().gameRenderer.getDepthFar();
        float brightness = level.getSkyDarken(event.getPartialTick().getGameTimeDeltaPartialTick(false));
        long now = Util.getMillis();
        for (DistantModel model : MODELS.values()) {
            if (!isShownBySable(container, model.subLevelId())) {
                model.draw(event.getCamera().getPosition(), event.getModelViewMatrix(), event.getProjectionMatrix(),
                        event.getFrustum(), farPlane, brightness, now);
            }
        }
    }

    private static boolean isShownBySable(ClientSubLevelContainer container, UUID subLevelId) {
        return container != null
                && container.getSubLevel(subLevelId) instanceof ClientSubLevel subLevel
                && subLevel.isFinalized();
    }

    private record Result(LodModel model, List<LodQuad> quads) {}
}
