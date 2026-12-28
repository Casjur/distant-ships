package io.github.casjur.distantships.client.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;

/**
 * Lets the world and the models cover each other correctly while the models are drawn with a squeezed depth, see
 * {@link FarProjection#squeeze}. Only use it on the render thread.
 *
 * <p>{@link #squeeze} gives everything that is already drawn the depth that it would have with the projection of the
 * models, and adds the terrain of mods like Voxy. After drawing the models, {@link #restore} gives everything except
 * the models its own depth back, because shader packs need that.
 */
final class WorldDepth {
    private static final String VERTEX_SHADER = """
            #version 150 core
            void main() {
                // One triangle that covers the whole screen.
                gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);
            }
            """;

    private static final String COPY_SHADER = """
            #version 150 core
            uniform sampler2D world;
            void main() {
                gl_FragDepth = texelFetch(world, ivec2(gl_FragCoord.xy), 0).r;
            }
            """;

    private static final String SQUEEZED_DEPTH = """
            #version 150 core
            uniform sampler2D world;
            uniform sampler2D terrain;
            uniform sampler2D drawn;
            uniform vec2 size;
            uniform mat4 worldToSqueezed;
            uniform mat4 terrainToSqueezed;
            uniform bool hasTerrain;
            uniform bool isTerrainReversed;
            uniform bool isTerrainZeroToOne;

            float squeeze(mat4 toSqueezed, float depth) {
                vec4 position = toSqueezed * vec4(gl_FragCoord.xy / size * 2.0 - 1.0, depth, 1.0);
                return clamp(position.z / position.w * 0.5 + 0.5, 0.0, 1.0);
            }

            float squeezedDepth(float worldDepth) {
                // The sky has no distance, so it stays behind everything.
                float result = worldDepth >= 1.0 ? 1.0 : squeeze(worldToSqueezed, worldDepth * 2.0 - 1.0);
                if (hasTerrain) {
                    ivec2 pixel = ivec2(gl_FragCoord.xy / size * vec2(textureSize(terrain, 0)));
                    float depth = texelFetch(terrain, pixel, 0).r;
                    if (isTerrainReversed ? depth > 0.0 : depth < 1.0) {
                        depth = isTerrainZeroToOne ? depth : depth * 2.0 - 1.0;
                        result = min(result, squeeze(terrainToSqueezed, depth));
                    }
                }
                return result;
            }
            """;

    private static final String SQUEEZE_SHADER = SQUEEZED_DEPTH + """
            void main() {
                gl_FragDepth = squeezedDepth(texelFetch(world, ivec2(gl_FragCoord.xy), 0).r);
            }
            """;

    private static final String RESTORE_SHADER = SQUEEZED_DEPTH + """
            // The depth is rounded to 24 bits when it is stored.
            const float ROUNDING = 2.0e-7;

            void main() {
                float worldDepth = texelFetch(world, ivec2(gl_FragCoord.xy), 0).r;
                if (texelFetch(drawn, ivec2(gl_FragCoord.xy), 0).r < squeezedDepth(worldDepth) - ROUNDING) {
                    discard; // Here is a model.
                }
                gl_FragDepth = worldDepth;
            }
            """;

    private static final int WORLD_UNIT = 0;
    private static final int TERRAIN_UNIT = 1;
    private static final int DRAWN_UNIT = 2;
    private static final int UNITS = 3;

    private final int copyProgram = createProgram(COPY_SHADER);
    private final int squeezeProgram = createProgram(SQUEEZE_SHADER);
    private final int restoreProgram = createProgram(RESTORE_SHADER);
    private final int vertexArray = GlStateManager._glGenVertexArrays();
    private final int mainFramebuffer = GlStateManager.glGenFramebuffers();
    private final DepthCopy world = new DepthCopy();
    private final DepthCopy drawn = new DepthCopy();

    // These are only about the current frame.
    private Matrix4f worldToSqueezed = new Matrix4f();
    private Matrix4f terrainToSqueezed = new Matrix4f();
    @Nullable
    private LodTerrain terrain;

    /**
     * @param projection of the camera
     * @param squeezed   that the models are drawn with
     */
    void squeeze(Matrix4f projection, Matrix4f squeezed, @Nullable LodTerrain lodTerrain) {
        terrain = lodTerrain;
        worldToSqueezed = between(projection, squeezed);
        if (terrain != null) {
            terrainToSqueezed = between(new Matrix4f(terrain.projection()), squeezed);
        }
        withState(() -> {
            RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
            copyDepth(main, world);
            drawToMain(main, squeezeProgram);
        });
    }

    /** Call this after drawing the models. */
    void restore() {
        withState(() -> {
            RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
            copyDepth(main, drawn);
            drawToMain(main, restoreProgram);
        });
        terrain = null;
    }

    /** Uses doubles, because depths of far away things are almost the same. */
    private static Matrix4f between(Matrix4f from, Matrix4f to) {
        return new Matrix4f(new Matrix4d(to).mul(new Matrix4d(from).invert()));
    }

    private void copyDepth(RenderTarget main, DepthCopy copy) {
        copy.bind(main.width, main.height);
        bindTexture(WORLD_UNIT, main.getDepthTextureId());
        drawScreen(copyProgram);
    }

    private void drawToMain(RenderTarget main, int program) {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, mainFramebuffer);
        attachDepth(main.getDepthTextureId());
        bindTexture(WORLD_UNIT, world.texture);
        bindTexture(TERRAIN_UNIT, terrain == null ? 0 : terrain.texture());
        bindTexture(DRAWN_UNIT, drawn.texture);
        GlStateManager._glUseProgram(program);
        GL20C.glUniform2f(GL20C.glGetUniformLocation(program, "size"), main.width, main.height);
        setMatrix(program, "worldToSqueezed", worldToSqueezed);
        setMatrix(program, "terrainToSqueezed", terrainToSqueezed);
        setBoolean(program, "hasTerrain", terrain != null);
        setBoolean(program, "isTerrainReversed", terrain != null && terrain.isReversed());
        setBoolean(program, "isTerrainZeroToOne", terrain != null && terrain.isZeroToOne());
        drawScreen(program);
    }

    private static void drawScreen(int program) {
        GlStateManager._glUseProgram(program);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
    }

    private static void setMatrix(int program, String name, Matrix4f matrix) {
        GL20C.glUniformMatrix4fv(GL20C.glGetUniformLocation(program, name), false, matrix.get(new float[16]));
    }

    private static void setBoolean(int program, String name, boolean value) {
        GL20C.glUniform1i(GL20C.glGetUniformLocation(program, name), value ? 1 : 0);
    }

    private static void bindTexture(int unit, int texture) {
        RenderSystem.activeTexture(GL13C.GL_TEXTURE0 + unit);
        RenderSystem.bindTexture(texture);
    }

    /** Runs something that only changes a depth buffer, and leaves everything else in OpenGL as it was. */
    private void withState(Runnable draw) {
        int drawFramebuffer = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        int readFramebuffer = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
        int program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
        int activeTexture = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        int depthFunction = GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC);
        boolean hasDepthTest = GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST);
        boolean hasDepthMask = GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK);
        boolean hasCull = GL11C.glIsEnabled(GL11C.GL_CULL_FACE);
        int[] viewport = new int[4];
        GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, viewport);
        int[] textures = new int[UNITS];
        int[] samplers = new int[UNITS];
        for (int unit = 0; unit < UNITS; unit++) {
            RenderSystem.activeTexture(GL13C.GL_TEXTURE0 + unit);
            textures[unit] = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            samplers[unit] = GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING);
            GL33C.glBindSampler(unit, 0);
        }

        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        GlStateManager._viewport(0, 0, main.width, main.height);
        GlStateManager._enableDepthTest();
        GlStateManager._depthFunc(GL11C.GL_ALWAYS);
        GlStateManager._depthMask(true);
        GlStateManager._disableCull();
        GlStateManager._glBindVertexArray(vertexArray);
        try {
            draw.run();
        } finally {
            // Also makes Minecraft forget which vertex array it used last.
            VertexBuffer.unbind();
            for (int unit = 0; unit < UNITS; unit++) {
                bindTexture(unit, textures[unit]);
                GL33C.glBindSampler(unit, samplers[unit]);
            }
            RenderSystem.activeTexture(activeTexture);
            if (hasCull) {
                GlStateManager._enableCull();
            }
            GlStateManager._depthMask(hasDepthMask);
            GlStateManager._depthFunc(depthFunction);
            if (!hasDepthTest) {
                GlStateManager._disableDepthTest();
            }
            GlStateManager._viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            GlStateManager._glUseProgram(program);
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFramebuffer);
        }
    }

    /** Makes the current framebuffer write its depth to a texture, and nothing else. */
    private static void attachDepth(int texture) {
        GlStateManager._glFramebufferTexture2D(
                GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, texture, 0);
        GL11C.glDrawBuffer(GL11C.GL_NONE);
        GL11C.glReadBuffer(GL11C.GL_NONE);
    }

    private static int createProgram(String fragmentShader) {
        int program = GL20C.glCreateProgram();
        int[] shaders = {
            compile(GL20C.GL_VERTEX_SHADER, VERTEX_SHADER), compile(GL20C.GL_FRAGMENT_SHADER, fragmentShader)
        };
        for (int shader : shaders) {
            GL20C.glAttachShader(program, shader);
        }
        GL20C.glLinkProgram(program);
        if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("Could not link a shader: " + GL20C.glGetProgramInfoLog(program));
        }
        for (int shader : shaders) {
            GL20C.glDeleteShader(shader);
        }

        int previous = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
        GlStateManager._glUseProgram(program);
        GL20C.glUniform1i(GL20C.glGetUniformLocation(program, "world"), WORLD_UNIT);
        GL20C.glUniform1i(GL20C.glGetUniformLocation(program, "terrain"), TERRAIN_UNIT);
        GL20C.glUniform1i(GL20C.glGetUniformLocation(program, "drawn"), DRAWN_UNIT);
        GlStateManager._glUseProgram(previous);
        return program;
    }

    private static int compile(int type, String source) {
        int shader = GL20C.glCreateShader(type);
        GL20C.glShaderSource(shader, source);
        GL20C.glCompileShader(shader);
        if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) {
            throw new IllegalStateException("Could not compile a shader: " + GL20C.glGetShaderInfoLog(shader));
        }
        return shader;
    }

    /** A texture for the depth of the whole screen. */
    private static final class DepthCopy {
        private final int framebuffer = GlStateManager.glGenFramebuffers();
        private final int texture = GlStateManager._genTexture();
        private int width;
        private int height;

        /** Makes everything that is drawn go here. */
        private void bind(int newWidth, int newHeight) {
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            if (width == newWidth && height == newHeight) {
                return;
            }
            width = newWidth;
            height = newHeight;
            bindTexture(WORLD_UNIT, texture);
            GlStateManager._texImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_DEPTH_COMPONENT32F, width, height, 0,
                    GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, null);
            GlStateManager._texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
            GlStateManager._texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
            GlStateManager._texParameter(GL11C.GL_TEXTURE_2D, GL14C.GL_TEXTURE_COMPARE_MODE, GL11C.GL_NONE);
            attachDepth(texture);
        }
    }
}
