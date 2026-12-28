package io.github.casjur.distantships.client;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.LodQuad;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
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
 * Combines the models that stand still into a few meshes for each region, because drawing thousands of separate meshes
 * is slow. Only use it on the render thread.
 *
 * <p>A model can be left out of a combined mesh at any moment, for example when it starts to move. It is then drawn by
 * itself, and the combined mesh is made again in the background.
 */
final class StillModels {
    private static final int REGION_BLOCKS = 512;
    private static final long MILLIS_BETWEEN_UPDATES = 1000;
    /** About 1.4 MB. Sending much more to the graphics card at once causes a visible hitch. */
    private static final int MAX_QUADS_PER_MESH = 10_000;
    /** Models in the same square of this size go into the same mesh if possible, so fewer meshes are in view. */
    private static final int SQUARE_BLOCKS = 128;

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

    /** Adds the combined meshes to the draws of this frame, and tells the models in them. */
    void prepare(Vec3 camera, Matrix4f modelView, Frustum frustum, double maxDistance, List<LodDraw> draws) {
        // One mesh per frame, for all regions together.
        for (Region region : regions.values()) {
            if (region.uploadNext()) {
                break;
            }
        }
        for (Region region : regions.values()) {
            region.prepare(camera, modelView, frustum, maxDistance, draws);
        }
    }

    void clear() {
        regions.values().forEach(Region::close);
        regions.clear();
    }

    /** A model in a combined mesh, as it was when the mesh was made. */
    private record Part(
            DistantModel model, int version, List<LodQuad> quads, Matrix4f transform, Quaternionf rotation,
            AABB bounds) {
        boolean isUpToDate() {
            return model.version() == version;
        }
    }

    /** The contents of a combined mesh. */
    private record MeshPlan(List<Part> parts, LodMesh.Data data) {
        static List<MeshPlan> of(List<Part> parts) {
            List<Part> sorted = new ArrayList<>(parts);
            sorted.sort(Comparator
                    .comparingInt((Part part) -> Mth.floor(part.bounds.minX / SQUARE_BLOCKS))
                    .thenComparingInt(part -> Mth.floor(part.bounds.minZ / SQUARE_BLOCKS)));
            List<MeshPlan> plans = new ArrayList<>();
            try {
                int start = 0;
                while (start < sorted.size()) {
                    int end = start;
                    int quads = 0;
                    do {
                        quads += sorted.get(end).quads.size();
                        end++;
                    } while (end < sorted.size() && quads + sorted.get(end).quads.size() <= MAX_QUADS_PER_MESH);
                    add(sorted.subList(start, end), plans);
                    start = end;
                }
            } catch (RuntimeException e) {
                plans.forEach(plan -> plan.data.close());
                throw e;
            }
            return plans;
        }

        private static void add(List<Part> parts, List<MeshPlan> plans) {
            LodMesh.Data data = LodMesh.Data.of(builder -> parts.forEach(part ->
                    LodMesh.addQuads(builder, part.quads, part.transform, part.rotation, false)));
            if (data != null) {
                plans.add(new MeshPlan(parts, data));
            }
        }
    }

    private record CombinedMesh(List<Part> parts, LodMesh mesh, AABB bounds) {
        static CombinedMesh of(MeshPlan plan) {
            AABB bounds = plan.parts.stream().map(Part::bounds).reduce(AABB::minmax).orElseThrow();
            return new CombinedMesh(plan.parts, new LodMesh(plan.data), bounds);
        }
    }

    private static final class Region {
        private final Vector3d origin;
        private boolean isClosed;
        private boolean isBuilding;

        private List<Part> parts = List.of();
        private List<CombinedMesh> meshes = List.of();
        /** Still have to go to the graphics card. The old meshes stay visible until all new ones are there. */
        private final Deque<MeshPlan> waiting = new ArrayDeque<>();
        private final List<CombinedMesh> newMeshes = new ArrayList<>();
        /** The detail of the meshes: the whole power of two below the pixels per block that they are made for. */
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
            return new Part(model, model.version(), level.quads(), transform, rotation, model.bounds());
        }

        private void build(List<Part> newParts, int newDetail) {
            isBuilding = true;
            CompletableFuture
                    .supplyAsync(() -> MeshPlan.of(newParts), Util.backgroundExecutor())
                    .whenCompleteAsync((plans, error) -> {
                        if (error != null) {
                            isBuilding = false;
                            DistantShips.LOGGER.error("Could not combine models", error);
                        } else if (isClosed) {
                            plans.forEach(plan -> plan.data.close());
                        } else {
                            parts = newParts;
                            detail = newDetail;
                            waiting.addAll(plans);
                            finishIfComplete();
                        }
                    }, Minecraft.getInstance());
        }

        /** @return whether there was something to send to the graphics card */
        private boolean uploadNext() {
            MeshPlan plan = waiting.poll();
            if (plan == null) {
                return false;
            }
            newMeshes.add(CombinedMesh.of(plan));
            finishIfComplete();
            return true;
        }

        private void finishIfComplete() {
            if (waiting.isEmpty()) {
                meshes.forEach(combined -> combined.mesh.close());
                meshes = List.copyOf(newMeshes);
                newMeshes.clear();
                isBuilding = false;
            }
        }

        private void prepare(
                Vec3 camera, Matrix4f modelView, Frustum frustum, double maxDistance, List<LodDraw> draws) {
            for (CombinedMesh combined : meshes) {
                prepare(combined, camera, modelView, frustum, maxDistance, draws);
            }
        }

        private void prepare(CombinedMesh combined, Vec3 camera, Matrix4f modelView, Frustum frustum,
                double maxDistance, List<LodDraw> draws) {
            LodMesh.Ranges ranges = new LodMesh.Ranges();
            int firstQuad = 0;
            for (Part part : combined.parts) {
                if (part.isUpToDate() && part.model.canBeCombined()) {
                    ranges.add(firstQuad, part.quads.size());
                    part.model.setCombined();
                }
                firstQuad += part.quads.size();
            }

            AABB bounds = combined.bounds;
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
            draws.add(new LodDraw(combined.mesh, LodMesh.Kind.PLAIN, transform, new Quaternionf(), ranges));
        }

        private void close() {
            isClosed = true;
            meshes.forEach(combined -> combined.mesh.close());
            newMeshes.forEach(combined -> combined.mesh.close());
            waiting.forEach(plan -> plan.data.close());
        }
    }
}
