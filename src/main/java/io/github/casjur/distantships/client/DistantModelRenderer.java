package io.github.casjur.distantships.client;

import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.client.render.LodBatch;
import io.github.casjur.distantships.client.render.LodDraw;
import io.github.casjur.distantships.client.render.LodScene;
import io.github.casjur.distantships.client.render.RealFog;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/** Decides in each frame which models to draw, where, and in how much detail. */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.CLIENT)
final class DistantModelRenderer {
    /** Models do not get close quickly enough to look at this in every frame. */
    private static final long MILLIS_BETWEEN_TEXTURE_UPDATES = 100;
    private static long lastTextureUpdateMillis;

    private static final StillModels STILL_MODELS = new StillModels();
    private static final LodBatch BATCH = new LodBatch();
    private static final LodScene SCENE = new LodScene();

    private DistantModelRenderer() {}

    static void clear() {
        STILL_MODELS.clear();
    }

    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || level == null
                || DistantModels.all().isEmpty() || !ClientConfig.SHOW.get()) {
            return;
        }

        Matrix4f projection = LodScene.projection(event.getProjectionMatrix());
        long now = Util.getMillis();
        Vec3 camera = event.getCamera().getPosition();
        Frustum frustum = new Frustum(event.getModelViewMatrix(), projection);
        frustum.prepare(camera.x, camera.y, camera.z);
        double pixelsPerBlockAtOneBlock =
                event.getProjectionMatrix().m11() * Minecraft.getInstance().getWindow().getHeight() / 2;
        STILL_MODELS.update(DistantModels.all(), camera, pixelsPerBlockAtOneBlock, now);

        followConnected(followReal(level, camera, now), now);
        hideUnwanted(camera, pixelsPerBlockAtOneBlock, now);
        if (now - lastTextureUpdateMillis >= MILLIS_BETWEEN_TEXTURE_UPDATES) {
            lastTextureUpdateMillis = now;
            for (DistantModel model : DistantModels.all()) {
                model.updateTexturedMesh(camera, pixelsPerBlockAtOneBlock, now, ModelLoader::loadTextured);
            }
        }

        List<LodDraw> draws = new ArrayList<>();
        STILL_MODELS.prepare(camera, event.getModelViewMatrix(), frustum, draws);
        for (DistantModel model : DistantModels.all()) {
            model.prepare(camera, event.getModelViewMatrix(), pixelsPerBlockAtOneBlock, frustum, now, draws, BATCH);
        }
        BATCH.finish(event.getModelViewMatrix(), draws);
        if (!draws.isEmpty()) {
            SCENE.draw(draws, event.getProjectionMatrix(), projection);
        }
    }

    private static void hideUnwanted(Vec3 camera, double pixelsPerBlockAtOneBlock, long nowMillis) {
        int maxDistance = ClientConfig.MAX_DISTANCE.get();
        int minPixels = ClientConfig.MIN_PIXELS.get();
        // There can be thousands of models, so do not look at them if everything is shown.
        if (maxDistance < ClientConfig.MAX_DISTANCE.getDefault() || minPixels > 0) {
            for (DistantModel model : DistantModels.all()) {
                model.hideIfUnwanted(camera, maxDistance, minPixels, pixelsPerBlockAtOneBlock, nowMillis);
            }
        }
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
        for (DistantModel model : DistantModels.all()) {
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
        for (DistantModel model : DistantModels.all()) {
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
}
