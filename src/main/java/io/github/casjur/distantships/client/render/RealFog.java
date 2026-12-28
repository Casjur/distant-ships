package io.github.casjur.distantships.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

/**
 * The fog that hides real sub-levels near the render distance. Models do not have it, so a sub-level would seem to
 * disappear when it comes closer. Where the fog is, models are therefore drawn just in front of the real ones.
 *
 * @param start          distance in blocks from which the fog is visible
 * @param nearest        within this distance, the real sub-level is always better than its model
 * @param renderDistance in blocks
 * @param isDepthExact   whether models have exactly the same depth as the real thing at the same place
 */
public record RealFog(double start, double nearest, double renderDistance, boolean isDepthExact) {
    /** Small, but enough to be in front of the real blocks from all sides. */
    private static final double CLOSER = 0.97;

    public static RealFog current() {
        double renderDistance = Minecraft.getInstance().gameRenderer.getRenderDistance();
        if (LodTerrain.HAS_VOXY) {
            return new RealFog(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, renderDistance, true);
        }
        if (ShaderPacks.areUsed() || LodTerrain.HAS_DISTANT_HORIZONS) {
            // Every shader pack has its own fog. That of Photon is clearly visible at three quarters.
            // Distant Horizons also hides the real blocks there, behind its own terrain.
            return new RealFog(0.65 * renderDistance, 0.5 * renderDistance, renderDistance, true);
        }
        // The same as in Minecraft's FogRenderer.
        return new RealFog(
                renderDistance - Mth.clamp(renderDistance / 10, 4, 64), 0.7 * renderDistance, renderDistance, false);
    }

    public boolean hides(double distance, double radius) {
        return distance + radius > start && distance - radius > nearest;
    }

    /**
     * How much closer and smaller to draw a model, so it is just in front of the real sub-level.
     *
     * @param depth how far the nearest point of the model is in the direction that the camera looks in
     */
    public double shrinkToCover(double depth) {
        return isDepthExact ? CLOSER : FarProjection.shrinkToCover(depth, renderDistance);
    }
}
