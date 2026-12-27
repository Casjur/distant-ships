package io.github.casjur.distantships.server;

import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import io.github.casjur.distantships.network.LodPose;
import java.util.Arrays;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** What the server remembers about a sub-level, whether or not it is loaded. */
public final class KnownSubLevel {
    /** Smaller movements than this are not worth sending. */
    private static final double MIN_MOVEMENT = 1.0 / 16;
    private static final double MIN_ROTATION = Math.toRadians(0.5);

    private final UUID id;
    private final int networkId;
    private final Pose3d pose = new Pose3d();
    private UUID group;
    private double groupSize = Double.MAX_VALUE;

    @Nullable
    private byte[] model;
    /** The middle of the model, in the coordinates of Sable's plot. */
    private final Vector3d modelCenter = new Vector3d();
    private double modelRadius;
    private int modelVersion;
    /** The number of times that a new model was started, to recognise models that are finished too late. */
    private int modelRequests;
    /** Identifies the blocks that the model was made from, or 0 if that is not known. */
    private long fingerprint;

    /** The pose as it was when {@link #networkPose} was made. */
    private final Pose3d sentPose = new Pose3d();
    private LodPose networkPose;

    KnownSubLevel(UUID id, int networkId) {
        this.id = id;
        this.networkId = networkId;
        this.group = id;
        updateNetworkPose();
    }

    public UUID id() {
        return id;
    }

    /** The last known position and rotation. For a loaded sub-level, Sable has a more recent one. */
    public Pose3dc pose() {
        return pose;
    }

    /** The same for all sub-levels that are connected to each other, such as the segments of a dragon. */
    public UUID group() {
        return group;
    }

    /** The longest side of the whole group in blocks, or a huge number if it is not known yet. */
    double groupSize() {
        return groupSize;
    }

    /**
     * The model, encoded by {@link io.github.casjur.distantships.model.LodModelCodec}, or null if it is not finished
     * yet. Do not change the array.
     */
    @Nullable
    public byte[] model() {
        return model;
    }

    /** Goes up when the model changes. */
    int modelVersion() {
        return modelVersion;
    }

    /** Where clients should show the model. Only meaningful if there is a model. Replaced when it changes. */
    LodPose networkPose() {
        return networkPose;
    }

    /** The distance from the middle of the model to its corners, in blocks. */
    double modelRadius() {
        return modelRadius;
    }

    void setPose(Pose3dc newPose) {
        pose.set(newPose);
        if (!pose.withinTolerance(sentPose, MIN_MOVEMENT, MIN_ROTATION)) {
            updateNetworkPose();
        }
    }

    void setGroup(UUID newGroup, double newSize) {
        group = newGroup;
        groupSize = newSize;
    }

    long fingerprint() {
        return fingerprint;
    }

    int requestModel() {
        return ++modelRequests;
    }

    /** Sets the model, unless a newer one was requested in the meantime. */
    void finishModel(int request, long newFingerprint, byte[] newModel, Vector3dc newCenter, double newRadius) {
        if (request != modelRequests) {
            return;
        }
        fingerprint = newFingerprint;
        if (!Arrays.equals(model, newModel)) {
            model = newModel;
            modelCenter.set(newCenter);
            modelRadius = newRadius;
            modelVersion++;
            updateNetworkPose();
        }
    }

    private void updateNetworkPose() {
        sentPose.set(pose);
        networkPose = new LodPose(
                networkId, pose.transformPosition(modelCenter, new Vector3d()), new Quaternionf(pose.orientation()));
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("group", group);
        tag.putDouble("group_size", groupSize);
        tag.put("pose", Pose3d.CODEC.encodeStart(NbtOps.INSTANCE, pose).getOrThrow());
        if (model != null) {
            tag.putByteArray("model", model);
            tag.putDouble("center_x", modelCenter.x);
            tag.putDouble("center_y", modelCenter.y);
            tag.putDouble("center_z", modelCenter.z);
            tag.putDouble("radius", modelRadius);
        }
        return tag;
    }

    static KnownSubLevel load(CompoundTag tag, int networkId) {
        KnownSubLevel subLevel = new KnownSubLevel(tag.getUUID("id"), networkId);
        subLevel.group = tag.getUUID("group");
        if (tag.contains("group_size")) {
            subLevel.groupSize = tag.getDouble("group_size");
        }
        subLevel.pose.set(Pose3d.CODEC.parse(NbtOps.INSTANCE, tag.get("pose")).getOrThrow());
        if (tag.contains("model") && tag.contains("center_x")) {
            subLevel.model = tag.getByteArray("model");
            subLevel.modelCenter.set(tag.getDouble("center_x"), tag.getDouble("center_y"), tag.getDouble("center_z"));
            subLevel.modelRadius = tag.getDouble("radius");
        }
        subLevel.updateNetworkPose();
        return subLevel;
    }
}
