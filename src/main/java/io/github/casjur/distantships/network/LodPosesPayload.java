package io.github.casjur.distantships.network;

import io.github.casjur.distantships.DistantShips;
import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Moves models that the client already has. */
public record LodPosesPayload(List<LodPose> poses) implements CustomPacketPayload {
    public static final Type<LodPosesPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(DistantShips.MODID, "poses"));
    public static final StreamCodec<ByteBuf, LodPosesPayload> STREAM_CODEC =
            LodPose.STREAM_CODEC.apply(ByteBufCodecs.list()).map(LodPosesPayload::new, LodPosesPayload::poses);

    @Override
    public Type<LodPosesPayload> type() {
        return TYPE;
    }
}
