package io.github.casjur.distantships.client.render;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.casjur.distantships.model.LodQuad;
import java.util.List;
import javax.annotation.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * Puts everything that is small and moves into one mesh, which is made again in every frame. Drawing that is much
 * faster than drawing thousands of small meshes. Only use it on the render thread.
 */
public final class LodBatch {
    /** From about this many quads, drawing a mesh of its own takes less time than moving all its corners. */
    public static final int MAX_QUADS = 64;

    private static final int INITIAL_BYTES = 256 * 1024;

    /** Grows when needed, and is used again in every frame. */
    private final ByteBufferBuilder memory = new ByteBufferBuilder(INITIAL_BYTES);
    @Nullable
    private LodMesh mesh;
    @Nullable
    private BufferBuilder builder;

    /**
     * @param transform from the cells of the model to the level, measured from the camera
     * @param rotation  the rotation in that transform
     */
    public void add(List<LodQuad> quads, Matrix4f transform, Quaternionf rotation) {
        if (builder == null) {
            builder = new BufferBuilder(memory, VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
        }
        LodMesh.addQuads(builder, quads, transform, rotation, true);
    }

    /** Adds the mesh to the draws of this frame, and starts over. */
    public void finish(Matrix4f modelView, List<LodDraw> draws) {
        MeshData data = builder == null ? null : builder.build();
        builder = null;
        if (data == null) {
            return;
        }
        if (mesh == null) {
            mesh = new LodMesh(VertexBuffer.Usage.DYNAMIC);
        }
        mesh.upload(data);
        draws.add(new LodDraw(mesh, LodMesh.Kind.PLAIN, new Matrix4f(modelView), new Quaternionf()));
    }
}
