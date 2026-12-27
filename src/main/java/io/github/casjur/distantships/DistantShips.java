package io.github.casjur.distantships;

import com.mojang.logging.LogUtils;
import io.github.casjur.distantships.server.ServerConfig;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import org.slf4j.Logger;

@Mod(DistantShips.MODID)
public class DistantShips {
    public static final String MODID = "distantships";
    public static final Logger LOGGER = LogUtils.getLogger();

    public DistantShips(ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, ServerConfig.SPEC);
        LOGGER.info("Distant Ships is loading!");
    }
}