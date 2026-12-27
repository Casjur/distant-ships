package io.github.casjur.distantships.client;

import javax.annotation.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionfc;

/**
 * A mesh to draw in the current frame.
 *
 * @param transform from the coordinates of the mesh to the view of the camera
 * @param rotation  from the mesh to the level
 * @param ranges    the part of the mesh to draw, or null for all of it
 */
record LodDraw(LodMesh mesh, LodMesh.Kind kind, Matrix4f transform, Quaternionfc rotation,
        @Nullable LodMesh.Ranges ranges) {
    LodDraw(LodMesh mesh, LodMesh.Kind kind, Matrix4f transform, Quaternionfc rotation) {
        this(mesh, kind, transform, rotation, null);
    }
}
