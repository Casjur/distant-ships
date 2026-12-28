package io.github.casjur.distantships.server;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.server.record.KnownSubLevel;
import io.github.casjur.distantships.server.record.ReloadResult;
import io.github.casjur.distantships.server.record.SubLevelRecorder;
import io.github.casjur.distantships.server.record.SubLevelStore;
import io.github.casjur.distantships.server.send.LodSender;
import java.util.Collection;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * Commands for operators:
 *
 * <ul>
 *   <li>{@code /distantships status} tells what the server remembers about the level they are in, and how much time
 *       that takes.
 *   <li>{@code /distantships reload} compares everything with Sable again, and sends it to all players.
 * </ul>
 */
@EventBusSubscriber(modid = DistantShips.MODID)
final class ServerCommands {
    private ServerCommands() {}

    @SubscribeEvent
    static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(DistantShips.MODID)
                .then(Commands.literal("status")
                        .requires(source -> source.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(context -> showStatus(context.getSource())))
                .then(Commands.literal("reload")
                        .requires(source -> source.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(context -> reload(context.getSource()))));
    }

    private static int showStatus(CommandSourceStack source) {
        SubLevelStore store = SubLevelStore.get(source.getLevel());
        Collection<KnownSubLevel> known = store.subLevels();
        long groups = known.stream().map(KnownSubLevel::group).distinct().count();
        long bytes = known.stream().mapToLong(subLevel -> subLevel.model() == null ? 0 : subLevel.model().length).sum();
        source.sendSuccess(() -> Component.translatable("commands.distantships.status",
                known.size(), store.loadedCount(), groups, Math.ceilDiv(bytes, 1024)), false);
        double wholeTick = source.getServer().getAverageTickTimeNanos() / 1e6;
        source.sendSuccess(() -> Component.translatable("commands.distantships.status.cost",
                milliseconds(ServerCost.average()), milliseconds(ServerCost.highest()),
                milliseconds(wholeTick)), false);
        return known.size();
    }

    private static int reload(CommandSourceStack source) {
        int started = 0;
        for (ServerLevel level : source.getServer().getAllLevels()) {
            String name = level.dimension().location().toString();
            CompletableFuture<ReloadResult> reload = SubLevelRecorder.reload(level);
            if (reload == null) {
                source.sendFailure(Component.translatable("commands.distantships.reload.busy", name));
                continue;
            }
            started++;
            reload.whenComplete((result, error) -> {
                if (error != null) {
                    source.sendFailure(Component.translatable("commands.distantships.reload.failed", name));
                } else {
                    source.sendSuccess(() -> Component.translatable("commands.distantships.reload.done", name,
                            result.found(), result.forgotten()), true);
                }
            });
        }
        LodSender.startOver();
        return started;
    }

    private static String milliseconds(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
