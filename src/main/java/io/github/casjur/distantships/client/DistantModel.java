package io.github.casjur.distantships.client;

import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.network.LodPose;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import javax.annotation.Nullable;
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
    /** A block has to be this many pixels wide to show its texture. */
    private static final double MIN_TEXTURED_PIXELS = 3;

    /** Starts with the most detailed one. Empty until the model is ready. */
    private final List<Level> levels = new ArrayList<>();
    /** Has textures. Only made while the model is nearby, because it takes much more memory. */
    @Nullable
    private LodMesh texturedMesh;
    private boolean isTexturedMeshRequested;
    /** The model as it was received. Unpacked, it can take a hundred times more memory. */
    private byte[] encodedModel;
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

    /** Remembers a new model, which replaces the current one when it is finished. */
    int startModel(byte[] newModel) {
        encodedModel = newModel;
        return ++modelRequests;
    }

    int currentRequest() {
        return modelRequests;
    }

    byte[] encodedModel() {
        return encodedModel;
    }

    /** Sets the model, unless a newer one was received in the meantime. */
    void finishModel(int request, LodModel model, List<LodLevel> newLevels) {
        if (request != modelRequests) {
            return;
        }
        close();
        for (LodLevel level : newLevels) {
            if (!level.quads().isEmpty()) {
                levels.add(new Level(level.cellSize(), new LodMesh(LodMesh.Data.of(level.quads()))));
            }
        }
        halfSize = new Vector3d(model.sizeX(), model.sizeY(), model.sizeZ()).mul(model.cellSize() / 2.0);
    }

    /** Sets the mesh with textures, unless it is not needed any more. */
    void finishTexturedMesh(int request, @Nullable LodMesh.Data data) {
        if (data == null) {
            return;
        }
        if (request == modelRequests && isTexturedMeshRequested && texturedMesh == null) {
            texturedMesh = new LodMesh(data);
        } else {
            data.close();
        }
    }

    /**
     * Decides what to draw in this frame.
     *
     * @param maxDistance          models further away than this are drawn closer and smaller
     * @param texturedMeshRequests is given this model if it needs a mesh with textures
     * @return null if there is nothing to see
     */
    @Nullable
    LodDraw prepare(Vec3 camera, Matrix4f modelView, Matrix4f projection, Frustum frustum, double maxDistance,
            long nowMillis, Consumer<DistantModel> texturedMeshRequests) {
        if (levels.isEmpty()) {
            return null;
        }

        Vector3d center = motion.center(nowMillis).sub(camera.x, camera.y, camera.z);
        double distance = Math.max(center.length(), 1);
        double pixelsPerBlock = projection.m11() * Minecraft.getInstance().getWindow().getHeight() / 2 / distance;
        updateTexturedMesh(pixelsPerBlock, texturedMeshRequests);

        double shrink = shrinkFactor(distance, maxDistance);
        center.mul(shrink);
        double radius = halfSize.length() * shrink;
        AABB bounds = AABB.ofSize(camera.add(center.x, center.y, center.z), 2 * radius, 2 * radius, 2 * radius);
        if (!frustum.isVisible(bounds)) {
            return null;
        }

        boolean isTextured = texturedMesh != null && pixelsPerBlock >= MIN_TEXTURED_PIXELS;
        Level level = isTextured ? new Level(1, texturedMesh) : chooseLevel(pixelsPerBlock);
        Quaternionf rotation = motion.rotation(nowMillis);
        Matrix4f transform = new Matrix4f(modelView)
                .translate((float) center.x, (float) center.y, (float) center.z)
                .rotate(rotation)
                .scale((float) shrink)
                .translate((float) -halfSize.x, (float) -halfSize.y, (float) -halfSize.z)
                .scale(level.cellSize);
        return new LodDraw(level.mesh, isTextured ? LodMesh.Kind.TEXTURED : LodMesh.Kind.PLAIN, transform, rotation);
    }

    private void updateTexturedMesh(double pixelsPerBlock, Consumer<DistantModel> requests) {
        if (pixelsPerBlock >= MIN_TEXTURED_PIXELS) {
            if (!isTexturedMeshRequested && levels.getFirst().cellSize == 1) {
                isTexturedMeshRequested = true;
                requests.accept(this);
            }
        } else if (pixelsPerBlock < MIN_TEXTURED_PIXELS / 2) {
            closeTexturedMesh();
        }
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
        closeTexturedMesh();
    }

    private void closeTexturedMesh() {
        if (texturedMesh != null) {
            texturedMesh.close();
            texturedMesh = null;
        }
        isTexturedMeshRequested = false;
    }

    private record Level(int cellSize, LodMesh mesh) {}
}
