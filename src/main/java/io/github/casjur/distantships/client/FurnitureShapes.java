package io.github.casjur.distantships.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.HashMap;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.ChestType;

/**
 * Draws chests, beds and shulker boxes. Minecraft draws those with code instead of a model, and always closed here.
 *
 * <p>Their textures are added to the ones of normal blocks in {@code atlases/blocks.json}, so they can be part of the
 * same mesh. Each thread needs its own instance.
 */
final class FurnitureShapes {
    private final Map<ModelLayerLocation, ModelPart> parts = new HashMap<>();

    /** Returns the texture of a block that this class can draw, or null for all other blocks. */
    @Nullable
    static TextureAtlasSprite texture(BlockState state) {
        String name;
        if (state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST)) {
            ChestType type = state.getValue(ChestBlock.TYPE);
            name = (state.is(Blocks.CHEST) ? "chest/normal" : "chest/trapped")
                    + (type == ChestType.SINGLE ? "" : "_" + type.getSerializedName());
        } else if (state.is(Blocks.ENDER_CHEST)) {
            name = "chest/ender";
        } else if (state.getBlock() instanceof BedBlock bed) {
            name = "bed/" + bed.getColor().getName();
        } else if (state.getBlock() instanceof ShulkerBoxBlock box) {
            DyeColor color = box.getColor();
            name = "shulker/shulker" + (color == null ? "" : "_" + color.getName());
        } else {
            return null;
        }
        return Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS)
                .apply(ResourceLocation.withDefaultNamespace("entity/" + name));
    }

    /** Draws a block for which {@link #texture} gives a texture. */
    void draw(BlockState state, TextureAtlasSprite texture, PoseStack pose, VertexConsumer output, int light) {
        VertexConsumer consumer = texture.wrap(output);
        pose.pushPose();
        if (state.getBlock() instanceof BedBlock) {
            pose.translate(0, 9 / 16f, 0);
            pose.mulPose(Axis.XP.rotationDegrees(90));
            float turn = 180 + state.getValue(BedBlock.FACING).toYRot();
            pose.rotateAround(Axis.ZP.rotationDegrees(turn), 0.5f, 0.5f, 0.5f);
            boolean isHead = state.getValue(BedBlock.PART) == BedPart.HEAD;
            part(isHead ? ModelLayers.BED_HEAD : ModelLayers.BED_FOOT)
                    .render(pose, consumer, light, OverlayTexture.NO_OVERLAY);
        } else if (state.getBlock() instanceof ShulkerBoxBlock) {
            pose.translate(0.5f, 0.5f, 0.5f);
            pose.mulPose(state.getValue(ShulkerBoxBlock.FACING).getRotation());
            // The model is upside down.
            pose.mulPose(Axis.XP.rotationDegrees(180));
            pose.translate(0, -1, 0);
            part(ModelLayers.SHULKER).getChild("lid").render(pose, consumer, light, OverlayTexture.NO_OVERLAY);
            part(ModelLayers.SHULKER).getChild("base").render(pose, consumer, light, OverlayTexture.NO_OVERLAY);
        } else {
            boolean isEnder = state.is(Blocks.ENDER_CHEST);
            float turn = state.getValue(isEnder ? EnderChestBlock.FACING : ChestBlock.FACING).toYRot();
            pose.rotateAround(Axis.YP.rotationDegrees(-turn), 0.5f, 0.5f, 0.5f);
            ModelLayerLocation layer = switch (isEnder ? ChestType.SINGLE : state.getValue(ChestBlock.TYPE)) {
                case SINGLE -> ModelLayers.CHEST;
                case LEFT -> ModelLayers.DOUBLE_CHEST_LEFT;
                case RIGHT -> ModelLayers.DOUBLE_CHEST_RIGHT;
            };
            part(layer).render(pose, consumer, light, OverlayTexture.NO_OVERLAY);
        }
        pose.popPose();
    }

    private ModelPart part(ModelLayerLocation layer) {
        return parts.computeIfAbsent(layer, Minecraft.getInstance().getEntityModels()::bakeLayer);
    }
}
