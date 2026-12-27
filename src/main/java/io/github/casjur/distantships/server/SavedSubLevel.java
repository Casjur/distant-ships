package io.github.casjur.distantships.server;

import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import org.joml.Vector3d;

/**
 * A copy of a {@link KnownSubLevel} that never changes, so another thread can write it to disk.
 *
 * @param model       null if there is no model yet
 * @param modelCenter only meaningful if there is a model, like the radius
 */
record SavedSubLevel(UUID id, UUID group, double groupSize, Pose3d pose, @Nullable byte[] model, Vector3d modelCenter,
        double modelRadius) {
    CompoundTag toTag() {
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

    static SavedSubLevel fromTag(CompoundTag tag) {
        return new SavedSubLevel(
                tag.getUUID("id"), tag.getUUID("group"), tag.getDouble("group_size"),
                Pose3d.CODEC.parse(NbtOps.INSTANCE, tag.get("pose")).getOrThrow(),
                tag.contains("model") ? tag.getByteArray("model") : null,
                new Vector3d(tag.getDouble("center_x"), tag.getDouble("center_y"), tag.getDouble("center_z")),
                tag.getDouble("radius"));
    }
}
