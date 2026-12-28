package io.github.casjur.distantships.client.render;

import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/**
 * Draws models together with everything else that is far away: the fog of shader packs, and the terrain of other mods.
 * Only use it on the render thread.
 */
public final class LodScene {
    /** Null until it is needed. */
    @Nullable
    private WorldDepth worldDepth;

    /**
     * Whether models get a depth as if they were closer. Shader packs use the depth to add fog, and other mods have
     * terrain with a depth of its own.
     */
    static boolean isDepthSqueezed() {
        return LodTerrain.HAS_VOXY || LodTerrain.HAS_DISTANT_HORIZONS || ShaderPacks.areUsed();
    }

    /**
     * Returns the projection to draw models with in this frame.
     *
     * @param camera the projection of the camera
     */
    public static Matrix4f projection(Matrix4f camera) {
        GameRenderer renderer = Minecraft.getInstance().gameRenderer;
        if (!isDepthSqueezed()) {
            return FarProjection.extend(camera, renderer.getDepthFar(), renderer.getRenderDistance());
        }
        // Most shader packs hide everything beyond the render distance in fog. Distant Horizons does the same with its
        // terrain. Voxy moves the fog and the far plane further away.
        float limit = LodTerrain.HAS_VOXY ? renderer.getDepthFar() * 0.75f : renderer.getRenderDistance() * 0.6f;
        return FarProjection.squeeze(camera, renderer.getDepthFar(), limit);
    }

    /**
     * @param camera     the projection of the camera
     * @param projection the one that {@link #projection} gave for it
     */
    public void draw(List<LodDraw> draws, Matrix4f camera, Matrix4f projection) {
        if (!isDepthSqueezed()) {
            LodMesh.drawAll(draws, projection);
            return;
        }
        if (worldDepth == null) {
            worldDepth = new WorldDepth();
        }
        worldDepth.squeeze(camera, projection, LodTerrain.current());
        LodMesh.drawAll(draws, projection);
        worldDepth.restore();
    }
}
