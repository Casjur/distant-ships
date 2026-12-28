package io.github.casjur.distantships.client.render;

import io.github.casjur.distantships.DistantShips;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Matrix4f;
import org.joml.Vector4f;

@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class FarProjectionTests {
    private static final float RENDER_DISTANCE = 320;
    private static final float DEPTH_FAR = 4 * RENDER_DISTANCE;
    /** Turned a bit, like the view of a player who walks. */
    private static final Matrix4f NORMAL =
            new Matrix4f().perspective(1.2f, 1.8f, 0.05f, DEPTH_FAR).rotateZ(0.02f).translate(0.05f, 0.05f, 0);
    private static final Matrix4f FAR = FarProjection.extend(NORMAL, DEPTH_FAR, RENDER_DISTANCE);

    @GameTest(template = "empty")
    public static void furtherAwayIsAlwaysDeeper(GameTestHelper helper) {
        for (float distance = 10; distance < 10_000; distance *= 1.1f) {
            helper.assertTrue(depth(FAR, distance) < depth(FAR, distance * 1.1f), "Wrong order at " + distance);
            helper.assertTrue(depth(FAR, distance) < 1, "Cut off at " + distance);
        }
        helper.succeed();
    }

    /** A model must not cover something in front of it that Minecraft draws, or the other way around. */
    @GameTest(template = "empty")
    public static void orderIsRightNextToOtherThings(GameTestHelper helper) {
        for (float distance = 20; distance <= RENDER_DISTANCE; distance += 10) {
            helper.assertTrue(depth(FAR, distance * 1.01f) > depth(NORMAL, distance), "Too close at " + distance);
            helper.assertTrue(depth(FAR, distance) < depth(NORMAL, distance * 1.35f), "Too far at " + distance);
        }
        for (float distance = RENDER_DISTANCE; distance < 10_000; distance *= 1.1f) {
            helper.assertTrue(depth(FAR, distance) > depth(NORMAL, RENDER_DISTANCE * 0.99f), "In front at " + distance);
        }
        helper.succeed();
    }

    /** Drawn over a real sub-level that is hidden in fog, but behind what is closer than that. */
    @GameTest(template = "empty")
    public static void modelCoversTheRealSubLevel(GameTestHelper helper) {
        for (float distance = 0.2f * RENDER_DISTANCE; distance <= 1.2f * RENDER_DISTANCE; distance += 5) {
            float drawnAt = distance * (float) FarProjection.shrinkToCover(distance, RENDER_DISTANCE);
            helper.assertTrue(depth(FAR, drawnAt) < depth(NORMAL, distance), "Behind the real one at " + distance);
            // Further away, fog hides everything that could be in front of it.
            helper.assertTrue(distance > RENDER_DISTANCE
                    || depth(FAR, drawnAt) > depth(NORMAL, distance * 0.95f), "Too close at " + distance);
        }
        helper.succeed();
    }

    /** Only the depth changes, not the place on the screen. */
    @GameTest(template = "empty")
    public static void placeOnTheScreenStaysTheSame(GameTestHelper helper) {
        Vector4f before = NORMAL.transform(new Vector4f(30, -20, -200, 1));
        Vector4f after = FAR.transform(new Vector4f(30, -20, -200, 1));
        helper.assertTrue(Math.abs(before.x / before.w - after.x / after.w) < 1e-5f
                && Math.abs(before.y / before.w - after.y / after.w) < 1e-5f, "It moved");
        helper.succeed();
    }

    /** Shader packs hide what seems to be beyond the render distance. */
    @GameTest(template = "empty")
    public static void squeezedDepthStaysWithinTheLimit(GameTestHelper helper) {
        float limit = 0.6f * RENDER_DISTANCE;
        Matrix4f squeezed = FarProjection.squeeze(NORMAL, DEPTH_FAR, limit);
        for (float distance = 10; distance < 10_000; distance *= 1.1f) {
            helper.assertTrue(depth(squeezed, distance) < depth(squeezed, distance * 1.1f), "Order at " + distance);
            helper.assertTrue(depth(squeezed, distance) < depth(NORMAL, limit), "Too far at " + distance);
            helper.assertTrue(depth(squeezed, distance) < depth(NORMAL, distance), "Deeper at " + distance);
        }
        helper.assertTrue(
                Math.abs(depth(squeezed, limit) - depth(NORMAL, limit / 2)) < 1e-5, "Not half as far at the limit");
        helper.succeed();
    }

    private static double depth(Matrix4f projection, float distance) {
        Vector4f position = projection.transform(new Vector4f(0, 0, -distance, 1));
        return (double) position.z / position.w;
    }
}
