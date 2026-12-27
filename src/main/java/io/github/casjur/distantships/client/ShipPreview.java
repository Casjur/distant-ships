package io.github.casjur.distantships.client;

import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.ShipMesher;
import io.github.casjur.distantships.model.ShipModel;
import io.github.casjur.distantships.model.ShipModelBuilder;
import io.github.casjur.distantships.model.ShipQuad;
import io.github.casjur.distantships.model.ShipSnapshot;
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
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * Shows the simplified model of every nearby ship above the ship itself, to compare the two.
 *
 * <p>{@code /distantships preview} turns it on and off. The models are made when it is turned on, so later changes
 * to a ship do not show up.
 */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.CLIENT)
final class ShipPreview {
    private static final Map<ClientSubLevel, ShipMesh> MESHES = new HashMap<>();

    private static boolean enabled;
    /** Goes up whenever the preview is turned off, so that models that are finished too late can be ignored. */
    private static int session;

    private ShipPreview() {}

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
        ClientSubLevelContainer ships = level == null ? null : SubLevelContainer.getContainer(level);
        if (enabled || ships == null) {
            disable();
            source.sendSuccess(() -> Component.translatable("commands.distantships.preview.off"), false);
            return 0;
        }

        enabled = true;
        List<ClientSubLevel> loaded = ships.getAllSubLevels().stream().filter(ClientSubLevel::isFinalized).toList();
        loaded.forEach(ship -> addShip(ship, source));
        source.sendSuccess(() -> Component.translatable("commands.distantships.preview.on", loaded.size()), false);
        return loaded.size();
    }

    private static void disable() {
        enabled = false;
        session++;
        MESHES.values().forEach(ShipMesh::close);
        MESHES.clear();
    }

    private static void addShip(ClientSubLevel ship, CommandSourceStack source) {
        ShipSnapshot snapshot = ShipSnapshot.of(ship);
        int startedIn = session;
        CompletableFuture
                .supplyAsync(() -> {
                    ShipModel model = ShipModelBuilder.build(snapshot);
                    return new Result(model, ShipMesher.mesh(model));
                }, Util.backgroundExecutor())
                .thenAcceptAsync(result -> {
                    if (startedIn == session && !result.quads().isEmpty()) {
                        MESHES.put(ship, new ShipMesh(result.model(), result.quads()));
                        source.sendSuccess(() -> describe(ship, result), false);
                    }
                }, Minecraft.getInstance())
                .exceptionally(error -> {
                    DistantShips.LOGGER.error("Could not make a model of {}", ship, error);
                    return null;
                });
    }

    private static Component describe(ClientSubLevel ship, Result result) {
        ShipModel model = result.model();
        String name = ship.getName() == null ? ship.getUniqueId().toString() : ship.getName();
        return Component.translatable("commands.distantships.preview.ship", name,
                model.sizeX(), model.sizeY(), model.sizeZ(), model.cellSize(), result.quads().size());
    }

    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || MESHES.isEmpty() || level == null) {
            return;
        }

        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        float brightness = level.getSkyDarken(partialTick);
        MESHES.forEach((ship, mesh) -> {
            if (ship.isRemoved()) {
                return;
            }
            Pose3d pose = new Pose3d(ship.renderPose(partialTick));
            pose.position().add(0, ship.boundingBox().maxY() - ship.boundingBox().minY() + 2, 0);
            mesh.draw(pose, event.getCamera().getPosition(), event.getModelViewMatrix(), event.getProjectionMatrix(),
                    brightness);
        });
    }

    private record Result(ShipModel model, List<ShipQuad> quads) {}
}
