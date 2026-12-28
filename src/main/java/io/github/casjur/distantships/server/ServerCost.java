package io.github.casjur.distantships.server;

import io.github.casjur.distantships.DistantShips;
import java.util.Arrays;
import java.util.concurrent.atomic.LongAdder;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Keeps track of how much time this mod takes from the server thread, so server owners can check it at any time.
 * Everything that this mod does on that thread has to be measured.
 */
public final class ServerCost {
    private static final int TICKS = 60 * 20;

    /** The nanoseconds in each of the last ticks. The oldest one is replaced first. */
    private static final long[] LAST_TICKS = new long[TICKS];
    private static int ticks;
    private static long thisTick;
    private static long total;
    private static final LongAdder BACKGROUND = new LongAdder();

    private ServerCost() {}

    /** @param start the value of {@link System#nanoTime} when the work started. Only for the server thread. */
    public static void addSince(long start) {
        long time = System.nanoTime() - start;
        thisTick += time;
        total += time;
    }

    /** The same for work on other threads. */
    public static void addBackgroundSince(long start) {
        BACKGROUND.add(System.nanoTime() - start);
    }

    /** All nanoseconds on the server thread since the game started. */
    public static long total() {
        return total;
    }

    /** All nanoseconds on other threads since the game started, except for making models. */
    public static long backgroundTotal() {
        return BACKGROUND.sum();
    }

    /** The average milliseconds for each tick in the last minute. */
    static double average() {
        return Arrays.stream(LAST_TICKS).sum() / 1e6 / Math.clamp(ticks, 1, TICKS);
    }

    /** The most milliseconds in one tick in the last minute. */
    static double highest() {
        return Arrays.stream(LAST_TICKS).max().orElse(0) / 1e6;
    }

    @EventBusSubscriber(modid = DistantShips.MODID)
    private static final class Events {
        @SubscribeEvent(priority = EventPriority.LOWEST)
        static void onServerTick(ServerTickEvent.Post event) {
            LAST_TICKS[ticks % TICKS] = thisTick;
            ticks++;
            thisTick = 0;
        }

        @SubscribeEvent
        static void onServerStopped(ServerStoppedEvent event) {
            Arrays.fill(LAST_TICKS, 0);
            ticks = 0;
            thisTick = 0;
        }
    }
}
