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
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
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
    /** What a mesh looks like. Meshes of the same kind are drawn together. */
    enum Kind {
        /** Single-coloured cells. */
        PLAIN(RenderType.entitySolid(ResourceLocation.withDefaultNamespace("textures/misc/white.png"))),
        /** The textures of blocks. */
        TEXTURED(RenderType.entityCutout(TextureAtlas.LOCATION_BLOCKS));

        private final RenderType renderType;

        Kind(RenderType renderType) {
            this.renderType = renderType;
        }
    }

    /** Minecraft lights entities from two directions. These make the sides as bright as those of normal blocks. */
    private static final Vector3f LIGHT_0 = new Vector3f(1 / 3f, 1 / 2f, -2 / 3f);
    private static final Vector3f LIGHT_1 = new Vector3f(-1 / 3f, 1 / 2f, 2 / 3f);

    private static final float NO_FOG = 1.0e9f;

    private final VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);

    /** Makes a mesh on the graphics card, and frees the data. */
    LodMesh(Data data) {
        try (data) {
            buffer.bind();
            buffer.upload(data.mesh);
            VertexBuffer.unbind();
        }
    }

    /** The contents of a mesh, which can be made on any thread. Must be closed. */
    record Data(ByteBufferBuilder memory, MeshData mesh) implements AutoCloseable {
        private static final int INITIAL_BYTES = 64 * 1024;

        /** @return null if there is nothing to draw */
        @Nullable
        static Data of(Consumer<BufferBuilder> contents) {
            ByteBufferBuilder memory = new ByteBufferBuilder(INITIAL_BYTES);
            try {
                BufferBuilder builder =
                        new BufferBuilder(memory, VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
                contents.accept(builder);
                MeshData mesh = builder.build();
                if (mesh != null) {
                    return new Data(memory, mesh);
                }
            } catch (RuntimeException e) {
                memory.close();
                throw e;
            }
            memory.close();
            return null;
        }

        @Nullable
        static Data of(List<LodQuad> quads) {
            return of(builder -> quads.forEach(quad -> addQuad(builder, quad)));
        }

        @Override
        public void close() {
            // Uploading also closes the mesh, and doing it twice is harmless.
            mesh.close();
            memory.close();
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
                .setLight(LightTexture.pack(quad.blockLight(), quad.skyLight()))
                .setNormal(face.getStepX(), face.getStepY(), face.getStepZ());
    }

    static void drawAll(List<LodDraw> draws, Matrix4f projection) {
        for (Kind kind : Kind.values()) {
            List<LodDraw> ofKind = draws.stream().filter(draw -> draw.kind() == kind).toList();
            if (!ofKind.isEmpty()) {
                drawKind(kind, ofKind, projection);
            }
        }
    }

    private static void drawKind(Kind kind, List<LodDraw> draws, Matrix4f projection) {
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        // This fog hides everything beyond the render distance, which is where the models are.
        RenderSystem.setShaderFogStart(NO_FOG);
        RenderSystem.setShaderFogEnd(NO_FOG);
        kind.renderType.setupRenderState();
        if (kind == Kind.TEXTURED) {
            // Entities use the full textures, which flicker when they are far away.
            Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).setFilter(false, true);
        }

        draws.forEach(draw -> draw.mesh().draw(draw.transform(), projection, draw.rotation()));

        VertexBuffer.unbind();
        kind.renderType.clearRenderState();
        RenderSystem.setShaderFogStart(fogStart);
        RenderSystem.setShaderFogEnd(fogEnd);
        if (Minecraft.getInstance().level.effects().constantAmbientLight()) {
            Lighting.setupNetherLevel();
        } else {
            Lighting.setupLevel();
        }
    }

    private void draw(Matrix4f transform, Matrix4f projection, Quaternionfc rotation) {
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
