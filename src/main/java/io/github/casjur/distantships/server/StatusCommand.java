package io.github.casjur.distantships.server;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import io.github.casjur.distantships.DistantShips;
import java.util.Collection;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** {@code /distantships status} tells operators what the server remembers about the level they are in, and
 * how much time that takes. */
@EventBusSubscriber(modid = DistantShips.MODID)
final class StatusCommand {
    private StatusCommand() {}

    @SubscribeEvent
    static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(DistantShips.MODID)
                .then(Commands.literal("status")
                        .requires(source -> source.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(context -> showStatus(context.getSource()))));
    }

    private static int showStatus(CommandSourceStack source) {
        Collection<KnownSubLevel> known = SubLevelStore.get(source.getLevel()).all();
        ServerSubLevelContainer container = SubLevelContainer.getContainer(source.getLevel());
        long loaded = container == null ? 0
                : known.stream().filter(subLevel -> container.getSubLevel(subLevel.id()) != null).count();
        long groups = known.stream().map(KnownSubLevel::group).distinct().count();
        long bytes = known.stream().mapToLong(subLevel -> subLevel.model() == null ? 0 : subLevel.model().length).sum();
        source.sendSuccess(() -> Component.translatable("commands.distantships.status",
                known.size(), loaded, groups, Math.ceilDiv(bytes, 1024)), false);
        double wholeTick = source.getServer().getAverageTickTimeNanos() / 1e6;
        source.sendSuccess(() -> Component.translatable("commands.distantships.status.cost",
                milliseconds(ServerCost.average()), milliseconds(ServerCost.highest()), milliseconds(wholeTick)), false);
        return known.size();
    }

    private static String milliseconds(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
