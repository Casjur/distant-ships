package io.github.casjur.distantships.client;

import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.client.mesh.LodLevel;
import io.github.casjur.distantships.client.render.LodDraw;
import io.github.casjur.distantships.client.render.LodMesh;
import io.github.casjur.distantships.model.BlockSnapshot;
import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodModelBuilder;
import io.github.casjur.distantships.model.LodQuad;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/**
 * Shows the simplified model of every nearby sub-level above the sub-level itself, to compare the two.
 *
 * <p>{@code /distantships preview} turns it on and off. The models are made when it is turned on, so later changes
 * to a sub-level do not show up.
 */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.CLIENT)
final class LodPreview {
    private static final Map<ClientSubLevel, PreviewModel> MODELS = new HashMap<>();

    private static boolean enabled;
    /** Goes up whenever the preview is turned off, so that models that are finished too late can be ignored. */
    private static int session;

    private LodPreview() {}

    @SubscribeEvent
    static void onRegisterCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(DistantShips.MODID)
                .then(Commands.literal("preview").executes(context -> toggle(context.getSource()))));
    }

    @SubscribeEvent
    static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        disable();
    }

    private static int toggle(CommandSourceStack source) {
        ClientLevel level = Minecraft.getInstance().level;
        ClientSubLevelContainer subLevels = level == null ? null : SubLevelContainer.getContainer(level);
        if (enabled || subLevels == null) {
            disable();
            source.sendSuccess(() -> Component.translatable("commands.distantships.preview.off"), false);
            return 0;
        }

        enabled = true;
        List<ClientSubLevel> loaded = subLevels.getAllSubLevels().stream().filter(ClientSubLevel::isFinalized).toList();
        loaded.forEach(subLevel -> addSubLevel(subLevel, source));
        source.sendSuccess(() -> Component.translatable("commands.distantships.preview.on", loaded.size()), false);
        return loaded.size();
    }

    private static void disable() {
        enabled = false;
        session++;
        MODELS.values().forEach(model -> model.mesh().close());
        MODELS.clear();
    }

    private static void addSubLevel(ClientSubLevel subLevel, CommandSourceStack source) {
        BlockSnapshot snapshot = BlockSnapshot.of(subLevel);
        int startedIn = session;
        CompletableFuture
                .supplyAsync(() -> {
                    LodModel model = LodModelBuilder.build(snapshot);
                    return new Result(model, LodLevel.of(model).getFirst().quads());
                }, Util.backgroundExecutor())
                .thenAcceptAsync(result -> {
                    if (startedIn == session && !result.quads().isEmpty()) {
                        LodMesh mesh = new LodMesh(LodMesh.Data.of(result.quads()));
                        MODELS.put(subLevel, new PreviewModel(result.model(), mesh));
                        source.sendSuccess(() -> describe(subLevel, result), false);
                    }
                }, Minecraft.getInstance())
                .exceptionally(error -> {
                    DistantShips.LOGGER.error("Could not make a model of {}", subLevel, error);
                    return null;
                });
    }

    private static Component describe(ClientSubLevel subLevel, Result result) {
        LodModel model = result.model();
        String name = subLevel.getName() == null ? subLevel.getUniqueId().toString() : subLevel.getName();
        return Component.translatable("commands.distantships.preview.sub_level", name,
                model.sizeX(), model.sizeY(), model.sizeZ(), model.cellSize(), result.quads().size());
    }

    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || MODELS.isEmpty() || level == null) {
            return;
        }

        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        List<LodDraw> draws = new ArrayList<>();
        MODELS.forEach((subLevel, model) -> {
            if (subLevel.isRemoved()) {
                return;
            }
            Pose3d pose = new Pose3d(subLevel.renderPose(partialTick));
            pose.position().add(0, subLevel.boundingBox().maxY() - subLevel.boundingBox().minY() + 2, 0);
            Matrix4f transform = transform(pose, model.model(), event.getCamera().getPosition());
            draws.add(new LodDraw(model.mesh(), LodMesh.Kind.PLAIN,
                    event.getModelViewMatrix().mul(transform, new Matrix4f()), new Quaternionf(pose.orientation())));
        });
        LodMesh.drawAll(draws, event.getProjectionMatrix());
    }

    private static Matrix4f transform(Pose3dc pose, LodModel model, Vec3 camera) {
        // Plot coordinates are in the millions, so subtract them as doubles before switching to floats.
        Vector3d position = pose.position().sub(camera.x, camera.y, camera.z, new Vector3d());
        Vector3d origin = new Vector3d(model.origin().getX(), model.origin().getY(), model.origin().getZ())
                .sub(pose.rotationPoint());
        return new Matrix4f()
                .translate((float) position.x, (float) position.y, (float) position.z)
                .rotate(new Quaternionf(pose.orientation()))
                .scale((float) pose.scale().x(), (float) pose.scale().y(), (float) pose.scale().z())
                .translate((float) origin.x, (float) origin.y, (float) origin.z)
                .scale(model.cellSize());
    }

    private record PreviewModel(LodModel model, LodMesh mesh) {}

    private record Result(LodModel model, List<LodQuad> quads) {}
}
