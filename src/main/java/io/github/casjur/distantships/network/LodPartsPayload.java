package io.github.casjur.distantships.network;

import io.github.casjur.distantships.DistantShips;
import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Tells a client that parts of a sub-level move differently than before.
 *
 * @param motions for all parts, in the order of the model
 */
public record LodPartsPayload(int networkId, List<LodPartMotion> motions) implements CustomPacketPayload {
    public static final Type<LodPartsPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(DistantShips.MODID, "parts"));
    public static final StreamCodec<ByteBuf, LodPartsPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, LodPartsPayload::networkId,
            LodPartMotion.STREAM_CODEC.apply(ByteBufCodecs.list()), LodPartsPayload::motions,
            LodPartsPayload::new);

    @Override
    public Type<LodPartsPayload> type() {
        return TYPE;
    }
}
