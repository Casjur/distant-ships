package io.github.casjur.distantships.network;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.LodModelCodec;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Gives a client a model that it asked for.
 *
 * @param model encoded by {@link LodModelCodec}
 */
public record LodModelPayload(int networkId, byte[] model) implements CustomPacketPayload {
    public static final Type<LodModelPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(DistantShips.MODID, "model"));
    public static final StreamCodec<ByteBuf, LodModelPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, LodModelPayload::networkId,
            ByteBufCodecs.byteArray(LodModelCodec.MAX_BYTES), LodModelPayload::model,
            LodModelPayload::new);

    @Override
    public Type<LodModelPayload> type() {
        return TYPE;
    }
}
