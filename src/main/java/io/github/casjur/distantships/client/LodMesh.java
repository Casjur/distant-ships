package io.github.casjur.distantships.client;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.casjur.distantships.model.LodQuad;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;

/**
 * The mesh of a simplified model on the graphics card. Only use it on the render thread.
 *
 * <p>Meshes are drawn the way Minecraft draws entities. Shader packs replace that part of Minecraft, so they light
 * the models like everything else.
 */
final class LodMesh implements AutoCloseable {
    private static final RenderType RENDER_TYPE =
            RenderType.entitySolid(ResourceLocation.withDefaultNamespace("textures/misc/white.png"));

    /** Minecraft lights entities from these two directions. */
    private static final Vector3f LIGHT_0 = new Vector3f(0.2f, 1, -0.7f).normalize();
    private static final Vector3f LIGHT_1 = new Vector3f(-0.2f, 1, 0.7f).normalize();

    private static final float NO_FOG = 1.0e9f;

    private final VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);

    /** @param quads the outside of the model, with at least one quad */
    LodMesh(List<LodQuad> quads) {
        int bytes = quads.size() * 4 * DefaultVertexFormat.NEW_ENTITY.getVertexSize();
        try (ByteBufferBuilder memory = new ByteBufferBuilder(bytes)) {
            BufferBuilder builder = new BufferBuilder(memory, VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
            quads.forEach(quad -> addQuad(builder, quad));
            MeshData mesh = builder.buildOrThrow();
            buffer.bind();
            buffer.upload(mesh);
            VertexBuffer.unbind();
        }
    }

    private static void addQuad(BufferBuilder builder, LodQuad quad) {
        // Corners must be counter-clockwise when seen from outside, or the quad is invisible.
        if (quad.face().getAxisDirection() == Direction.AxisDirection.POSITIVE) {
            addCorner(builder, quad, 0, 0);
            addCorner(builder, quad, 1, 0);
            addCorner(builder, quad, 1, 1);
            addCorner(builder, quad, 0, 1);
        } else {
            addCorner(builder, quad, 0, 0);
            addCorner(builder, quad, 0, 1);
            addCorner(builder, quad, 1, 1);
            addCorner(builder, quad, 1, 0);
        }
    }

    /** @param u 0 for the start of the width of the quad, 1 for the end */
    private static void addCorner(BufferBuilder builder, LodQuad quad, int u, int v) {
        Direction face = quad.face();
        int outside = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
        int width = u * quad.width();
        int height = v * quad.height();
        switch (face.getAxis()) {
            case X -> builder.addVertex(quad.x() + outside, quad.y() + width, quad.z() + height);
            case Y -> builder.addVertex(quad.x() + height, quad.y() + outside, quad.z() + width);
            case Z -> builder.addVertex(quad.x() + width, quad.y() + height, quad.z() + outside);
        }
        builder.setColor(FastColor.ARGB32.opaque(quad.color()))
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_SKY)
                .setNormal(face.getStepX(), face.getStepY(), face.getStepZ());
    }

    /**
     * Prepares for drawing any number of meshes and draws them.
     *
     * @param draws calls {@link #draw} for each mesh
     */
    static void drawAll(Runnable draws) {
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        // This fog hides everything beyond the render distance, which is where the models are.
        RenderSystem.setShaderFogStart(NO_FOG);
        RenderSystem.setShaderFogEnd(NO_FOG);
        RENDER_TYPE.setupRenderState();

        draws.run();

        VertexBuffer.unbind();
        RENDER_TYPE.clearRenderState();
        RenderSystem.setShaderFogStart(fogStart);
        RenderSystem.setShaderFogEnd(fogEnd);
        if (Minecraft.getInstance().level.effects().constantAmbientLight()) {
            Lighting.setupNetherLevel();
        } else {
            Lighting.setupLevel();
        }
    }

    /**
     * Draws the model. Only call this within {@link #drawAll}.
     *
     * @param transform from the cells of the model to the view of the camera
     * @param rotation  from the model to the level
     */
    void draw(Matrix4f transform, Matrix4f projection, Quaternionfc rotation) {
        // Minecraft's shader does not rotate the sides of the model, so rotate the light the other way instead.
        Quaternionf toModel = rotation.conjugate(new Quaternionf());
        RenderSystem.setShaderLights(
                toModel.transform(LIGHT_0, new Vector3f()), toModel.transform(LIGHT_1, new Vector3f()));
        buffer.bind();
        buffer.drawWithShader(transform, projection, RenderSystem.getShader());
    }

    @Override
    public void close() {
        buffer.close();
    }
}
