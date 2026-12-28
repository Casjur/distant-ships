package io.github.casjur.distantships.network;

import io.github.casjur.distantships.DistantShips;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Tells a client to forget all sub-levels. This is the first message in every level, because messages about the
 * previous level can arrive after the client has left it, and the short ids mean something else there.
 */
public record LodClearPayload() implements CustomPacketPayload {
    public static final Type<LodClearPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(DistantShips.MODID, "clear"));
    public static final StreamCodec<ByteBuf, LodClearPayload> STREAM_CODEC = StreamCodec.unit(new LodClearPayload());

    @Override
    public Type<LodClearPayload> type() {
        return TYPE;
    }
}
