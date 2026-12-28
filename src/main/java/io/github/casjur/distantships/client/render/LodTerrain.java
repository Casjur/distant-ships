package io.github.casjur.distantships.client.render;

import javax.annotation.Nullable;
import net.neoforged.fml.ModList;
import org.joml.Matrix4fc;

/**
 * The depth of the terrain that another mod draws beyond the render distance, in this frame. It is not always part of
 * Minecraft's own depth.
 *
 * @param texture      its id in OpenGL
 * @param projection   that the terrain is drawn with
 * @param isReversed   whether a smaller depth is further away
 * @param isZeroToOne  whether depths are from 0 to 1 before they are stored, instead of from -1 to 1
 */
public record LodTerrain(int texture, Matrix4fc projection, boolean isReversed, boolean isZeroToOne) {
    public static final boolean HAS_VOXY = ModList.get().isLoaded("voxy");
    public static final boolean HAS_DISTANT_HORIZONS = ModList.get().isLoaded("distanthorizons");

    /** @return null if no terrain is drawn, or if its depth cannot be read */
    @Nullable
    public static LodTerrain current() {
        LodTerrain voxy = HAS_VOXY ? VoxyTerrain.current() : null;
        return voxy == null && HAS_DISTANT_HORIZONS ? DistantHorizonsTerrain.current() : voxy;
    }
}
