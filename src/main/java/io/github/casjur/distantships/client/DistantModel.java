package io.github.casjur.distantships.client;

import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodQuad;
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
    private int version;
    /** A block has to be this many pixels wide to show its texture. */
    private static final double MIN_TEXTURED_PIXELS = 3;

    private static final long MILLIS_BEFORE_STILL = 60_000;
    private static final int MAX_COMBINABLE_QUADS = 2000;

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

    /** Goes up when the model changes, moves or is removed. */
    int version() {
        return version + motion.moves();
    }

    boolean isStill(long nowMillis) {
        return motion.millisSinceMove(nowMillis) > MILLIS_BEFORE_STILL;
    }

    /** Whether the model can be part of a larger mesh. There is little to win for models with many quads. */
    boolean isCombinable() {
        return !levels.isEmpty() && levels.getFirst().quads.size() <= MAX_COMBINABLE_QUADS;
    }

    /** The space that the model takes up in the level, while it stands still. */
    AABB bounds() {
        double size = 2 * halfSize.length();
        Vector3d center = motion.center(Long.MAX_VALUE);
        return AABB.ofSize(new Vec3(center.x, center.y, center.z), size, size, size);
    }

    /** From the cells of a level to the middle of the model, but turned like it is in the level. */
    Matrix4f cellsToCenter(Level level, Quaternionf rotation) {
        return new Matrix4f()
                .rotate(rotation)
                .translate((float) -halfSize.x, (float) -halfSize.y, (float) -halfSize.z)
                .scale(level.cellSize);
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
                levels.add(new Level(level.cellSize(), level.quads()));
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
     * @param maxDistance models further away than this are drawn closer and smaller
     * @return null if there is nothing to see
     */
    @Nullable
    LodDraw prepare(Vec3 camera, Matrix4f modelView, Matrix4f projection, Frustum frustum, double maxDistance,
            long nowMillis) {
        if (levels.isEmpty()) {
            return null;
        }

        Vector3d center = motion.center(nowMillis).sub(camera.x, camera.y, camera.z);
        double distance = Math.max(center.length(), 1);
        double pixelsPerBlock = projection.m11() * Minecraft.getInstance().getWindow().getHeight() / 2 / distance;
        double shrink = shrinkFactor(distance, maxDistance);
        center.mul(shrink);
        double radius = halfSize.length() * shrink;
        AABB bounds = AABB.ofSize(camera.add(center.x, center.y, center.z), 2 * radius, 2 * radius, 2 * radius);
        if (!frustum.isVisible(bounds)) {
            return null;
        }

        boolean isTextured = texturedMesh != null && pixelsPerBlock >= MIN_TEXTURED_PIXELS;
        Level level = isTextured ? levels.getFirst() : chooseLevel(pixelsPerBlock);
        Quaternionf rotation = motion.rotation(nowMillis);
        Matrix4f transform = new Matrix4f(modelView)
                .translate((float) center.x, (float) center.y, (float) center.z)
                .scale((float) shrink)
                .mul(cellsToCenter(level, rotation));
        return isTextured
                ? new LodDraw(texturedMesh, LodMesh.Kind.TEXTURED, transform, rotation)
                : new LodDraw(level.mesh(), LodMesh.Kind.PLAIN, transform, rotation);
    }

    /**
     * Makes or removes the mesh with textures, depending on the distance.
     *
     * @param requests is given this model if it needs a mesh with textures
     * @return whether the model should be drawn with textures
     */
    boolean updateTexturedMesh(
            Vec3 camera, double pixelsPerBlockAtOneBlock, long nowMillis, Consumer<DistantModel> requests) {
        if (levels.isEmpty()) {
            return false;
        }
        double distance = Math.max(motion.center(nowMillis).distance(camera.x, camera.y, camera.z), 1);
        double pixelsPerBlock = pixelsPerBlockAtOneBlock / distance;
        if (pixelsPerBlock >= MIN_TEXTURED_PIXELS) {
            if (!isTexturedMeshRequested && levels.getFirst().cellSize == 1) {
                isTexturedMeshRequested = true;
                requests.accept(this);
            }
        } else if (pixelsPerBlock < MIN_TEXTURED_PIXELS / 2) {
            closeTexturedMesh();
        }
        return texturedMesh != null && pixelsPerBlock >= MIN_TEXTURED_PIXELS;
    }

    /** Chooses the least detailed level that still looks good: one whose cells are one or two pixels wide. */
    Level chooseLevel(double pixelsPerBlock) {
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
        levels.forEach(Level::close);
        levels.clear();
        version++;
        closeTexturedMesh();
    }

    private void closeTexturedMesh() {
        if (texturedMesh != null) {
            texturedMesh.close();
            texturedMesh = null;
        }
        isTexturedMeshRequested = false;
    }

    static final class Level {
        private final int cellSize;
        private final List<LodQuad> quads;
        /** Only made when it is needed, because most models are drawn as part of a larger mesh. */
        @Nullable
        private LodMesh mesh;

        private Level(int cellSize, List<LodQuad> quads) {
            this.cellSize = cellSize;
            this.quads = quads;
        }

        List<LodQuad> quads() {
            return quads;
        }

        private LodMesh mesh() {
            if (mesh == null) {
                mesh = new LodMesh(LodMesh.Data.of(quads));
            }
            return mesh;
        }

        private void close() {
            if (mesh != null) {
                mesh.close();
            }
        }
    }
}
