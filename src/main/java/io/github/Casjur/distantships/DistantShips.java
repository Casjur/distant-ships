package io.github.Casjur.distantships;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

@Mod(DistantShips.MODID)
public class DistantShips {
    public static final String MODID = "distantships";
    public static final Logger LOGGER = LogUtils.getLogger();

    public DistantShips() {
        LOGGER.info("Distant Ships is loading!");
    }
}