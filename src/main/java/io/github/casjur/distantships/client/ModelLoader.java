package io.github.casjur.distantships.client;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.client.mesh.DetailedMesher;
import io.github.casjur.distantships.client.mesh.LodLevel;
import io.github.casjur.distantships.client.render.LodMesh;
import io.github.casjur.distantships.model.LodAssembly;
import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodModelCodec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;

/** Turns models into something that can be drawn, in the background. Only call it on the render thread. */
final class ModelLoader {
    private ModelLoader() {}

    /** Loads a model that was received, or loads it again after the resource packs changed. */
    static void load(int networkId, DistantModel target, byte[] bytes) {
        int request = target.stopWaiting();
        HolderGetter<Block> blocks = BuiltInRegistries.BLOCK.asLookup();
        CompletableFuture
                .supplyAsync(() -> {
                    LodAssembly model = decode(bytes, blocks);
                    return new Result(model, pieces(model).map(LodLevel::of).toList());
                }, Util.backgroundExecutor())
                .thenAcceptAsync(result -> {
                    // The sub-level may have been removed in the meantime.
                    if (DistantModels.find(networkId) == target) {
                        target.finishModel(request, bytes, result.model(), result.levels(), Util.getMillis());
                    }
                }, Minecraft.getInstance())
                .exceptionally(error -> {
                    DistantShips.LOGGER.error("Could not load the model of {}", target.subLevelId(), error);
                    return null;
                });
    }

    /** Makes the meshes with textures, for a model that is nearby. */
    static void loadTextured(DistantModel target) {
        byte[] bytes = target.encodedModel();
        HolderGetter<Block> blocks = BuiltInRegistries.BLOCK.asLookup();
        CompletableFuture
                .supplyAsync(() -> pieces(decode(bytes, blocks)).map(ModelLoader::makeTexturedMesh).toList(),
                        Util.backgroundExecutor())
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

    private record Result(LodAssembly model, List<List<LodLevel>> levels) {}
}
