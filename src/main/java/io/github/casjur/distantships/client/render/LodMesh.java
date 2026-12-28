package io.github.casjur.distantships.client.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.casjur.distantships.model.LodQuad;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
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
public final class LodMesh implements AutoCloseable {
    /** What a mesh looks like. Meshes of the same kind are drawn together. */
    public enum Kind {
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

    private final PartialVertexBuffer buffer;

    /** Makes a mesh on the graphics card, and frees the data. */
    public LodMesh(Data data) {
        this(VertexBuffer.Usage.STATIC);
        try (data) {
            upload(data.mesh);
        }
    }

    /** Makes an empty mesh. */
    LodMesh(VertexBuffer.Usage usage) {
        buffer = new PartialVertexBuffer(usage);
    }

    /** Replaces the contents, and closes them. */
    void upload(MeshData contents) {
        buffer.bind();
        buffer.upload(contents);
        VertexBuffer.unbind();
    }

    /** The contents of a mesh, which can be made on any thread. Must be closed. */
    public record Data(ByteBufferBuilder memory, MeshData mesh) implements AutoCloseable {
        private static final int INITIAL_BYTES = 64 * 1024;

        /** @return null if there is nothing to draw */
        @Nullable
        public static Data of(Consumer<BufferBuilder> contents) {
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
        public static Data of(List<LodQuad> quads) {
            return of(builder -> addQuads(builder, quads, new Matrix4f(), new Quaternionf(), false));
        }

        @Override
        public void close() {
            // Uploading also closes the mesh, and doing it twice is harmless.
            mesh.close();
            memory.close();
        }
    }

    /**
     * @param transform      from the cells of the model to the coordinates of the mesh
     * @param rotation       the rotation in that transform
     * @param isCameraAtZero whether the camera is at 0, 0, 0 of the mesh, so what faces away from it can be left out
     */
    public static void addQuads(BufferBuilder builder, List<LodQuad> quads, Matrix4f transform, Quaternionfc rotation,
            boolean isCameraAtZero) {
        Vector3f[] normals = new Vector3f[Direction.values().length];
        for (Direction face : Direction.values()) {
            normals[face.ordinal()] = rotation.transform(face.step());
        }
        Vector3f corner = new Vector3f();
        for (LodQuad quad : quads) {
            Vector3f normal = normals[quad.face().ordinal()];
            if (!isCameraAtZero || normal.dot(corner(quad, 0, 0, transform, corner)) < 0) {
                addQuad(builder, quad, transform, normal, corner);
            }
        }
    }

    private static void addQuad(
            BufferBuilder builder, LodQuad quad, Matrix4f transform, Vector3f normal, Vector3f corner) {
        // Corners must be counter-clockwise when seen from outside, or the quad is invisible.
        boolean isPositive = quad.face().getAxisDirection() == Direction.AxisDirection.POSITIVE;
        for (int i = 0; i < 4; i++) {
            int first = i == 1 || i == 2 ? 1 : 0;
            int second = i >= 2 ? 1 : 0;
            int u = isPositive ? first : second;
            int v = isPositive ? second : first;
            corner(quad, u, v, transform, corner);
            builder.addVertex(corner.x, corner.y, corner.z, FastColor.ARGB32.opaque(quad.color()), u, v,
                    OverlayTexture.NO_OVERLAY, LightTexture.pack(quad.blockLight(), quad.skyLight()),
                    normal.x, normal.y, normal.z);
        }
    }

    /**
     * Returns a corner of a quad in the coordinates of the mesh.
     *
     * @param u 0 for the start of the width of the quad, 1 for the end
     */
    private static Vector3f corner(LodQuad quad, int u, int v, Matrix4f transform, Vector3f result) {
        Direction face = quad.face();
        int outside = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
        int width = u * quad.width();
        int height = v * quad.height();
        switch (face.getAxis()) {
            case X -> result.set(quad.x() + outside, quad.y() + width, quad.z() + height);
            case Y -> result.set(quad.x() + height, quad.y() + outside, quad.z() + width);
            case Z -> result.set(quad.x() + width, quad.y() + height, quad.z() + outside);
        }
        return transform.transformPosition(result);
    }

    public static void drawAll(List<LodDraw> draws, Matrix4f projection) {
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

        ShaderInstance shader = RenderSystem.getShader();
        if (ShaderPacks.areUsed()) {
            // Iris calculates more from the values of each mesh, so everything has to be set again.
            for (LodDraw draw : draws) {
                rotateLights(draw);
                draw.mesh().bind(draw);
                draw.mesh().buffer.drawWithShader(draw.transform(), projection, shader);
            }
        } else {
            drawWithSharedShader(draws, projection, shader);
        }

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

    /** Only changes what is different for each mesh, because setting up a shader takes longer than drawing a mesh. */
    private static void drawWithSharedShader(List<LodDraw> draws, Matrix4f projection, ShaderInstance shader) {
        shader.setDefaultUniforms(
                VertexFormat.Mode.QUADS, draws.getFirst().transform(), projection, Minecraft.getInstance().getWindow());
        shader.apply();
        for (LodDraw draw : draws) {
            rotateLights(draw);
            RenderSystem.setupShaderLights(shader);
            upload(shader.LIGHT0_DIRECTION);
            upload(shader.LIGHT1_DIRECTION);
            if (shader.MODEL_VIEW_MATRIX != null) {
                shader.MODEL_VIEW_MATRIX.set(draw.transform());
                shader.MODEL_VIEW_MATRIX.upload();
            }
            draw.mesh().bind(draw);
            draw.mesh().buffer.draw();
        }
        shader.clear();
    }

    private static void upload(@Nullable Uniform uniform) {
        if (uniform != null) {
            uniform.upload();
        }
    }

    /** Minecraft's shader does not rotate the sides of the model, so rotate the light the other way instead. */
    private static void rotateLights(LodDraw draw) {
        Quaternionf toModel = draw.rotation().conjugate(new Quaternionf());
        RenderSystem.setShaderLights(
                toModel.transform(LIGHT_0, new Vector3f()), toModel.transform(LIGHT_1, new Vector3f()));
    }

    private void bind(LodDraw draw) {
        buffer.bind();
        buffer.ranges = draw.ranges();
    }

    @Override
    public void close() {
        buffer.close();
    }

    /** The quads of a mesh to draw. */
    public static final class Ranges {
        private final IntArrayList starts = new IntArrayList();
        private final IntArrayList counts = new IntArrayList();

        public void add(int firstQuad, int count) {
            int last = starts.size() - 1;
            if (last >= 0 && starts.getInt(last) + counts.getInt(last) == firstQuad) {
                counts.set(last, counts.getInt(last) + count);
            } else {
                starts.add(firstQuad);
                counts.add(count);
            }
        }

        public boolean isEmpty() {
            return starts.isEmpty();
        }
    }

    /** A vertex buffer that can draw only some of its quads. */
    private static final class PartialVertexBuffer extends VertexBuffer {
        private static final int INDICES_PER_QUAD = 6;

        @Nullable
        private Ranges ranges;

        private PartialVertexBuffer(Usage usage) {
            super(usage);
        }

        @Override
        public void draw() {
            if (ranges == null) {
                super.draw();
                return;
            }
            VertexFormat.IndexType indexType = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS).type();
            for (int i = 0; i < ranges.starts.size(); i++) {
                GlStateManager._drawElements(
                        VertexFormat.Mode.QUADS.asGLMode, ranges.counts.getInt(i) * INDICES_PER_QUAD,
                        indexType.asGLType, (long) ranges.starts.getInt(i) * INDICES_PER_QUAD * indexType.bytes);
            }
        }
    }
}
