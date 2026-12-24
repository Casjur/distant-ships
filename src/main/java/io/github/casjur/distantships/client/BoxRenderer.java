package io.github.casjur.distantships.client;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.casjur.distantships.DistantShips;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.debug.DebugRenderer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.CLIENT)
public class BoxRenderer {
    // World position of the box's lowest corner
    private static final double X = 8, Y = -60, Z = 8;

    // 3 blocks wide, 2 high, 5 long
    private static final AABB BOX = new AABB(0, 0, 0, 3, 2, 5);

    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
            return;
        }

        Vec3 camera = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers =
                Minecraft.getInstance().renderBuffers().bufferSource();

        poseStack.pushPose();
        poseStack.translate(X - camera.x, Y - camera.y, Z - camera.z);
        DebugRenderer.renderFilledBox(poseStack, buffers, BOX, 1.0f, 0.5f, 0.0f, 1.0f);
        poseStack.popPose();

        buffers.endBatch();
    }
}