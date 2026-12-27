package io.github.casjur.distantships.client;

import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.network.LodPose;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/** A sub-level that the server told this client about. Only use it on the render thread. */
final class DistantModel implements AutoCloseable {
    private final UUID subLevelId;
    private final LodMotion motion;
    /** The number of models that were received, to recognise ones that are finished too late. */
    private int modelRequests;
    /** Starts with the most detailed one. Empty until the model is ready. */
    private final List<Level> levels = new ArrayList<>();
    private Vector3d halfSize = new Vector3d();

    DistantModel(UUID subLevelId, LodPose pose, long nowMillis) {
        this.subLevelId = subLevelId;
        this.motion = new LodMotion(pose, nowMillis);
    }

    UUID subLevelId() {
        return subLevelId;
    }

    LodMotion motion() {
        return motion;
    }

    int requestModel() {
        return ++modelRequests;
    }

    /** Sets the model, unless a newer one was received in the meantime. */
    void finishModel(int request, LodModel model, List<LodLevel> newLevels) {
        if (request != modelRequests) {
            return;
        }
        close();
        for (LodLevel level : newLevels) {
            if (!level.quads().isEmpty()) {
                levels.add(new Level(level.cellSize(), new LodMesh(level.quads())));
            }
        }
        halfSize = new Vector3d(model.sizeX(), model.sizeY(), model.sizeZ()).mul(model.cellSize() / 2.0);
    }

    /**
     * Only call this within {@link LodMesh#drawAll}.
     *
     * @param maxDistance models further away than this are drawn closer and smaller
     */
    void draw(Vec3 camera, Matrix4f modelView, Matrix4f projection, Frustum frustum, double maxDistance,
            long nowMillis) {
        if (levels.isEmpty()) {
            return;
        }

        Vector3d center = motion.center(nowMillis).sub(camera.x, camera.y, camera.z);
        int screenHeight = Minecraft.getInstance().getWindow().getHeight();
        double pixelsPerBlock = projection.m11() * screenHeight / 2 / center.length();
        Level level = chooseLevel(pixelsPerBlock);
        double shrink = shrinkFactor(center.length(), maxDistance);
        center.mul(shrink);
        double radius = halfSize.length() * shrink;
        AABB bounds = AABB.ofSize(camera.add(center.x, center.y, center.z), 2 * radius, 2 * radius, 2 * radius);
        if (!frustum.isVisible(bounds)) {
            return;
        }

        Quaternionf rotation = motion.rotation(nowMillis);
        Matrix4f transform = new Matrix4f(modelView)
                .translate((float) center.x, (float) center.y, (float) center.z)
                .rotate(rotation)
                .scale((float) shrink)
                .translate((float) -halfSize.x, (float) -halfSize.y, (float) -halfSize.z)
                .scale(level.cellSize);
        level.mesh.draw(transform, projection, rotation);
    }

    /** Chooses the least detailed level that still looks good: one whose cells are one or two pixels wide. */
    private Level chooseLevel(double pixelsPerBlock) {
        for (Level level : levels) {
            if (level.cellSize * pixelsPerBlock >= 1) {
                return level;
            }
        }
        return levels.getLast();
    }

    /**
     * Models beyond the limit are moved closer and made smaller by the same factor, which looks the same. What is
     * further away stays further away, so models still cover each other correctly.
     *
     * @param limit where this starts. Models are never drawn more than a fifth further away than this.
     */
    static double shrinkFactor(double distance, double limit) {
        if (distance <= limit) {
            return 1;
        }
        return limit * (1.2 - 0.2 * limit / distance) / distance;
    }

    @Override
    public void close() {
        levels.forEach(level -> level.mesh.close());
        levels.clear();
    }

    private record Level(int cellSize, LodMesh mesh) {}
}
