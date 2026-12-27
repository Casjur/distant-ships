package io.github.casjur.distantships.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.StreamCodec;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Where a model is, in about 20 bytes. Positions are rounded to 1/256 of a block.
 *
 * @param networkId the short id of the sub-level, only valid until the player leaves the level
 * @param center    the middle of the model in the level
 */
public record LodPose(int networkId, Vector3dc center, Quaternionfc rotation) {
    private static final double POSITION_STEPS = 256;

    public static final StreamCodec<ByteBuf, LodPose> STREAM_CODEC = StreamCodec.of(LodPose::write, LodPose::read);

    /** Returns the angle between the rotations of two poses, in radians. */
    public double angleTo(LodPose other) {
        double dot = rotation.x() * other.rotation.x() + rotation.y() * other.rotation.y()
                + rotation.z() * other.rotation.z() + rotation.w() * other.rotation.w();
        return 2 * Math.acos(Math.min(Math.abs(dot), 1));
    }

    private static void write(ByteBuf buffer, LodPose pose) {
        VarInt.write(buffer, pose.networkId);
        buffer.writeInt(toFixed(pose.center.x()));
        buffer.writeInt(toFixed(pose.center.y()));
        buffer.writeInt(toFixed(pose.center.z()));
        buffer.writeShort(Math.round(pose.rotation.x() * Short.MAX_VALUE));
        buffer.writeShort(Math.round(pose.rotation.y() * Short.MAX_VALUE));
        buffer.writeShort(Math.round(pose.rotation.z() * Short.MAX_VALUE));
        buffer.writeShort(Math.round(pose.rotation.w() * Short.MAX_VALUE));
    }

    private static LodPose read(ByteBuf buffer) {
        int networkId = VarInt.read(buffer);
        Vector3d center = new Vector3d(buffer.readInt(), buffer.readInt(), buffer.readInt()).div(POSITION_STEPS);
        Quaternionf rotation =
                new Quaternionf(buffer.readShort(), buffer.readShort(), buffer.readShort(), buffer.readShort());
        return new LodPose(networkId, center, rotation.normalize());
    }

    /** Covers about 8 million blocks in every direction. Positions beyond that are moved to the edge. */
    private static int toFixed(double coordinate) {
        return (int) Math.round(Math.clamp(coordinate * POSITION_STEPS, Integer.MIN_VALUE, Integer.MAX_VALUE));
    }
}
