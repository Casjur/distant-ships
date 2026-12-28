package io.github.casjur.distantships.client;

import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.SubLevelRenderData;
import io.github.casjur.distantships.model.LodAssembly;
import io.github.casjur.distantships.model.ModelHash;
import io.github.casjur.distantships.network.LodPartMotion;
import io.github.casjur.distantships.network.LodPose;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** A sub-level that the server told this client about. Only use it on the render thread. */
final class DistantModel implements AutoCloseable {
    private static final long MILLIS_BEFORE_STILL = 60_000;
    private static final int MAX_COMBINABLE_QUADS = 2000;
    /** Parts that look smaller than this are not drawn. */
    private static final double MIN_PART_PIXELS = 4;
    /** How long it takes to go back to the position from the server after following a real sub-level. */
    private static final double FOLLOW_FADE_MILLIS = 1000;

    /** Sable may not finish what cannot be seen, so do not wait for it longer than this. */
    private static final long MAX_MILLIS_UNTIL_REPLACED = 10_000;

    /** Within this part of the render distance, the real sub-level is always better than its model. */
    private static final double MIN_FOG_DISTANCE = 0.7;

    private final UUID subLevelId;
    private final LodMotion motion;
    /** The same for all sub-levels that are connected to each other. */
    private UUID group;
    /** How far the real sub-level, or one that it is connected to, was ahead of the motion when it was last seen. */
    private final Vector3d lead = new Vector3d();
    private long leadMillis;
    /** The real sub-level, while Sable has it. */
    @Nullable
    private ClientSubLevel real;
    private long realSinceMillis;
    private boolean isRealReady;
    /** The model that the sub-level should have. It may still have to be downloaded. */
    @Nullable
    private ModelHash modelHash;
    private boolean isWaiting;
    /** Goes up when {@link #modelHash} changes, to recognise models that are finished too late. */
    private int modelRequests;
    private int version;

    /** The model that is visible now, as it was received. Unpacked, it can take a hundred times more memory. */
    @Nullable
    private byte[] encodedModel;
    /** The last known motions of the parts. They can belong to a model that is not finished yet. */
    private List<LodPartMotion> partMotions = List.of();

    /** Null until the model is ready, or if there is nothing to see. */
    @Nullable
    private LodPiece body;
    private List<DistantPart> parts = List.of();
    private Vector3d halfSize = new Vector3d();
    /** The middle of the body in the coordinates of Sable's plot. */
    private Vector3d plotCenter = new Vector3d();
    private boolean isTexturedMeshRequested;
    private boolean isCloseEnoughForTextures;

    // These are only about the current frame.
    private boolean isHidden;
    private boolean isCombined;
    /** Whether to draw the model just in front of the real sub-level, because fog hides that. */
    private boolean isCoveringReal;

    DistantModel(UUID subLevelId, UUID group, LodPose pose, long nowMillis) {
        this.subLevelId = subLevelId;
        this.group = group;
        this.motion = new LodMotion(pose, nowMillis);
    }

    UUID subLevelId() {
        return subLevelId;
    }

    UUID group() {
        return group;
    }

    void setGroup(UUID newGroup) {
        group = newGroup;
    }

    LodMotion motion() {
        return motion;
    }

    /** Prepares for a frame in which Sable does not have the sub-level. */
    void startFrame() {
        real = null;
        isHidden = false;
        isCombined = false;
        isCoveringReal = false;
    }

    /**
     * Prepares for a frame in which Sable has the sub-level itself. That replaces the model, unless it is so far away
     * that fog hides it. The model has no fog, so it would seem to disappear when coming closer.
     *
     * @param renderDistance where the fog hides everything, or infinite if there is no fog
     */
    void startFrame(ClientSubLevel subLevel, Vec3 camera, double renderDistance, long nowMillis) {
        followReal(subLevel.renderPose(), nowMillis);
        boolean isReplaced = isReplacedBy(subLevel, nowMillis);
        double radius = body == null ? 0 : body.radius();
        double distance = center(nowMillis).distance(camera.x, camera.y, camera.z);
        // The same as in Minecraft's FogRenderer.
        double fogStart = renderDistance - Mth.clamp(renderDistance / 10, 4, 64);
        isCoveringReal = distance + radius > fogStart && distance - radius > MIN_FOG_DISTANCE * renderDistance;
        isHidden = isReplaced && !isCoveringReal;
        isCombined = false;
    }

    /** Whether the body may be drawn as part of a larger mesh in this frame. */
    boolean canBeCombined() {
        return !isHidden && !isCoveringReal && !isTextured();
    }

    /** Call this when the body is drawn as part of a larger mesh in this frame. */
    void setCombined() {
        isCombined = true;
    }

    /**
     * Remembers how far the real sub-level is ahead. Positions from the server are always a bit late, so without this,
     * a moving sub-level would jump back when its model appears.
     */
    private void followReal(Pose3dc realPose, long nowMillis) {
        if (body != null) {
            realPose.transformPosition(plotCenter, lead).sub(motion.center(nowMillis));
            leadMillis = nowMillis;
        }
    }

    /**
     * Whether Sable shows the sub-level itself. It needs some time to prepare the blocks after it receives them, and
     * until then the model has to stay.
     */
    private boolean isReplacedBy(ClientSubLevel subLevel, long nowMillis) {
        if (real != subLevel) {
            real = subLevel;
            realSinceMillis = nowMillis;
            isRealReady = false;
        }
        // Once it is visible it stays visible, also while Sable prepares changed blocks.
        boolean wasReady = isRealReady;
        isRealReady = isRealReady || isPrepared(subLevel) || nowMillis - realSinceMillis > MAX_MILLIS_UNTIL_REPLACED;
        // One frame later, so there is never a frame without either of them.
        return wasReady;
    }

    private static boolean isPrepared(ClientSubLevel subLevel) {
        BoundingBox3ic bounds = subLevel.getPlot().getBoundingBox();
        SubLevelRenderData renderData = subLevel.getRenderData();
        return renderData != null && SectionPos.betweenClosedStream(
                        SectionPos.blockToSectionCoord(bounds.minX()), SectionPos.blockToSectionCoord(bounds.minY()),
                        SectionPos.blockToSectionCoord(bounds.minZ()), SectionPos.blockToSectionCoord(bounds.maxX()),
                        SectionPos.blockToSectionCoord(bounds.maxY()), SectionPos.blockToSectionCoord(bounds.maxZ()))
                .allMatch(section -> renderData.isSectionCompiled(section.x(), section.y(), section.z()));
    }

    /** Stays next to a connected sub-level that is really there, so there is no gap between them. */
    void follow(DistantModel other) {
        lead.set(other.lead);
        leadMillis = other.leadMillis;
    }

    /** Where to draw the middle of the body. */
    Vector3d center(long nowMillis) {
        double fade = Math.max(0, 1 - (nowMillis - leadMillis) / FOLLOW_FADE_MILLIS);
        return motion.center(nowMillis).fma(fade, lead);
    }

    /** Goes up when the model changes, moves or is removed. */
    int version() {
        return version + motion.moves();
    }

    boolean isStill(long nowMillis) {
        return motion.millisSinceMove(nowMillis) > MILLIS_BEFORE_STILL;
    }

    /** Whether the body can be part of a larger mesh. There is little to win for models with many quads. */
    boolean isCombinable() {
        return body != null && body.quadCount() <= MAX_COMBINABLE_QUADS;
    }

    /** Only call this if {@link #isCombinable}. */
    LodPiece body() {
        return body;
    }

    /** The space that the body takes up in the level, while it stands still. */
    AABB bounds() {
        double size = 2 * halfSize.length();
        Vector3d center = motion.center(Long.MAX_VALUE);
        return AABB.ofSize(new Vec3(center.x, center.y, center.z), size, size, size);
    }

    /** Waits for a new model, which replaces the current one when it is finished. */
    int startModel(ModelHash newHash, List<LodPartMotion> motions) {
        modelHash = newHash;
        isWaiting = true;
        partMotions = motions;
        return ++modelRequests;
    }

    /** Whether the model with this hash was received, although it may not be visible yet. */
    boolean hasReceived(ModelHash hash) {
        return !isWaiting && hash.equals(modelHash);
    }

    boolean isWaitingFor(ModelHash hash) {
        return isWaiting && hash.equals(modelHash);
    }

    /** Call this when the model is received, and give the result to {@link #finishModel}. */
    int stopWaiting() {
        isWaiting = false;
        return modelRequests;
    }

    boolean isCurrent(int request) {
        return request == modelRequests;
    }

    /** Only null while nothing is visible. */
    @Nullable
    byte[] encodedModel() {
        return encodedModel;
    }

    void changePartMotions(List<LodPartMotion> motions, long nowMillis) {
        partMotions = motions;
        if (motions.size() == parts.size()) {
            for (int i = 0; i < motions.size(); i++) {
                parts.get(i).changeTo(motions.get(i), nowMillis);
            }
        }
    }

    /**
     * Sets the model, unless the server told about a newer one in the meantime.
     *
     * @param encoded the same model as it was received
     * @param levels  for the body, followed by each of the parts
     */
    void finishModel(
            int request, byte[] encoded, LodAssembly model, List<List<LodLevel>> levels, long nowMillis) {
        if (request != modelRequests) {
            return;
        }
        close();
        encodedModel = encoded;
        LodPiece newBody = new LodPiece(model.body(), levels.getFirst(), model.body().center());
        body = newBody.isEmpty() ? null : newBody;
        halfSize = new Vector3d(model.body().sizeX(), model.body().sizeY(), model.body().sizeZ())
                .mul(model.body().cellSize() / 2.0);

        plotCenter = model.body().center();

        List<DistantPart> newParts = new ArrayList<>();
        if (partMotions.size() == model.parts().size()) {
            for (int i = 0; i < partMotions.size(); i++) {
                LodPiece piece = new LodPiece(model.parts().get(i), levels.get(i + 1), new Vector3d(0.5, 0.5, 0.5));
                newParts.add(new DistantPart(piece, partMotions.get(i), nowMillis));
            }
        }
        parts = newParts;
    }

    /**
     * Sets the meshes with textures, unless they are not needed any more.
     *
     * @param encoded the model that they were made from
     * @param meshes  for the body, followed by each of the parts
     */
    void finishTexturedMeshes(byte[] encoded, List<Optional<LodMesh.Data>> meshes) {
        if (encoded != encodedModel || !isTexturedMeshRequested || body == null) {
            meshes.forEach(data -> data.ifPresent(LodMesh.Data::close));
            return;
        }
        meshes.getFirst().ifPresent(data -> body.setTexturedMesh(new LodMesh(data)));
        for (int i = 0; i < parts.size(); i++) {
            LodPiece piece = parts.get(i).piece();
            meshes.get(i + 1).ifPresent(data -> piece.setTexturedMesh(new LodMesh(data)));
        }
    }

    /**
     * Decides what to draw in this frame.
     *
     * @param maxDistance models further away than this are drawn closer and smaller
     * @param batch       for small pieces
     */
    void prepare(Vec3 camera, Matrix4f modelView, double pixelsPerBlockAtOneBlock, Frustum frustum,
            double maxDistance, long nowMillis, List<LodDraw> draws, LodBatch batch) {
        if (body == null || isHidden || isCombined && parts.isEmpty()) {
            return;
        }

        Vector3d center = center(nowMillis).sub(camera.x, camera.y, camera.z);
        double distance = Math.max(center.length(), 1);
        double pixelsPerBlock = pixelsPerBlockAtOneBlock / distance;
        double shrink = shrinkFactor(distance, maxDistance);
        if (isCoveringReal) {
            double depth = -modelView.transformPosition(center.get(new Vector3f())).z - body.radius();
            shrink *= FarProjection.shrinkToCover(depth, Minecraft.getInstance().gameRenderer.getRenderDistance());
        }
        center.mul(shrink);
        Quaternionf rotation = motion.rotation(nowMillis);

        if (!isCombined && isVisible(center, body, shrink, camera, frustum)) {
            body.draw(modelView, pivotToCamera(center, shrink), rotation, pixelsPerBlock, draws, batch);
        }
        for (DistantPart part : parts) {
            if (part.piece().isEmpty() || part.piece().radius() * 2 * pixelsPerBlock < MIN_PART_PIXELS) {
                continue;
            }
            Vector3d fromBody = new Vector3d(part.position(nowMillis)).sub(halfSize);
            Vector3d position = rotation.transform(fromBody).mul(shrink).add(center);
            if (isVisible(position, part.piece(), shrink, camera, frustum)) {
                Quaternionf partRotation = rotation.mul(part.rotation(nowMillis), new Quaternionf());
                part.piece().draw(
                        modelView, pivotToCamera(position, shrink), partRotation, pixelsPerBlock, draws, batch);
            }
        }
    }

    /** @param position of the point that the piece turns around, measured from the camera */
    private static boolean isVisible(
            Vector3d position, LodPiece piece, double shrink, Vec3 camera, Frustum frustum) {
        double size = 2 * piece.radius() * shrink;
        return frustum.isVisible(AABB.ofSize(camera.add(position.x, position.y, position.z), size, size, size));
    }

    private static Matrix4f pivotToCamera(Vector3d position, double shrink) {
        return new Matrix4f()
                .translate((float) position.x, (float) position.y, (float) position.z)
                .scale((float) shrink);
    }

    /**
     * Makes or removes the meshes with textures, depending on the distance.
     *
     * @param requests is given this model if it needs meshes with textures
     */
    void updateTexturedMesh(
            Vec3 camera, double pixelsPerBlockAtOneBlock, long nowMillis, Consumer<DistantModel> requests) {
        if (body == null) {
            return;
        }
        double distance = Math.max(center(nowMillis).distance(camera.x, camera.y, camera.z), 1);
        double pixelsPerBlock = pixelsPerBlockAtOneBlock / distance;
        isCloseEnoughForTextures = pixelsPerBlock >= LodPiece.MIN_TEXTURED_PIXELS;
        if (isCloseEnoughForTextures) {
            if (!isTexturedMeshRequested) {
                isTexturedMeshRequested = true;
                requests.accept(this);
            }
        } else if (pixelsPerBlock < LodPiece.MIN_TEXTURED_PIXELS / 2) {
            body.setTexturedMesh(null);
            parts.forEach(part -> part.piece().setTexturedMesh(null));
            isTexturedMeshRequested = false;
        }
    }

    private boolean isTextured() {
        return isCloseEnoughForTextures && body != null && body.hasTexturedMesh();
    }

    /**
     * Models beyond the limit are moved closer and made smaller by the same factor, which looks the same. What is
     * further away stays further away, so models still cover each other correctly.
     *
     * @param limit where this starts. Models are never drawn more than a fifth further away than this.
     */
    static double shrinkFactor(double distance, double limit) {
        if (distance <= limit) {
            return 1;
        }
        return limit * (1.2 - 0.2 * limit / distance) / distance;
    }

    @Override
    public void close() {
        if (body != null) {
            body.close();
        }
        parts.forEach(part -> part.piece().close());
        body = null;
        parts = List.of();
        isTexturedMeshRequested = false;
        version++;
    }
}
