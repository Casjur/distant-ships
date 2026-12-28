package io.github.casjur.distantships.server.record;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import io.github.casjur.distantships.DistantShips;
import javax.annotation.Nullable;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * {@code /loadtest} measures what the mod costs with many players. See {@code testworld/README.md}. This is not part of
 * the released mod.
 */
@EventBusSubscriber(modid = DistantShips.MODID)
final class LoadTestCommand {
    private static final int UNTIL_STOPPED = Integer.MAX_VALUE;

    @Nullable
    private static LoadTest current;
    private static long tickStart;

    private LoadTestCommand() {}

    @SubscribeEvent
    static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("loadtest")
                .requires(source -> source.hasPermission(Commands.LEVEL_OWNERS))
                .then(Commands.literal("start")
                        .then(Commands.argument("players", IntegerArgumentType.integer(1, 200))
                                .then(Commands.argument("sub_levels", IntegerArgumentType.integer(0, 100_000))
                                        .then(Commands.argument("moving", IntegerArgumentType.integer(0, 10_000))
                                                .executes(context -> start(context, UNTIL_STOPPED))
                                                .then(Commands.argument("seconds", IntegerArgumentType.integer(1))
                                                        .executes(context -> start(context, IntegerArgumentType
                                                                .getInteger(context, "seconds"))))))))
                .then(Commands.literal("stop").executes(context -> stop(context.getSource()))));
    }

    private static int start(CommandContext<CommandSourceStack> context, int seconds) {
        if (current != null) {
            context.getSource().sendFailure(Component.literal("There already is a load test"));
            return 0;
        }
        current = new LoadTest(context.getSource().getServer(), IntegerArgumentType.getInteger(context, "players"),
                IntegerArgumentType.getInteger(context, "sub_levels"),
                IntegerArgumentType.getInteger(context, "moving"), seconds);
        return 1;
    }

    private static int stop(CommandSourceStack source) {
        if (current == null) {
            source.sendFailure(Component.literal("There is no load test"));
            return 0;
        }
        stop();
        return 1;
    }

    private static void stop() {
        if (current != null) {
            current.stop();
            current = null;
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void beforeServerTick(ServerTickEvent.Pre event) {
        tickStart = System.nanoTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    static void afterServerTick(ServerTickEvent.Post event) {
        if (current != null) {
            current.tick(System.nanoTime() - tickStart);
            if (current.isFinished()) {
                stop();
            }
        }
    }

    @SubscribeEvent
    static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (current != null && event.getEntity() instanceof ServerPlayer player) {
            current.showTo(player);
        }
    }

    /** The sub-levels that were made up must not be saved. */
    @SubscribeEvent
    static void onServerStopping(ServerStoppingEvent event) {
        stop();
    }
}
