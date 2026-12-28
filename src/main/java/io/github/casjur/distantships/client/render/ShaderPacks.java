package io.github.casjur.distantships.client.render;

import net.irisshaders.iris.api.v0.IrisApi;
import net.neoforged.fml.ModList;

/** Tells whether the player uses a shader pack. Iris does not have to be installed. */
public final class ShaderPacks {
    private static final boolean HAS_IRIS = ModList.get().isLoaded("iris");

    private ShaderPacks() {}

    public static boolean areUsed() {
        return HAS_IRIS && IrisApi.getInstance().isShaderPackInUse();
    }
}
