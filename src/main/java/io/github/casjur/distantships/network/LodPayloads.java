package io.github.casjur.distantships.network;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Registers the messages from the server to the client. The client and the dedicated server each call this
 * themselves, because only the client has code to handle them.
 */
public final class LodPayloads {
    /** Change this when the messages change. A client with another version can join, but gets no models. */
    private static final String VERSION = "4";

    private LodPayloads() {}

    public static void register(
            RegisterPayloadHandlersEvent event,
            IPayloadHandler<LodModelPayload> modelHandler,
            IPayloadHandler<LodPosesPayload> posesHandler,
            IPayloadHandler<LodPartsPayload> partsHandler,
            IPayloadHandler<LodRemovePayload> removeHandler) {
        // Optional, so that players without the mod can still join.
        PayloadRegistrar registrar = event.registrar(VERSION).optional();
        registrar.playToClient(LodModelPayload.TYPE, LodModelPayload.STREAM_CODEC, modelHandler);
        registrar.playToClient(LodPosesPayload.TYPE, LodPosesPayload.STREAM_CODEC, posesHandler);
        registrar.playToClient(LodPartsPayload.TYPE, LodPartsPayload.STREAM_CODEC, partsHandler);
        registrar.playToClient(LodRemovePayload.TYPE, LodRemovePayload.STREAM_CODEC, removeHandler);
    }
}
