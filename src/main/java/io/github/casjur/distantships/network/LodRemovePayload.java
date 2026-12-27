package io.github.casjur.distantships.network;

import io.github.casjur.distantships.DistantShips;
import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Tells a client to forget models, because the sub-levels are gone or too far away. */
public record LodRemovePayload(List<Integer> networkIds) implements CustomPacketPayload {
    public static final Type<LodRemovePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(DistantShips.MODID, "remove"));
    public static final StreamCodec<ByteBuf, LodRemovePayload> STREAM_CODEC = ByteBufCodecs.VAR_INT
            .apply(ByteBufCodecs.list()).map(LodRemovePayload::new, LodRemovePayload::networkIds);

    @Override
    public Type<LodRemovePayload> type() {
        return TYPE;
    }
}
