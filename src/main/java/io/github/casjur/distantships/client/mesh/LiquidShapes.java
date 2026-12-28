package io.github.casjur.distantships.client.mesh;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FaceInfo;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;

/** Draws liquids as simple blocks that cannot be seen through. Safe to use on any thread. */
final class LiquidShapes {
    private LiquidShapes() {}

    static TextureAtlasSprite texture(FluidState liquid) {
        return Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS)
                .apply(IClientFluidTypeExtensions.of(liquid).getStillTexture());
    }

    /** Returns the colour that the texture is multiplied by, as 0xAARRGGBB. */
    static int tint(FluidState liquid) {
        return IClientFluidTypeExtensions.of(liquid).getTintColor();
    }

    /** @param height of the surface, from 0 to 1 */
    static void drawSide(
            FluidState liquid, Direction side, float height, PoseStack.Pose pose, VertexConsumer output, int light) {
        VertexConsumer consumer = texture(liquid).wrap(output);
        // Otherwise shader packs could treat it as something that is partly transparent.
        int color = tint(liquid) | 0xFF000000;
        for (int corner = 0; corner < 4; corner++) {
            FaceInfo.VertexInfo position = FaceInfo.fromFacing(side).getVertexInfo(corner);
            consumer.addVertex(pose, isHigh(position.xFace) ? 1 : 0, isHigh(position.yFace) ? height : 0,
                            isHigh(position.zFace) ? 1 : 0)
                    .setColor(color)
                    .setUv(corner < 2 ? 0 : 1, corner == 0 || corner == 3 ? 0 : 1)
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(light)
                    .setNormal(pose, side.getStepX(), side.getStepY(), side.getStepZ());
        }
    }

    private static boolean isHigh(int face) {
        return Direction.from3DDataValue(face).getAxisDirection() == Direction.AxisDirection.POSITIVE;
    }
}
