package io.github.casjur.distantships.gametest;

import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider;
import dev.ryanhcode.sable.api.physics.mass.MassTracker;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.physics.floating_block.FloatingClusterContainer;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** A bar of 5 wooden planks that turns around the x axis, like the contraption of a propeller. */
final class TestPropeller implements KinematicContraption {
    private final Vector3dc center;
    private final MassTracker mass;
    /** In radians. */
    double turnPerTick;

    /** @param center the point that it turns around, in the coordinates of Sable's plot */
    TestPropeller(Vector3dc center) {
        this.center = center;
        BoundingBox3i bounds = new BoundingBox3i();
        sable$getLocalBounds(bounds);
        mass = MassTracker.build(sable$blockGetter(), bounds);
    }

    @Override
    public void sable$getLocalBounds(BoundingBox3i bounds) {
        bounds.set(0, -2, 0, 0, 2, 0);
    }

    @Override
    public BlockGetter sable$blockGetter() {
        return new BlockGetter() {
            @Override
            public BlockEntity getBlockEntity(BlockPos pos) {
                return null;
            }

            @Override
            public BlockState getBlockState(BlockPos pos) {
                boolean isInside = pos.getX() == 0 && Math.abs(pos.getY()) <= 2 && pos.getZ() == 0;
                return isInside ? Blocks.OAK_PLANKS.defaultBlockState() : Blocks.AIR.defaultBlockState();
            }

            @Override
            public FluidState getFluidState(BlockPos pos) {
                return getBlockState(pos).getFluidState();
            }

            @Override
            public int getHeight() {
                return 5;
            }

            @Override
            public int getMinBuildHeight() {
                return -2;
            }
        };
    }

    @Override
    public MassTracker sable$getMassTracker() {
        return mass;
    }

    @Override
    public Vector3dc sable$getPosition(double partialTick) {
        return new Vector3d(center);
    }

    @Override
    public Quaterniond sable$getOrientation(double partialTick) {
        return new Quaterniond().rotateX(turnPerTick * partialTick);
    }

    @Override
    public Map<BlockPos, BlockSubLevelLiftProvider.LiftProviderContext> sable$liftProviders() {
        return Map.of();
    }

    @Override
    public FloatingClusterContainer sable$getFloatingClusterContainer() {
        return new FloatingClusterContainer();
    }

    @Override
    public boolean sable$shouldCollide() {
        return false;
    }

    @Override
    public boolean sable$isValid() {
        return true;
    }
}
