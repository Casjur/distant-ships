package io.github.casjur.distantships.client;

import io.github.casjur.distantships.DistantShips;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.Collection;
import javax.annotation.Nullable;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** The distant sub-levels that this client knows about. Only use it on the render thread. */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.CLIENT)
final class DistantModels {
    /** By network id. */
    private static final Int2ObjectMap<DistantModel> MODELS = new Int2ObjectOpenHashMap<>();

    private DistantModels() {}

    static Collection<DistantModel> all() {
        return MODELS.values();
    }

    /** Returns null if it was removed, or if the server did not tell about it. */
    @Nullable
    static DistantModel find(int networkId) {
        return MODELS.get(networkId);
    }

    static void add(int networkId, DistantModel model) {
        MODELS.put(networkId, model);
    }

    static void remove(int networkId) {
        DistantModel model = MODELS.remove(networkId);
        if (model != null) {
            model.close();
        }
    }

    static void clear() {
        MODELS.values().forEach(DistantModel::close);
        MODELS.clear();
        ModelReceiver.clearRequests();
        DistantModelRenderer.clear();
    }

    @SubscribeEvent
    static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel) {
            clear();
        }
    }

    /** Resource packs change the colours of blocks, and where their textures are. */
    @SubscribeEvent
    static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> MODELS.forEach((networkId, model) -> {
            if (model.encodedModel() != null && !model.isWaiting()) {
                ModelLoader.load(networkId, model, model.encodedModel());
            }
        }));
    }
}
