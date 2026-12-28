package io.github.casjur.distantships.network;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.HandlerThread;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Registers the messages between the server and the client. The client and the dedicated server each register the ones
 * to the client themselves, because only the client has code to handle them.
 */
public final class LodPayloads {
    /** Change this when the messages change. A client with another version can join, but gets no models. */
    private static final String VERSION = "7";

    private LodPayloads() {}

    public static void registerToClient(
            RegisterPayloadHandlersEvent event,
            IPayloadHandler<LodSubLevelPayload> subLevelHandler,
            IPayloadHandler<LodModelPayload> modelHandler,
            IPayloadHandler<LodPosesPayload> posesHandler,
            IPayloadHandler<LodPartsPayload> partsHandler,
            IPayloadHandler<LodRemovePayload> removeHandler,
            IPayloadHandler<LodClearPayload> clearHandler) {
        PayloadRegistrar registrar = registrar(event);
        registrar.playToClient(LodSubLevelPayload.TYPE, LodSubLevelPayload.STREAM_CODEC, subLevelHandler);
        registrar.playToClient(LodModelPayload.TYPE, LodModelPayload.STREAM_CODEC, modelHandler);
        registrar.playToClient(LodPosesPayload.TYPE, LodPosesPayload.STREAM_CODEC, posesHandler);
        registrar.playToClient(LodPartsPayload.TYPE, LodPartsPayload.STREAM_CODEC, partsHandler);
        registrar.playToClient(LodRemovePayload.TYPE, LodRemovePayload.STREAM_CODEC, removeHandler);
        registrar.playToClient(LodClearPayload.TYPE, LodClearPayload.STREAM_CODEC, clearHandler);
    }

    /** @param requestHandler called on a network thread, because there is no need to bother the server thread */
    public static void registerToServer(
            RegisterPayloadHandlersEvent event, IPayloadHandler<LodRequestPayload> requestHandler) {
        registrar(event)
                .executesOn(HandlerThread.NETWORK)
                .playToServer(LodRequestPayload.TYPE, LodRequestPayload.STREAM_CODEC, requestHandler);
    }

    /** Optional, so that players without the mod can still join. */
    private static PayloadRegistrar registrar(RegisterPayloadHandlersEvent event) {
        return event.registrar(VERSION).optional();
    }
}
