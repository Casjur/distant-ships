package io.github.casjur.distantships.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * How a part of a sub-level moves, such as a propeller. Clients keep it turning until they hear otherwise.
 *
 * @param position the point that the part turns around, measured from the origin of the body
 * @param rotation relative to the body
 * @param spin     the axis that the part turns around, as long as the speed in radians per second
 */
public record LodPartMotion(Vector3fc position, Quaternionfc rotation, Vector3fc spin) {
    public static final StreamCodec<ByteBuf, LodPartMotion> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VECTOR3F, motion -> new Vector3f(motion.position),
            ByteBufCodecs.QUATERNIONF, motion -> new Quaternionf(motion.rotation),
            ByteBufCodecs.VECTOR3F, motion -> new Vector3f(motion.spin),
            LodPartMotion::new);

    /** Returns the rotation after a number of seconds. */
    public Quaternionf rotationAfter(double seconds) {
        float speed = spin.length();
        if (speed == 0) {
            return new Quaternionf(rotation);
        }
        // Whole turns do not matter, and leaving them out keeps the angle precise.
        float angle = (float) (speed * seconds % (2 * Math.PI));
        return new Quaternionf().rotateAxis(angle, spin.x() / speed, spin.y() / speed, spin.z() / speed).mul(rotation);
    }
}
