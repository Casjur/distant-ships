package io.github.casjur.distantships.server;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.network.LodPayloads;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** A dedicated server has to know the messages to send them, but never receives any. */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.DEDICATED_SERVER)
final class ServerPayloads {
    private ServerPayloads() {}

    @SubscribeEvent
    static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        LodPayloads.register(event, (payload, context) -> {}, (payload, context) -> {}, (payload, context) -> {},
                (payload, context) -> {});
    }
}
