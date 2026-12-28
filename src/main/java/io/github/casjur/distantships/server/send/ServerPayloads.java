package io.github.casjur.distantships.server.send;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.network.LodPayloads;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** A dedicated server has to know the messages to clients to send them, but never receives any of those. */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.DEDICATED_SERVER)
final class ServerPayloads {
    private ServerPayloads() {}

    @SubscribeEvent
    static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        LodPayloads.registerToClient(event, (payload, context) -> {}, (payload, context) -> {},
                (payload, context) -> {}, (payload, context) -> {}, (payload, context) -> {},
                (payload, context) -> {});
    }
}
