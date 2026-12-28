package io.github.casjur.distantships.server.record;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.ryanhcode.sable.companion.math.Pose3d;
import io.github.casjur.distantships.network.LodPartMotion;
import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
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
    private static final Codec<List<LodPartMotion>> PARTS_CODEC = RecordCodecBuilder.<LodPartMotion>create(
            instance -> instance.group(
                    ExtraCodecs.VECTOR3F.fieldOf("position").forGetter(motion -> new Vector3f(motion.position())),
                    ExtraCodecs.QUATERNIONF.fieldOf("rotation").forGetter(motion -> new Quaternionf(motion.rotation())),
                    ExtraCodecs.VECTOR3F.fieldOf("spin").forGetter(motion -> new Vector3f(motion.spin()))
            ).apply(instance, LodPartMotion::new)).listOf();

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
            tag.put("parts", PARTS_CODEC.encodeStart(NbtOps.INSTANCE, partMotions).getOrThrow());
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
                tag.contains("parts")
                        ? PARTS_CODEC.parse(NbtOps.INSTANCE, tag.get("parts")).getOrThrow() : List.of());
    }
}
