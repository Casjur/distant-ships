package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import io.github.casjur.distantships.model.ModelHash;
import io.github.casjur.distantships.network.LodPartMotion;
import io.github.casjur.distantships.network.LodPose;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** What the server remembers about a sub-level, whether or not it is loaded. */
public final class KnownSubLevel {
    /** Smaller movements than this are not worth sending. */
    private static final double MIN_MOVEMENT = 1.0 / 16;
    private static final double MIN_ROTATION = Math.toRadians(0.5);

    private final SubLevelStore store;
    private final String file;
    private final UUID id;
    private final int networkId;
    private final Pose3d pose = new Pose3d();
    private UUID group;
    private double groupSize = Double.MAX_VALUE;
    private double reach;
    private boolean isOutdated;

    @Nullable
    private byte[] model;
    @Nullable
    private ModelHash modelHash;
    /** The middle of the model, in the coordinates of Sable's plot. */
    private final Vector3d modelCenter = new Vector3d();
    private double modelRadius;
    /** How the parts of the model move. Replaced when it changes. */
    private List<LodPartMotion> partMotions = List.of();
    private MovingParts movingParts = MovingParts.NONE;
    private List<Double> partSizes = List.of();
    /** The number of times that a new model was started, to recognise models that are finished too late. */
    private int modelRequests;
    /** The tick in which the last model was started. */
    private int lastModelTick;
    /** Identifies the blocks that the model was made from, or 0 if that is not known. */
    private long fingerprint;

    /** The pose as it was when {@link #networkPose} was made. */
    private final Pose3d sentPose = new Pose3d();
    /** Where clients should show the model. Only meaningful if there is a model. Replaced when it changes. */
    private LodPose networkPose;

    KnownSubLevel(SubLevelStore store, String file, UUID id, int networkId) {
        this.store = store;
        this.file = file;
        this.id = id;
        this.networkId = networkId;
        this.group = id;
        updateNetworkPose();
    }

    KnownSubLevel(SubLevelStore store, String file, SavedSubLevel saved, int networkId) {
        this.store = store;
        this.file = file;
        this.id = saved.id();
        this.networkId = networkId;
        this.group = saved.group();
        this.groupSize = saved.groupSize();
        this.reach = saved.reach();
        this.isOutdated = saved.isOutdated();
        this.pose.set(saved.pose());
        this.model = saved.model();
        this.modelHash = model == null ? null : ModelHash.of(model);
        this.modelCenter.set(saved.modelCenter());
        this.modelRadius = saved.modelRadius();
        this.partMotions = saved.partMotions();
        updateNetworkPose();
    }

    /** The name of the file that it is saved in. */
    String file() {
        return file;
    }

    public UUID id() {
        return id;
    }

    /** A short id for in messages. It is only used until the server stops. */
    int networkId() {
        return networkId;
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

    boolean hasGroupSize() {
        return groupSize != Double.MAX_VALUE;
    }

    /**
     * The model, encoded by {@link io.github.casjur.distantships.model.LodModelCodec}, or null if it is not finished
     * yet. Do not change the array.
     */
    @Nullable
    public byte[] model() {
        return model;
    }

    void setPose(Pose3dc newPose) {
        pose.set(newPose);
        if (!pose.withinTolerance(sentPose, MIN_MOVEMENT, MIN_ROTATION)) {
            updateNetworkPose();
            store.onChanged(this);
        }
    }

    void setGroup(UUID newGroup, double newSize) {
        if (!group.equals(newGroup) || groupSize != newSize) {
            group = newGroup;
            groupSize = newSize;
            store.onChanged(this);
        }
    }

    /**
     * How far away Sable may have saved it, in blocks. Sable saves sub-levels that touch each other together, so a
     * small one can be in the chunk of a very large one.
     */
    double reach() {
        return Math.max(reach, groupSize);
    }

    void setReach(double newReach) {
        if (reach != newReach) {
            reach = newReach;
            store.onUnsentChange(this);
        }
    }

    /** Whether the blocks changed after the model was made. This is saved, in case the server stops before that. */
    boolean isOutdated() {
        return isOutdated;
    }

    void setOutdated(boolean newValue) {
        if (isOutdated != newValue) {
            isOutdated = newValue;
            store.onUnsentChange(this);
        }
    }

    /** How the parts of the last model move. */
    List<LodPartMotion> partMotions() {
        return partMotions;
    }

    long fingerprint() {
        return fingerprint;
    }

    /** Makes sure that there is a new model after the next check, even if the blocks are the same. */
    void forgetFingerprint() {
        fingerprint = 0;
    }

    /** Everything that players can be told about it at this moment. */
    SubLevelState state() {
        return new SubLevelState(
                id, group, groupSize, networkPose, model, modelHash, modelRadius, partMotions, partSizes);
    }

    int requestModel(int tick) {
        lastModelTick = tick;
        return ++modelRequests;
    }

    int lastModelTick() {
        return lastModelTick;
    }

    boolean isLastRequest(int request) {
        return request == modelRequests;
    }

    /** Notices when parts start to move differently. An unloaded sub-level keeps the last motion. */
    void updateParts() {
        if (!movingParts.contraptions().isEmpty()) {
            List<LodPartMotion> motions = movingParts.motions();
            if (MovingParts.isDifferent(partMotions, motions, partSizes, 0)) {
                partMotions = motions;
                store.onChanged(this);
            }
        }
    }

    /** Has to be called when the sub-level is unloaded, because the parts do not exist any more then. */
    void forgetParts() {
        movingParts = MovingParts.NONE;
    }

    /** Sets the parts to watch, unless a newer model was requested in the meantime. They have to match the model. */
    void setParts(int request, MovingParts parts) {
        if (request == modelRequests) {
            setParts(parts);
        }
    }

    /** Sets the parts to watch. They have to match the model. */
    void setParts(MovingParts parts) {
        movingParts = parts;
        List<Double> sizes = parts.sizes();
        if (!sizes.equals(partSizes)) {
            partSizes = sizes;
            store.onUnsavedChange(this);
        }
    }

    /** Sets the model, unless a newer one was requested in the meantime. */
    void finishModel(int request, long newFingerprint, byte[] newModel, ModelHash newHash, Vector3dc newCenter,
            double newRadius, List<LodPartMotion> newMotions) {
        if (request != modelRequests) {
            return;
        }
        fingerprint = newFingerprint;
        if (!newHash.equals(modelHash)) {
            model = newModel;
            modelHash = newHash;
            modelCenter.set(newCenter);
            modelRadius = newRadius;
            partMotions = newMotions;
            updateNetworkPose();
            store.onChanged(this);
        }
    }

    private void updateNetworkPose() {
        sentPose.set(pose);
        networkPose = new LodPose(
                networkId, pose.transformPosition(modelCenter, new Vector3d()), new Quaternionf(pose.orientation()));
    }

    /** Whether players would not see a difference. */
    boolean isSame(SavedSubLevel saved) {
        return Arrays.equals(model, saved.model()) && group.equals(saved.group())
                && pose.withinTolerance(saved.pose(), MIN_MOVEMENT, MIN_ROTATION);
    }

    SavedSubLevel toSaved() {
        return new SavedSubLevel(
                id, group, groupSize, reach, new Pose3d(pose), isOutdated, model, new Vector3d(modelCenter),
                modelRadius, partMotions);
    }
}
