package io.github.casjur.distantships.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import io.github.casjur.distantships.model.ShipModel;
import io.github.casjur.distantships.model.ShipQuad;
import java.util.List;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.FastColor;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3dc;

/** The mesh of a simplified ship on the graphics card. Only use it on the render thread. */
final class ShipMesh implements AutoCloseable {
    private final BlockPos origin;
    private final int cellSize;
    private final VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);

    /** @param quads the quads of the model, of which there must be at least one */
    ShipMesh(ShipModel model, List<ShipQuad> quads) {
        origin = model.origin();
        cellSize = model.cellSize();
        int bytes = quads.size() * 4 * DefaultVertexFormat.POSITION_COLOR.getVertexSize();
        try (ByteBufferBuilder memory = new ByteBufferBuilder(bytes)) {
            BufferBuilder builder =
                    new BufferBuilder(memory, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            quads.forEach(quad -> addQuad(builder, quad));
            MeshData mesh = builder.buildOrThrow();
            buffer.bind();
            buffer.upload(mesh);
            VertexBuffer.unbind();
        }
    }

    private static void addQuad(BufferBuilder builder, ShipQuad quad) {
        int color = FastColor.ARGB32.colorFromFloat(1, shade(quad.face()), shade(quad.face()), shade(quad.face()));
        color = FastColor.ARGB32.multiply(color, FastColor.ARGB32.opaque(quad.color()));

        // Corners must be counter-clockwise when seen from outside, or the quad is invisible.
        if (quad.face().getAxisDirection() == Direction.AxisDirection.POSITIVE) {
            addCorner(builder, quad, 0, 0, color);
            addCorner(builder, quad, quad.width(), 0, color);
            addCorner(builder, quad, quad.width(), quad.height(), color);
            addCorner(builder, quad, 0, quad.height(), color);
        } else {
            addCorner(builder, quad, 0, 0, color);
            addCorner(builder, quad, 0, quad.height(), color);
            addCorner(builder, quad, quad.width(), quad.height(), color);
            addCorner(builder, quad, quad.width(), 0, color);
        }
    }

    private static void addCorner(BufferBuilder builder, ShipQuad quad, int u, int v, int color) {
        int outside = quad.face().getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
        switch (quad.face().getAxis()) {
            case X -> builder.addVertex(quad.x() + outside, quad.y() + u, quad.z() + v);
            case Y -> builder.addVertex(quad.x() + v, quad.y() + outside, quad.z() + u);
            case Z -> builder.addVertex(quad.x() + u, quad.y() + v, quad.z() + outside);
        }
        builder.setColor(color);
    }

    /** The same shading that Minecraft gives to the sides of blocks. */
    private static float shade(Direction face) {
        return switch (face) {
            case UP -> 1.0f;
            case DOWN -> 0.5f;
            case NORTH, SOUTH -> 0.8f;
            case WEST, EAST -> 0.6f;
        };
    }

    /**
     * Draws the ship.
     *
     * @param pose       where the ship is
     * @param camera     where the camera is
     * @param brightness from 0 for black to 1 for daylight
     */
    void draw(Pose3dc pose, Vec3 camera, Matrix4f modelView, Matrix4f projection, float brightness) {
        // Plot coordinates are in the millions, so subtract them as doubles before switching to floats.
        Vector3dc position = pose.position();
        Vector3dc pivot = pose.rotationPoint();
        Vector3dc scale = pose.scale();
        Matrix4f transform = new Matrix4f(modelView)
                .translate(
                        (float) (position.x() - camera.x),
                        (float) (position.y() - camera.y),
                        (float) (position.z() - camera.z))
                .rotate(new Quaternionf(pose.orientation()))
                .scale((float) scale.x(), (float) scale.y(), (float) scale.z())
                .translate(
                        (float) (origin.getX() - pivot.x()),
                        (float) (origin.getY() - pivot.y()),
                        (float) (origin.getZ() - pivot.z()))
                .scale(cellSize);

        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.setShaderColor(brightness, brightness, brightness, 1);
        buffer.bind();
        buffer.drawWithShader(transform, projection, GameRenderer.getPositionColorShader());
        VertexBuffer.unbind();
        RenderSystem.setShaderColor(1, 1, 1, 1);
    }

    @Override
    public void close() {
        buffer.close();
    }
}
