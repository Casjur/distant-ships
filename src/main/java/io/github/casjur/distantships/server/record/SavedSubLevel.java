package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.companion.math.Pose3d;
import io.github.casjur.distantships.network.LodPartMotion;
import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.util.ExtraCodecs;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * A copy of a {@link KnownSubLevel} that never changes, so another thread can write it to disk.
 *
 * @param model       null if there is no model yet
 * @param isOutdated  whether the blocks changed after the model was made
 * @param reach       see {@link KnownSubLevel#reach}
 * @param modelCenter only meaningful if there is a model, like the radius
 */
record SavedSubLevel(UUID id, UUID group, double groupSize, double reach, Pose3d pose, boolean isOutdated,
        @Nullable byte[] model, Vector3d modelCenter, double modelRadius, List<LodPartMotion> partMotions) {
    CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("group", group);
        tag.putDouble("group_size", groupSize);
        tag.putDouble("reach", reach);
        tag.putBoolean("outdated", isOutdated);
        tag.put("pose", Pose3d.CODEC.encodeStart(NbtOps.INSTANCE, pose).getOrThrow());
        if (model != null) {
            tag.putByteArray("model", model);
            tag.putDouble("center_x", modelCenter.x);
            tag.putDouble("center_y", modelCenter.y);
            tag.putDouble("center_z", modelCenter.z);
            tag.putDouble("radius", modelRadius);
            ListTag parts = new ListTag();
            for (LodPartMotion motion : partMotions) {
                CompoundTag part = new CompoundTag();
                part.put("position", ExtraCodecs.VECTOR3F.encodeStart(
                        NbtOps.INSTANCE, new Vector3f(motion.position())).getOrThrow());
                part.put("rotation", ExtraCodecs.QUATERNIONF.encodeStart(
                        NbtOps.INSTANCE, new Quaternionf(motion.rotation())).getOrThrow());
                part.put("spin", ExtraCodecs.VECTOR3F.encodeStart(
                        NbtOps.INSTANCE, new Vector3f(motion.spin())).getOrThrow());
                parts.add(part);
            }
            tag.put("parts", parts);
        }
        return tag;
    }

    static SavedSubLevel fromTag(CompoundTag tag) {
        return new SavedSubLevel(
                tag.getUUID("id"), tag.getUUID("group"), tag.getDouble("group_size"),
                tag.getDouble("reach"),
                Pose3d.CODEC.parse(NbtOps.INSTANCE, tag.get("pose")).getOrThrow(),
                tag.getBoolean("outdated"),
                tag.contains("model") ? tag.getByteArray("model") : null,
                new Vector3d(tag.getDouble("center_x"), tag.getDouble("center_y"), tag.getDouble("center_z")),
                tag.getDouble("radius"),
                tag.getList("parts", Tag.TAG_COMPOUND).stream()
                        .map(part -> partFromTag((CompoundTag) part))
                        .toList());
    }

    private static LodPartMotion partFromTag(CompoundTag tag) {
        return new LodPartMotion(
                ExtraCodecs.VECTOR3F.parse(NbtOps.INSTANCE, tag.get("position")).getOrThrow(),
                ExtraCodecs.QUATERNIONF.parse(NbtOps.INSTANCE, tag.get("rotation")).getOrThrow(),
                ExtraCodecs.VECTOR3F.parse(NbtOps.INSTANCE, tag.get("spin")).getOrThrow());
    }
}
