package io.github.casjur.distantships.client;

import io.github.casjur.distantships.client.mesh.LodLevel;
import io.github.casjur.distantships.client.render.LodBatch;
import io.github.casjur.distantships.client.render.LodDraw;
import io.github.casjur.distantships.client.render.LodMesh;
import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodQuad;
import java.util.List;
import javax.annotation.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** The body of a model or one of its moving parts, in all levels of detail. Only use it on the render thread. */
final class LodPiece implements AutoCloseable {
    /** A block has to be this many pixels wide to show its texture. */
    static final double MIN_TEXTURED_PIXELS = 3;

    /** Starts with the most detailed one. */
    private final List<Level> levels;
    /** From the point that the piece turns around to its lowest corner. */
    private final Vector3dc start;
    private final double radius;
    /** Has textures. Only made while the model is nearby, because it takes much more memory. */
    @Nullable
    private LodMesh texturedMesh;

    /** @param pivot the point that the piece turns around, in the coordinates of the model */
    LodPiece(LodModel model, List<LodLevel> levels, Vector3dc pivot) {
        this.levels = levels.stream()
                .filter(level -> !level.quads().isEmpty())
                .map(level -> new Level(level.cellSize(), level.quads()))
                .toList();
        start = new Vector3d(model.origin().getX(), model.origin().getY(), model.origin().getZ()).sub(pivot);
        radius = model.center().distance(pivot) + model.radius();
    }

    boolean isEmpty() {
        return levels.isEmpty();
    }

    /** The distance from the point that the piece turns around within which everything is, in blocks. */
    double radius() {
        return radius;
    }

    int quadCount() {
        return levels.getFirst().quads.size();
    }

    boolean hasTexturedMesh() {
        return texturedMesh != null;
    }

    void setTexturedMesh(@Nullable LodMesh mesh) {
        if (texturedMesh != null) {
            texturedMesh.close();
        }
        texturedMesh = mesh;
    }

    /** From the cells of a level to the point that the piece turns around, but turned like it is in the level. */
    Matrix4f cellsToPivot(Level level, Quaternionf rotation) {
        return new Matrix4f()
                .rotate(rotation)
                .translate((float) start.x(), (float) start.y(), (float) start.z())
                .scale(level.cellSize);
    }

    /**
     * Adds the piece to the draws of this frame, or to the batch if it is small.
     *
     * @param pivotToCamera from the point that the piece turns around to the level, measured from the camera, without
     *                      the rotation
     * @param rotation      from the piece to the level
     */
    void draw(Matrix4f modelView, Matrix4f pivotToCamera, Quaternionf rotation, double pixelsPerBlock,
            List<LodDraw> draws, LodBatch batch) {
        boolean isTextured = texturedMesh != null && pixelsPerBlock >= MIN_TEXTURED_PIXELS;
        Level level = isTextured ? levels.getFirst() : chooseLevel(pixelsPerBlock);
        Matrix4f transform = pivotToCamera.mul(cellsToPivot(level, rotation), new Matrix4f());
        if (isTextured) {
            draws.add(new LodDraw(texturedMesh, LodMesh.Kind.TEXTURED, transform.mulLocal(modelView), rotation));
        } else if (level.quads.size() <= LodBatch.MAX_QUADS) {
            batch.add(level.quads, transform, rotation);
        } else {
            draws.add(new LodDraw(level.mesh(), LodMesh.Kind.PLAIN, transform.mulLocal(modelView), rotation));
        }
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

    @Override
    public void close() {
        levels.forEach(Level::close);
        setTexturedMesh(null);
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
