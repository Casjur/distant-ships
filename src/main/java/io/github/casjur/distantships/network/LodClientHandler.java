package io.github.casjur.distantships.network;

import net.neoforged.neoforge.network.handling.IPayloadContext;

/** What a client does with the messages from the server. Does nothing unless a method is overridden. */
public interface LodClientHandler {
    default void onSubLevel(LodSubLevelPayload payload, IPayloadContext context) {}

    default void onModel(LodModelPayload payload, IPayloadContext context) {}

    default void onPoses(LodPosesPayload payload, IPayloadContext context) {}

    default void onParts(LodPartsPayload payload, IPayloadContext context) {}

    default void onRemove(LodRemovePayload payload, IPayloadContext context) {}

    default void onClear(LodClearPayload payload, IPayloadContext context) {}
}
