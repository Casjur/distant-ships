package io.github.casjur.distantships.client;

import io.github.casjur.distantships.DistantShips;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/** The part of the mod that only exists on the client. The settings are behind the button in the list of mods. */
@Mod(value = DistantShips.MODID, dist = Dist.CLIENT)
public class DistantShipsClient {
    public DistantShipsClient(ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
    }
}
