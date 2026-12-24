package io.github.casjur.distantships.gametest;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import io.github.casjur.distantships.DistantShips;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Checks that the parts of Sable this mod builds on work on a dedicated server. */
@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class SableGameTests {
    @GameTest(template = "empty")
    public static void levelHasSubLevelContainer(GameTestHelper helper) {
        helper.assertTrue(
                SubLevelContainer.getContainer(helper.getLevel()) != null,
                "Sable did not attach a sub-level container to the level");
        helper.succeed();
    }
}
