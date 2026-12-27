package io.github.casjur.distantships.server;

import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import java.util.Arrays;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;

/** What the server remembers about a sub-level, whether or not it is loaded. */
public final class KnownSubLevel {
    private final UUID id;
    private final Pose3d pose = new Pose3d();
    private UUID group;
    @Nullable
    private byte[] model;
    /** The number of times that a new model was started, to recognise models that are finished too late. */
    private int modelRequests;

    KnownSubLevel(UUID id) {
        this.id = id;
        this.group = id;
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
    }

    void setGroup(UUID newGroup) {
        group = newGroup;
    }

    int requestModel() {
        return ++modelRequests;
    }

    /** Sets the model, unless a newer one was requested in the meantime. */
    void finishModel(int request, byte[] newModel) {
        if (request == modelRequests && !Arrays.equals(model, newModel)) {
            model = newModel;
        }
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("group", group);
        tag.put("pose", Pose3d.CODEC.encodeStart(NbtOps.INSTANCE, pose).getOrThrow());
        if (model != null) {
            tag.putByteArray("model", model);
        }
        return tag;
    }

    static KnownSubLevel load(CompoundTag tag) {
        KnownSubLevel subLevel = new KnownSubLevel(tag.getUUID("id"));
        subLevel.group = tag.getUUID("group");
        subLevel.pose.set(Pose3d.CODEC.parse(NbtOps.INSTANCE, tag.get("pose")).getOrThrow());
        if (tag.contains("model")) {
            subLevel.model = tag.getByteArray("model");
        }
        return subLevel;
    }
}
