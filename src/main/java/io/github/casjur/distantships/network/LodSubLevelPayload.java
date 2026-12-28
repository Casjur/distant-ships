package io.github.casjur.distantships.network;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.ModelHash;
import io.netty.buffer.ByteBuf;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Tells a client about a new sub-level, or that one it already knows has another model or group. The client asks for
 * the model with a {@link LodRequestPayload} if it does not have it yet.
 *
 * @param subLevelId Sable's id of the sub-level
 * @param group      the same for all sub-levels that are connected to each other
 * @param motions    for the parts of the model
 */
public record LodSubLevelPayload(
        UUID subLevelId, UUID group, LodPose pose, ModelHash modelHash, List<LodPartMotion> motions)
        implements CustomPacketPayload {
    public static final Type<LodSubLevelPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(DistantShips.MODID, "sub_level"));
    public static final StreamCodec<ByteBuf, LodSubLevelPayload> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, LodSubLevelPayload::subLevelId,
            UUIDUtil.STREAM_CODEC, LodSubLevelPayload::group,
            LodPose.STREAM_CODEC, LodSubLevelPayload::pose,
            ModelHash.STREAM_CODEC, LodSubLevelPayload::modelHash,
            LodPartMotion.STREAM_CODEC.apply(ByteBufCodecs.list()), LodSubLevelPayload::motions,
            LodSubLevelPayload::new);

    @Override
    public Type<LodSubLevelPayload> type() {
        return TYPE;
    }
}
