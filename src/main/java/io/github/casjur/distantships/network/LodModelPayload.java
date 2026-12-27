package io.github.casjur.distantships.network;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.LodModelCodec;
import io.netty.buffer.ByteBuf;
import java.util.List;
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
 * @param group      the same for all sub-levels that are connected to each other
 * @param model      the model, encoded by {@link LodModelCodec}
 * @param motions    for the parts of the model
 */
public record LodModelPayload(UUID subLevelId, UUID group, LodPose pose, byte[] model, List<LodPartMotion> motions)
        implements CustomPacketPayload {
    public static final Type<LodModelPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(DistantShips.MODID, "model"));
    public static final StreamCodec<ByteBuf, LodModelPayload> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, LodModelPayload::subLevelId,
            UUIDUtil.STREAM_CODEC, LodModelPayload::group,
            LodPose.STREAM_CODEC, LodModelPayload::pose,
            ByteBufCodecs.byteArray(LodModelCodec.MAX_BYTES), LodModelPayload::model,
            LodPartMotion.STREAM_CODEC.apply(ByteBufCodecs.list()), LodModelPayload::motions,
            LodModelPayload::new);

    @Override
    public Type<LodModelPayload> type() {
        return TYPE;
    }
}
