package io.github.casjur.distantships.client;

import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodQuad;
import io.github.casjur.distantships.network.LodPose;
import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/** A sub-level that the server told this client about. Only use it on the render thread. */
final class DistantModel implements AutoCloseable {
    private final UUID subLevelId;
    private final LodMotion motion;
    /** The number of models that were received, to recognise ones that are finished too late. */
    private int modelRequests;
    @Nullable
    private LodMesh mesh;
    private Vector3d halfSize = new Vector3d();
    private int cellSize;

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
    void finishModel(int request, LodModel model, List<LodQuad> quads) {
        if (request != modelRequests) {
            return;
        }
        close();
        mesh = quads.isEmpty() ? null : new LodMesh(quads);
        cellSize = model.cellSize();
        halfSize = new Vector3d(model.sizeX(), model.sizeY(), model.sizeZ()).mul(cellSize / 2.0);
    }

    void draw(Vec3 camera, Matrix4f modelView, Matrix4f projection, Frustum frustum, float farPlane, float brightness,
            long nowMillis) {
        if (mesh == null) {
            return;
        }

        Vector3d center = motion.center(nowMillis).sub(camera.x, camera.y, camera.z);
        double shrink = shrinkFactor(center.length(), farPlane);
        center.mul(shrink);
        double radius = halfSize.length() * shrink;
        AABB bounds = AABB.ofSize(camera.add(center.x, center.y, center.z), 2 * radius, 2 * radius, 2 * radius);
        if (!frustum.isVisible(bounds)) {
            return;
        }

        Matrix4f transform = new Matrix4f(modelView)
                .translate((float) center.x, (float) center.y, (float) center.z)
                .rotate(motion.rotation(nowMillis))
                .scale((float) shrink)
                .translate((float) -halfSize.x, (float) -halfSize.y, (float) -halfSize.z)
                .scale(cellSize);
        mesh.draw(transform, projection, brightness);
    }

    /**
     * Minecraft cannot draw beyond the far plane. Models further away than half of that are moved closer and made
     * smaller by the same factor, which looks the same. What is further away stays further away, so models still
     * cover each other correctly.
     */
    static double shrinkFactor(double distance, double farPlane) {
        double limit = farPlane / 2;
        if (distance <= limit) {
            return 1;
        }
        double shownDistance = limit + (farPlane * 0.9 - limit) * (1 - limit / distance);
        return shownDistance / distance;
    }

    @Override
    public void close() {
        if (mesh != null) {
            mesh.close();
            mesh = null;
        }
    }
}
