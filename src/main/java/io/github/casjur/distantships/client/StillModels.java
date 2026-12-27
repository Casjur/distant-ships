package io.github.casjur.distantships.client;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.LodQuad;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/**
 * Combines the models that stand still into one mesh for each region, because drawing thousands of separate meshes is
 * slow. Only use it on the render thread.
 *
 * <p>A model can be left out of a combined mesh at any moment, for example when it starts to move. It is then drawn by
 * itself, and the combined mesh is made again in the background.
 */
final class StillModels {
    private static final int REGION_BLOCKS = 512;
    private static final long MILLIS_BETWEEN_UPDATES = 1000;

    private final Map<Long, Region> regions = new HashMap<>();
    private long lastUpdateMillis;

    /** Looks for changes about once per second, and starts making new meshes where needed. */
    void update(Collection<DistantModel> models, Vec3 camera, double pixelsPerBlockAtOneBlock, long nowMillis) {
        if (nowMillis - lastUpdateMillis < MILLIS_BETWEEN_UPDATES) {
            return;
        }
        lastUpdateMillis = nowMillis;

        Map<Long, List<DistantModel>> modelsByRegion = new HashMap<>();
        for (DistantModel model : models) {
            if (model.isStill(nowMillis)) {
                Vector3d center = model.motion().center(nowMillis);
                long key = ChunkPos.asLong(
                        Mth.floor(center.x / REGION_BLOCKS), Mth.floor(center.z / REGION_BLOCKS));
                modelsByRegion.computeIfAbsent(key, unused -> new ArrayList<>()).add(model);
            }
        }

        for (Iterator<Map.Entry<Long, Region>> iterator = regions.entrySet().iterator(); iterator.hasNext(); ) {
            Map.Entry<Long, Region> entry = iterator.next();
            if (!modelsByRegion.containsKey(entry.getKey())) {
                entry.getValue().close();
                iterator.remove();
            }
        }
        modelsByRegion.forEach((key, regionModels) -> regions
                .computeIfAbsent(key, unused -> new Region(ChunkPos.getX(key), ChunkPos.getZ(key)))
                .update(regionModels, camera, pixelsPerBlockAtOneBlock, nowMillis));
    }

    /**
     * Adds the combined meshes to the draws of this frame.
     *
     * @param canCombine whether a model may be drawn as part of a combined mesh in this frame
     * @return the models that are taken care of
     */
    Set<DistantModel> prepare(Vec3 camera, Matrix4f modelView, Frustum frustum, double maxDistance,
            Predicate<DistantModel> canCombine, List<LodDraw> draws) {
        Set<DistantModel> done = new HashSet<>();
        for (Region region : regions.values()) {
            region.prepare(camera, modelView, frustum, maxDistance, canCombine, draws, done);
        }
        return done;
    }

    void clear() {
        regions.values().forEach(Region::close);
        regions.clear();
    }

    /** A model in a combined mesh, as it was when the mesh was made. */
    private record Part(
            DistantModel model, int version, List<LodQuad> quads, Matrix4f transform, Quaternionf rotation) {
        boolean isUpToDate() {
            return model.version() == version;
        }
    }

    private static final class Region {
        private final Vector3d origin;
        private boolean isClosed;
        private boolean isBuilding;

        private List<Part> parts = List.of();
        @Nullable
        private LodMesh mesh;
        private AABB bounds;
        /** The detail of the mesh: the whole power of two below the number of pixels per block that it is made for. */
        private int detail;

        private Region(int x, int z) {
            origin = new Vector3d((double) x * REGION_BLOCKS, 0, (double) z * REGION_BLOCKS);
        }

        private void update(
                List<DistantModel> models, Vec3 camera, double pixelsPerBlockAtOneBlock, long nowMillis) {
            double distanceX = Math.max(0, Math.abs(camera.x - origin.x - REGION_BLOCKS / 2.0) - REGION_BLOCKS / 2.0);
            double distanceZ = Math.max(0, Math.abs(camera.z - origin.z - REGION_BLOCKS / 2.0) - REGION_BLOCKS / 2.0);
            double pixelsPerBlock = pixelsPerBlockAtOneBlock / Math.max(1, Math.hypot(distanceX, distanceZ));
            int wantedDetail = Math.getExponent(pixelsPerBlock);

            // A bit too much detail is fine, so flying back and forth does not make new meshes all the time.
            boolean isDetailRight = detail == wantedDetail || detail == wantedDetail + 1;
            if (isBuilding || isDetailRight && hasSameModels(models)) {
                return;
            }

            List<Part> newParts = new ArrayList<>();
            for (DistantModel model : models) {
                Part part = part(model, Math.scalb(1.0, wantedDetail), nowMillis);
                if (part != null) {
                    newParts.add(part);
                }
            }
            build(newParts, wantedDetail);
        }

        private boolean hasSameModels(List<DistantModel> models) {
            Set<DistantModel> current = new HashSet<>();
            for (Part part : parts) {
                if (!part.isUpToDate()) {
                    return false;
                }
                current.add(part.model);
            }
            int combinable = 0;
            for (DistantModel model : models) {
                if (model.isCombinable()) {
                    combinable++;
                    if (!current.contains(model)) {
                        return false;
                    }
                }
            }
            return combinable == current.size();
        }

        @Nullable
        private Part part(DistantModel model, double pixelsPerBlock, long nowMillis) {
            if (!model.isCombinable()) {
                return null;
            }
            LodPiece.Level level = model.body().chooseLevel(pixelsPerBlock);
            Vector3d position = model.motion().center(nowMillis).sub(origin);
            Quaternionf rotation = model.motion().rotation(nowMillis);
            Matrix4f transform = new Matrix4f()
                    .translate((float) position.x, (float) position.y, (float) position.z)
                    .mul(model.body().cellsToPivot(level, rotation));
            return new Part(model, model.version(), level.quads(), transform, rotation);
        }

        private void build(List<Part> newParts, int newDetail) {
            isBuilding = true;
            CompletableFuture
                    .supplyAsync(() -> Optional.ofNullable(LodMesh.Data.of(builder -> newParts.forEach(part ->
                            LodMesh.addQuads(builder, part.quads, part.transform, part.rotation, false)))),
                            Util.backgroundExecutor())
                    .whenCompleteAsync((data, error) -> {
                        isBuilding = false;
                        if (error != null) {
                            DistantShips.LOGGER.error("Could not combine models", error);
                        } else {
                            finish(newParts, newDetail, data.orElse(null));
                        }
                    }, Minecraft.getInstance());
        }

        private void finish(List<Part> newParts, int newDetail, @Nullable LodMesh.Data data) {
            if (isClosed) {
                if (data != null) {
                    data.close();
                }
                return;
            }
            closeMesh();
            parts = newParts;
            detail = newDetail;
            mesh = data == null ? null : new LodMesh(data);
            bounds = null;
            for (Part part : parts) {
                AABB partBounds = part.model.bounds();
                bounds = bounds == null ? partBounds : bounds.minmax(partBounds);
            }
        }

        private void prepare(Vec3 camera, Matrix4f modelView, Frustum frustum, double maxDistance,
                Predicate<DistantModel> canCombine, List<LodDraw> draws, Set<DistantModel> done) {
            if (mesh == null) {
                return;
            }
            LodMesh.Ranges ranges = new LodMesh.Ranges();
            int firstQuad = 0;
            for (Part part : parts) {
                if (part.isUpToDate() && canCombine.test(part.model)) {
                    ranges.add(firstQuad, part.quads.size());
                    done.add(part.model);
                }
                firstQuad += part.quads.size();
            }

            double farthest = bounds.getCenter().distanceTo(camera)
                    + new Vec3(bounds.getXsize(), bounds.getYsize(), bounds.getZsize()).length() / 2;
            double shrink = DistantModel.shrinkFactor(farthest, maxDistance);
            // The frustum reaches as far as the far plane, so check the place where the mesh is really drawn.
            AABB drawnBounds = new AABB(
                    camera.add(bounds.getMinPosition().subtract(camera).scale(shrink)),
                    camera.add(bounds.getMaxPosition().subtract(camera).scale(shrink)));
            if (ranges.isEmpty() || !frustum.isVisible(drawnBounds)) {
                return;
            }

            Vector3d position = new Vector3d(origin).sub(camera.x, camera.y, camera.z).mul(shrink);
            Matrix4f transform = new Matrix4f(modelView)
                    .translate((float) position.x, (float) position.y, (float) position.z)
                    .scale((float) shrink);
            draws.add(new LodDraw(mesh, LodMesh.Kind.PLAIN, transform, new Quaternionf(), ranges));
        }

        private void closeMesh() {
            if (mesh != null) {
                mesh.close();
                mesh = null;
            }
        }

        private void close() {
            isClosed = true;
            closeMesh();
        }
    }
}
