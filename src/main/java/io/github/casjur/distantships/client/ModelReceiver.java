package io.github.casjur.distantships.client;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.ModelHash;
import io.github.casjur.distantships.network.LodClearPayload;
import io.github.casjur.distantships.network.LodClientHandler;
import io.github.casjur.distantships.network.LodModelPayload;
import io.github.casjur.distantships.network.LodPartsPayload;
import io.github.casjur.distantships.network.LodPayloads;
import io.github.casjur.distantships.network.LodPose;
import io.github.casjur.distantships.network.LodPosesPayload;
import io.github.casjur.distantships.network.LodRemovePayload;
import io.github.casjur.distantships.network.LodRequestPayload;
import io.github.casjur.distantships.network.LodSubLevelPayload;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Handles the messages from the server, and asks it for the models that are not on the disk. */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.CLIENT)
final class ModelReceiver implements LodClientHandler {
    /** The network ids of models that the server still has to be asked for. */
    private static final IntList REQUESTS = new IntArrayList();

    private static final ModelCache CACHE =
            new ModelCache(FMLPaths.GAMEDIR.get().resolve(DistantShips.MODID).resolve("models"),
                    () -> ClientConfig.CACHE_MEGABYTES.get() * 1024L * 1024);

    private ModelReceiver() {}

    @SubscribeEvent
    static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        LodPayloads.registerToClient(event, new ModelReceiver());
    }

    static void clearRequests() {
        REQUESTS.clear();
    }

    /** The server only has to send models over a real connection, so the host of a world does not need the cache. */
    @SubscribeEvent
    static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        if (!event.getConnection().isMemoryConnection()) {
            CACHE.clean();
        }
    }

    @Override
    public void onSubLevel(LodSubLevelPayload payload, IPayloadContext context) {
        LodPose pose = payload.pose();
        DistantModel model = DistantModels.find(pose.networkId());
        if (model == null) {
            model = new DistantModel(payload.subLevelId(), payload.group(), pose, Util.getMillis());
            DistantModels.add(pose.networkId(), model);
        } else {
            model.setGroup(payload.group());
            model.motion().moveTo(pose, Util.getMillis());
        }
        if (model.hasReceived(payload.modelHash())) {
            model.changePartMotions(payload.motions(), Util.getMillis());
        } else {
            findModel(pose.networkId(), model, payload, context.connection().isMemoryConnection());
        }
    }

    /** Uses the model from the disk, or asks the server for it. */
    private static void findModel(
            int networkId, DistantModel target, LodSubLevelPayload payload, boolean isMemoryConnection) {
        int request = target.startModel(payload.modelHash(), payload.motions());
        if (isMemoryConnection) {
            REQUESTS.add(networkId);
            return;
        }
        CACHE.read(payload.modelHash()).thenAcceptAsync(bytes -> {
            // The sub-level may have been removed or changed in the meantime.
            if (DistantModels.find(networkId) == target && target.isCurrent(request)) {
                if (bytes == null) {
                    REQUESTS.add(networkId);
                } else {
                    ModelLoader.load(networkId, target, bytes);
                }
            }
        }, Minecraft.getInstance());
    }

    @SubscribeEvent
    static void onClientTick(ClientTickEvent.Post event) {
        if (!REQUESTS.isEmpty() && ClientConfig.SHOW.get()) {
            IntList next = REQUESTS.subList(0, Math.min(REQUESTS.size(), LodRequestPayload.MAX_IDS));
            PacketDistributor.sendToServer(new LodRequestPayload(List.copyOf(next)));
            next.clear();
        }
    }

    @Override
    public void onModel(LodModelPayload payload, IPayloadContext context) {
        DistantModel target = DistantModels.find(payload.networkId());
        ModelHash hash = ModelHash.of(payload.model());
        if (target != null && target.isWaitingFor(hash)) {
            ModelLoader.load(payload.networkId(), target, payload.model());
            if (!context.connection().isMemoryConnection()) {
                CACHE.write(hash, payload.model());
            }
        }
    }

    @Override
    public void onPoses(LodPosesPayload payload, IPayloadContext context) {
        for (LodPose pose : payload.poses()) {
            DistantModel model = DistantModels.find(pose.networkId());
            if (model != null) {
                model.motion().moveTo(pose, Util.getMillis());
            }
        }
    }

    @Override
    public void onParts(LodPartsPayload payload, IPayloadContext context) {
        DistantModel model = DistantModels.find(payload.networkId());
        if (model != null) {
            model.changePartMotions(payload.motions(), Util.getMillis());
        }
    }

    @Override
    public void onRemove(LodRemovePayload payload, IPayloadContext context) {
        for (int networkId : payload.networkIds()) {
            DistantModels.remove(networkId);
        }
    }

    @Override
    public void onClear(LodClearPayload payload, IPayloadContext context) {
        DistantModels.clear();
    }
}
