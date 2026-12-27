package io.github.casjur.distantships.network;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.LodModelCodec;
import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Tells a client about a new sub-level, or gives it a new model for one it already has.
 *
 * @param subLevelId Sable's id of the sub-level
 * @param model      the model, encoded by {@link LodModelCodec}
 */
public record LodModelPayload(UUID subLevelId, LodPose pose, byte[] model) implements CustomPacketPayload {
    public static final Type<LodModelPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(DistantShips.MODID, "model"));
    public static final StreamCodec<ByteBuf, LodModelPayload> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, LodModelPayload::subLevelId,
            LodPose.STREAM_CODEC, LodModelPayload::pose,
            ByteBufCodecs.byteArray(LodModelCodec.MAX_BYTES), LodModelPayload::model,
            LodModelPayload::new);

    @Override
    public Type<LodModelPayload> type() {
        return TYPE;
    }
}
