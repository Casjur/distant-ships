package io.github.casjur.distantships.client;

import org.joml.Matrix4f;
import org.joml.Quaternionfc;

/**
 * A mesh to draw in the current frame.
 *
 * @param transform from the coordinates of the mesh to the view of the camera
 * @param rotation  from the mesh to the level
 */
record LodDraw(LodMesh mesh, LodMesh.Kind kind, Matrix4f transform, Quaternionfc rotation) {}
