package io.github.casjur.distantships.client;

import io.github.casjur.distantships.network.LodPartMotion;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A part of a model that moves separately, such as a propeller. */
final class DistantPart {
    /** How long it takes to go over to a new motion. As long as there is between two updates. */
    private static final double CHANGE_MILLIS = 500;

    private final LodPiece piece;
    private LodPartMotion motion;
    private long startMillis;
    private Vector3f startPosition;
    private Quaternionf startRotation;

    DistantPart(LodPiece piece, LodPartMotion motion, long nowMillis) {
        this.piece = piece;
        this.motion = motion;
        this.startMillis = nowMillis;
        this.startPosition = new Vector3f(motion.position());
        this.startRotation = new Quaternionf(motion.rotation());
    }

    LodPiece piece() {
        return piece;
    }

    /** Goes over to another motion, without a visible jump. */
    void changeTo(LodPartMotion newMotion, long nowMillis) {
        Vector3f position = position(nowMillis);
        Quaternionf rotation = rotation(nowMillis);
        boolean keepsTurning = newMotion.spin().length() > 0;
        // The exact angle of something that keeps turning does not matter, so go on from the angle it has now.
        motion = keepsTurning ? new LodPartMotion(newMotion.position(), rotation, newMotion.spin()) : newMotion;
        startMillis = nowMillis;
        startPosition = position;
        startRotation = rotation;
    }

    /** The point that the part turns around, measured from the origin of the body. */
    Vector3f position(long nowMillis) {
        return startPosition.lerp(motion.position(), progress(nowMillis), new Vector3f());
    }

    /**
     * The rotation relative to the body.
     *
     * @param isTurning whether parts that keep turning should do so
     */
    Quaternionf rotation(long nowMillis, boolean isTurning) {
        if (!isTurning && motion.spin().length() > 0) {
            return new Quaternionf(motion.rotation());
        }
        return rotation(nowMillis);
    }

    private Quaternionf rotation(long nowMillis) {
        Quaternionf target = motion.rotationAfter((nowMillis - startMillis) / 1000.0);
        return motion.spin().length() > 0 ? target : startRotation.slerp(target, progress(nowMillis), target);
    }

    private float progress(long nowMillis) {
        return (float) Mth.clamp((nowMillis - startMillis) / CHANGE_MILLIS, 0, 1);
    }
}
