package io.github.casjur.distantships.client;

import io.github.casjur.distantships.network.LodPose;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/** Turns the few position updates from the server into smooth movement. */
final class LodMotion {
    /** The time between updates from the server is within this range while something moves. */
    private static final long MIN_MILLIS = 500;
    private static final long MAX_MILLIS = 2500;
    /** Nothing flies this far between two updates, so it was teleported. */
    private static final double MAX_BLOCKS = 500;

    private final Vector3d fromCenter = new Vector3d();
    private final Quaternionf fromRotation = new Quaternionf();
    private LodPose target;
    private int moves;
    private long startMillis;
    private long durationMillis = MIN_MILLIS;

    LodMotion(LodPose pose, long nowMillis) {
        target = pose;
        startMillis = nowMillis;
        fromCenter.set(pose.center());
        fromRotation.set(pose.rotation());
    }

    /** Starts moving from where the model is now to a new pose, in the time that the previous update took. */
    void moveTo(LodPose pose, long nowMillis) {
        Vector3d center = center(nowMillis);
        Quaternionf rotation = rotation(nowMillis);
        boolean isTeleported = center.distance(pose.center()) > MAX_BLOCKS;
        fromCenter.set(isTeleported ? pose.center() : center);
        fromRotation.set(isTeleported ? pose.rotation() : rotation);
        long sinceLast = nowMillis - startMillis;
        // After a long time without updates, the model stood still, which says nothing about the next update.
        durationMillis = sinceLast > MAX_MILLIS ? MIN_MILLIS : Math.max(sinceLast, MIN_MILLIS);
        startMillis = nowMillis;
        target = pose;
        moves++;
    }

    /** Goes up with every movement. */
    int moves() {
        return moves;
    }

    /** Returns how long ago the last movement started. Huge if there never was any. */
    long millisSinceMove(long nowMillis) {
        return moves == 0 ? Long.MAX_VALUE : nowMillis - startMillis;
    }

    Vector3d center(long nowMillis) {
        return fromCenter.lerp(target.center(), progress(nowMillis), new Vector3d());
    }

    Quaternionf rotation(long nowMillis) {
        return fromRotation.slerp(target.rotation(), progress(nowMillis), new Quaternionf());
    }

    private float progress(long nowMillis) {
        return Mth.clamp((float) (nowMillis - startMillis) / durationMillis, 0, 1);
    }
}
