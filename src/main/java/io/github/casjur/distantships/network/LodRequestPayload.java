package io.github.casjur.distantships.network;

import io.github.casjur.distantships.DistantShips;
import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Asks the server for the models of sub-levels that it told the client about. */
public record LodRequestPayload(List<Integer> networkIds) implements CustomPacketPayload {
    /** Larger messages are refused. */
    public static final int MAX_IDS = 1024;

    public static final Type<LodRequestPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(DistantShips.MODID, "request"));
    public static final StreamCodec<ByteBuf, LodRequestPayload> STREAM_CODEC = ByteBufCodecs.VAR_INT
            .apply(ByteBufCodecs.list(MAX_IDS)).map(LodRequestPayload::new, LodRequestPayload::networkIds);

    @Override
    public Type<LodRequestPayload> type() {
        return TYPE;
    }
}
