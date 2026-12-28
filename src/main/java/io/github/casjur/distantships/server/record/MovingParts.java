package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.plot.ServerLevelPlot;
import io.github.casjur.distantships.model.BlockSnapshot;
import io.github.casjur.distantships.network.LodPartMotion;
import io.github.casjur.distantships.server.ServerConfig;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * The parts of a loaded sub-level that move separately, such as propellers. Create calls these contraptions.
 *
 * @param origin the lowest corner of the body, in the coordinates of Sable's plot
 */
public record MovingParts(BlockPos origin, List<KinematicContraption> contraptions) {
    static final MovingParts NONE = new MovingParts(BlockPos.ZERO, List.of());

    /** Reading blocks takes time on the server thread, so there are limits. The largest parts go first. */
    private static final int MAX_PARTS = 32;
    private static final long MAX_BLOCKS = 50_000;

    private static final int TICKS_PER_SECOND = 20;
    /** Differences smaller than these are not worth sending. */
    private static final double MIN_MOVEMENT = 1.0 / 16;
    private static final double MIN_ROTATION = Math.toRadians(1);
    private static final double MIN_SPIN = 0.1;
    private static final double MIN_SPIN_CHANGE = 0.05;

    static MovingParts of(ServerSubLevel subLevel, BlockPos origin) {
        if (!ServerConfig.MOVING_PARTS.get()) {
            return NONE;
        }
        List<KinematicContraption> contraptions = ((ServerLevelPlot) subLevel.getPlot()).getContraptions().stream()
                .filter(contraption -> contraption.sable$isValid() && volume(contraption) <= MAX_BLOCKS)
                .sorted(Comparator.comparingLong(MovingParts::volume).reversed())
                .limit(MAX_PARTS)
                .toList();
        return new MovingParts(origin, contraptions);
    }

    /** Copies the blocks of each part. */
    List<BlockSnapshot> blocks() {
        return contraptions.stream()
                .map(contraption -> {
                    BoundingBox3i bounds = bounds(contraption);
                    return BlockSnapshot.of(contraption.sable$blockGetter(),
                            new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()),
                            new BlockPos(bounds.maxX(), bounds.maxY(), bounds.maxZ()));
                })
                .toList();
    }

    List<LodPartMotion> motions() {
        return contraptions.stream().map(this::motion).toList();
    }

    private LodPartMotion motion(KinematicContraption contraption) {
        Pose3d pose = contraption.sable$getLocalPose(new Pose3d(), 1);
        Vector3d position = pose.transformPosition(new Vector3d(0.5, 0.5, 0.5))
                .sub(origin.getX(), origin.getY(), origin.getZ());
        Vector3f spin = new Vector3f();
        if (contraption.sable$isValid()) {
            // The rotation from the previous tick to this one.
            Quaterniond turn = pose.orientation().mul(
                    contraption.sable$getOrientation(0).conjugate(), new Quaterniond());
            double sine = Math.sqrt(turn.x * turn.x + turn.y * turn.y + turn.z * turn.z);
            double speed = 2 * Math.atan2(sine, Math.abs(turn.w)) * TICKS_PER_SECOND;
            if (speed >= MIN_SPIN) {
                double scale = Math.copySign(speed / sine, turn.w);
                spin.set(turn.x * scale, turn.y * scale, turn.z * scale);
            }
        }
        return new LodPartMotion(new Vector3f().set(position), new Quaternionf(pose.orientation()), spin);
    }

    /** Returns the width of the space that each part turns in, in blocks. */
    List<Double> sizes() {
        return contraptions.stream()
                .map(contraption -> {
                    BoundingBox3i bounds = bounds(contraption);
                    // Everything is measured from the middle of block 0, 0, 0, which the part turns around.
                    double x = Math.max(0.5 - bounds.minX(), bounds.maxX() + 0.5);
                    double y = Math.max(0.5 - bounds.minY(), bounds.maxY() + 0.5);
                    double z = Math.max(0.5 - bounds.minZ(), bounds.maxZ() + 0.5);
                    return 2 * Math.sqrt(x * x + y * y + z * z);
                })
                .toList();
    }

    /**
     * Whether a part moves noticeably differently. For parts that keep turning, the exact angle does not matter.
     *
     * @param sizes   of the parts, see {@link #sizes}
     * @param minSize smaller parts than this are ignored
     */
    public static boolean isDifferent(
            List<LodPartMotion> oldMotions, List<LodPartMotion> newMotions, List<Double> sizes, double minSize) {
        if (oldMotions.size() != newMotions.size()) {
            return true;
        }
        for (int i = 0; i < oldMotions.size(); i++) {
            if (i < sizes.size() && sizes.get(i) < minSize) {
                continue;
            }
            LodPartMotion before = oldMotions.get(i);
            LodPartMotion after = newMotions.get(i);
            double spinChange = before.spin().distance(after.spin());
            if (before.position().distance(after.position()) > MIN_MOVEMENT
                    || spinChange > Math.max(MIN_SPIN, before.spin().length() * MIN_SPIN_CHANGE)
                    || (after.spin().length() == 0
                            && (before.spin().length() > 0 || angle(before, after) > MIN_ROTATION))) {
                return true;
            }
        }
        return false;
    }

    private static double angle(LodPartMotion before, LodPartMotion after) {
        return before.rotation().difference(after.rotation(), new Quaternionf()).normalize().angle();
    }

    private static long volume(KinematicContraption contraption) {
        BoundingBox3i bounds = bounds(contraption);
        return (long) (bounds.maxX() - bounds.minX() + 1) * (bounds.maxY() - bounds.minY() + 1)
                * (bounds.maxZ() - bounds.minZ() + 1);
    }

    private static BoundingBox3i bounds(KinematicContraption contraption) {
        BoundingBox3i bounds = new BoundingBox3i();
        contraption.sable$getLocalBounds(bounds);
        return bounds;
    }
}
