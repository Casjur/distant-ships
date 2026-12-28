package io.github.casjur.distantships.client.mesh;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.LodBlock;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.data.ModelData;

/**
 * Gives the model of a block. Safe to use on any thread.
 *
 * <p>Create replaces the models of shafts and cogwheels by empty ones, because their block entities draw them while
 * they turn. Those get the model that they had before that.
 */
@EventBusSubscriber(modid = DistantShips.MODID, value = Dist.CLIENT)
final class BlockShapes {
    /** The original models of blocks for which a mod has replaced them. */
    private static volatile Map<ModelResourceLocation, BakedModel> replacedModels = Map.of();

    private static final Map<BlockState, BakedModel> SHAPES = new ConcurrentHashMap<>();

    private BlockShapes() {}

    static BakedModel get(LodBlock block) {
        BlockState state = block.state();
        return block.data() == null && state.hasBlockEntity()
                ? SHAPES.computeIfAbsent(state, BlockShapes::find)
                : Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
    }

    private static BakedModel find(BlockState state) {
        BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
        BakedModel original = replacedModels.get(BlockModelShaper.stateToModelLocation(state));
        return original != null && isEmpty(model, state) ? original : model;
    }

    private static boolean isEmpty(BakedModel model, BlockState state) {
        RandomSource random = RandomSource.create(0);
        for (Direction side : Direction.values()) {
            if (!model.getQuads(state, side, random, ModelData.EMPTY, null).isEmpty()) {
                return false;
            }
        }
        return model.getQuads(state, null, random, ModelData.EMPTY, null).isEmpty();
    }

    /** Runs before other mods replace models. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void beforeModelsAreReplaced(ModelEvent.ModifyBakingResult event) {
        replacedModels = new HashMap<>(event.getModels());
    }

    @SubscribeEvent
    static void onModelsLoaded(ModelEvent.BakingCompleted event) {
        Map<ModelResourceLocation, BakedModel> replaced = new HashMap<>(replacedModels);
        replaced.entrySet().removeIf(entry -> event.getModels().get(entry.getKey()) == entry.getValue());
        replacedModels = Map.copyOf(replaced);
        SHAPES.clear();
    }
}
