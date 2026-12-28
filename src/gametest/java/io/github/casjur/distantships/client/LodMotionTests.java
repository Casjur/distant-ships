package io.github.casjur.distantships.client;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.network.LodPose;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaternionf;
import org.joml.Vector3d;

@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class LodMotionTests {
    @GameTest(template = "empty")
    public static void teleportedModelDoesNotFlyThere(GameTestHelper helper) {
        LodMotion motion = new LodMotion(poseAt(0), 0);
        motion.moveTo(poseAt(20), 1000);
        helper.assertValueEqual(motion.center(1000).x, 0.0, "position before flying");
        motion.moveTo(poseAt(3000), 2000);
        helper.assertValueEqual(motion.center(2000).x, 3000.0, "position after teleporting");
        helper.succeed();
    }

    private static LodPose poseAt(double x) {
        return new LodPose(1, new Vector3d(x, 0, 0), new Quaternionf());
    }
}
