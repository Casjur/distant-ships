package io.github.casjur.distantships.client.render;

import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/**
 * Makes it possible to draw beyond the far plane of the camera, where Minecraft cuts everything off.
 *
 * <p>What is further away still gets a larger depth, whatever the distance. Compared to what Minecraft draws itself,
 * the depth is exactly right at the render distance. Closer by, it is a bit too large, as if it were up to a quarter
 * further away.
 */
public final class FarProjection {
    /** Beyond this many blocks, nothing is visible. */
    private static final float FAR = 100_000;

    private FarProjection() {}

    /**
     * @param projection     of the camera. It can include the movement of the view while walking.
     * @param depthFar       the far plane of that projection
     * @param renderDistance in blocks
     */
    public static Matrix4f extend(Matrix4f projection, float depthFar, float renderDistance) {
        float near = GameRenderer.PROJECTION_Z_NEAR;
        // With this near plane, both projections give the same depth at the render distance.
        float newNear = near * (1 - renderDistance / depthFar);
        // The depth before the division by the distance is a * distance - b.
        float a = (depthFar + near) / (depthFar - near);
        float b = 2 * depthFar * near / (depthFar - near);
        float newA = (FAR + newNear) / (FAR - newNear);
        float newB = 2 * FAR * newNear / (FAR - newNear);
        return new Matrix4f()
                .m22(newB / b)
                .m32(newA - a * newB / b)
                .mul(projection);
    }

    /**
     * Gives everything a depth as if it were closer than some distance, but still in the right order. Something nearby
     * seems almost as far away as it is, and something at that distance half as far. On the screen, everything stays in
     * the same place.
     *
     * @param projection of the camera
     * @param depthFar   the far plane of that projection
     * @param limit      that distance, in blocks. Not more than the far plane.
     */
    public static Matrix4f squeeze(Matrix4f projection, float depthFar, float limit) {
        float near = GameRenderer.PROJECTION_Z_NEAR;
        // The depth is a - b / distance. This makes it a - b / distance - b / limit.
        float b = 2 * depthFar * near / (depthFar - near);
        return new Matrix4f().m32(-b / limit).mul(projection);
    }

    /**
     * How much closer and smaller to draw a model, so it is just in front of the same thing drawn by Minecraft. The
     * model gets a depth that is too large within the render distance, and this makes up for that.
     *
     * @param depth how far the nearest point of the model is in the direction that the camera looks in. Towards the
     *              sides of the screen, that is less than the distance.
     */
    static double shrinkToCover(double depth, double renderDistance) {
        return 0.97 * 3 / (4 - Mth.clamp(depth / renderDistance, 0, 1));
    }
}
