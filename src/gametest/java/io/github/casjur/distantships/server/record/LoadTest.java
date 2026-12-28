package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import io.github.casjur.distantships.server.ServerCost;
import io.github.casjur.distantships.server.record.SimulatedPlayer.Route;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.random.RandomGenerator;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import org.joml.Vector3d;

/**
 * Simulated players who fly around the test world, with loaded sub-levels that move and many unloaded ones.
 *
 * <p>The unloaded ones are copies of real ones that only this mod knows about, because that is all the server does with
 * unloaded sub-levels. Clients show them like any other.
 */
final class LoadTest {
    /** The centers of the communities in the test world. */
    private static final int[][] COMMUNITIES =
            {{2600, -1800}, {-3100, 900}, {1500, 3300}, {-1900, -3300}, {4200, 1400}, {-4300, -2600}};
    private static final int HALF_WORLD = 5000;
    private static final int TICKS_BETWEEN_JOINS = 5;

    /** The moving sub-levels all make the same circles, so they do not hit each other. */
    private static final double MOVEMENT_RADIUS = 20;
    private static final double MOVEMENT_BLOCKS_PER_TICK = 0.4;

    private final MinecraftServer server;
    private final ServerLevel level;
    private final SubLevelStore store;
    private final int playerCount;
    private final int movingCount;
    private final int seconds;
    private final List<SimulatedPlayer> players = new ArrayList<>();
    private final List<UUID> madeUp = new ArrayList<>();
    private final ServerBossEvent bar =
            new ServerBossEvent(Component.empty(), BossEvent.BossBarColor.BLUE, BossEvent.BossBarOverlay.PROGRESS);
    private final List<String> results = new ArrayList<>();

    private Measurement measurement = new Measurement("Joining");
    private boolean isEveryoneReady;
    private int ticks;
    private double movementAngle;

    /** @param seconds how long to measure after everyone has their models */
    LoadTest(MinecraftServer server, int playerCount, int subLevelCount, int movingCount, int seconds) {
        this.server = server;
        this.level = server.overworld();
        this.store = SubLevelStore.get(level);
        this.playerCount = playerCount;
        this.movingCount = movingCount;
        this.seconds = seconds;
        addSubLevels(subLevelCount);
        server.getPlayerList().getPlayers().forEach(this::showTo);
    }

    void showTo(ServerPlayer player) {
        bar.addPlayer(player);
    }

    /** @param tickNanos how long the whole server took for this tick */
    void tick(long tickNanos) {
        int loaded = container().getAllSubLevels().size();
        measurement.add(tickNanos, loaded);
        if (ticks % TICKS_BETWEEN_JOINS == 0 && players.size() < playerCount) {
            int number = players.size() + 1;
            players.add(SimulatedPlayer.join(level, "loadtest_" + number, route(number), 2.4 * number));
        }
        players.forEach(SimulatedPlayer::tick);
        moveSubLevels();

        if (!isEveryoneReady && players.size() == playerCount && players.stream().allMatch(SimulatedPlayer::isReady)) {
            isEveryoneReady = true;
            finishMeasurement();
            measurement = new Measurement("Playing");
        }
        if (ticks % 20 == 0) {
            bar.setName(Component.literal(String.format(Locale.ROOT,
                    "%s: %d players, %d/%d ships | Server %.0f ms, mod %.3f ms",
                    measurement.name, players.size(), loaded, store.subLevels().size(),
                    server.getAverageTickTimeNanos() / 1e6, measurement.modMilliseconds())));
        }
        ticks++;
    }

    boolean isFinished() {
        return isEveryoneReady && measurement.seconds() >= seconds;
    }

    void stop() {
        finishMeasurement();
        players.forEach(SimulatedPlayer::leave);
        madeUp.forEach(store::forget);
        bar.removeAllPlayers();
        // This also writes them to the log.
        results.forEach(line -> server.getPlayerList().broadcastSystemMessage(Component.literal(line), false));
    }

    private void finishMeasurement() {
        long bytes = players.stream().mapToLong(SimulatedPlayer::takeReceivedBytes).sum();
        results.addAll(measurement.describe(bytes));
    }

    private ServerSubLevelContainer container() {
        return SubLevelContainer.getContainer(level);
    }

    /** Less than half are at spawn, about as many in communities, and some explore the world. */
    private static Route route(int number) {
        double y = 140 + 3 * (number % 40);
        int[] community = COMMUNITIES[number % COMMUNITIES.length];
        return switch (number % 7) {
            case 0, 1, 2 -> new Route(0, 0, y, 60 + 6 * (number % 40), number % 3 == 0 ? 0.05 : 0.4);
            case 3, 4, 5 -> new Route(community[0], community[1], y, 30 + 3 * (number % 40), 0.2);
            // As fast as with an elytra and rockets.
            default -> new Route(150 * (number % 20) - 1500, 100 * (number % 20) - 1000, y, 1500, 1.25);
        };
    }

    private void addSubLevels(int total) {
        RandomGenerator random = new SplittableRandom(1);
        List<KnownSubLevel> real = store.subLevels().stream().filter(known -> known.model() != null).toList();
        if (real.isEmpty()) {
            return;
        }
        while (store.subLevels().size() < total) {
            SavedSubLevel original = real.get(random.nextInt(real.size())).toSaved();
            UUID id = new UUID(random.nextLong(), random.nextLong());
            Pose3d pose = new Pose3d(original.pose());
            pose.position().set(randomPosition(random));
            store.add("loadtest", new SavedSubLevel(id, id, original.groupSize(), 0, pose, false,
                    makeUnique(original.model(), random), original.modelCenter(), original.modelRadius(),
                    original.partMotions()));
            madeUp.add(id);
        }
    }

    private static Vector3d randomPosition(RandomGenerator random) {
        double part = random.nextDouble();
        double y = random.nextDouble(100, 300);
        if (part > 0.85) {
            return new Vector3d(
                    random.nextDouble(-HALF_WORLD, HALF_WORLD), y, random.nextDouble(-HALF_WORLD, HALF_WORLD));
        }
        boolean isAtSpawn = part < 0.4;
        int[] center = isAtSpawn ? new int[] {0, 0} : COMMUNITIES[random.nextInt(COMMUNITIES.length)];
        double angle = random.nextDouble(2 * Math.PI);
        double distance = (isAtSpawn ? 400 : 250) * Math.sqrt(random.nextDouble());
        return new Vector3d(center[0] + distance * Math.cos(angle), y, center[1] + distance * Math.sin(angle));
    }

    /** Otherwise, clients would only have to receive the model of the original. Readers ignore the bytes at the end. */
    private static byte[] makeUnique(byte[] model, RandomGenerator random) {
        byte[] unique = Arrays.copyOf(model, model.length + Long.BYTES);
        ByteBuffer.wrap(unique).putLong(model.length, random.nextLong());
        return unique;
    }

    private void moveSubLevels() {
        double lastAngle = movementAngle;
        movementAngle += MOVEMENT_BLOCKS_PER_TICK / MOVEMENT_RADIUS;
        Vector3d movement = new Vector3d(Math.cos(movementAngle) - Math.cos(lastAngle), 0,
                Math.sin(movementAngle) - Math.sin(lastAngle)).mul(MOVEMENT_RADIUS);
        PhysicsPipeline pipeline = container().physicsSystem().getPipeline();
        List<ServerSubLevel> loaded = container().getAllSubLevels();
        for (ServerSubLevel subLevel : loaded.subList(0, Math.min(movingCount, loaded.size()))) {
            pipeline.teleport(subLevel, subLevel.logicalPose().position().add(movement, new Vector3d()),
                    subLevel.logicalPose().orientation());
        }
    }

    /** What happened since it was made. */
    private final class Measurement {
        private final String name;
        private final long start = System.nanoTime();
        private final long modStart = ServerCost.total();
        private final long backgroundStart = ServerCost.backgroundTotal();
        private final List<Long> serverTicks = new ArrayList<>();
        private final List<Long> modTicks = new ArrayList<>();
        private long modLast = modStart;
        private long loadedSum;

        private Measurement(String name) {
            this.name = name;
        }

        private void add(long serverNanos, int loaded) {
            serverTicks.add(serverNanos);
            modTicks.add(ServerCost.total() - modLast);
            modLast = ServerCost.total();
            loadedSum += loaded;
        }

        private double seconds() {
            return (System.nanoTime() - start) / 1e9;
        }

        private double modMilliseconds() {
            return (ServerCost.total() - modStart) / 1e6 / Math.max(1, modTicks.size());
        }

        private List<String> describe(long receivedBytes) {
            int count = Math.max(1, serverTicks.size());
            return List.of(
                    String.format(Locale.ROOT, "%s: %.0f seconds, %d players, %d known ships, %d loaded, %d moving",
                            name, seconds(), players.size(), store.subLevels().size(), loadedSum / count, movingCount),
                    "  Whole server: " + describe(serverTicks),
                    "  Distant Ships: " + describe(modTicks),
                    String.format(Locale.ROOT, "  Distant Ships on other threads: %.3f ms per tick",
                            (ServerCost.backgroundTotal() - backgroundStart) / 1e6 / count),
                    String.format(Locale.ROOT, "  Sent by Distant Ships: %.2f KB per second to each player",
                            receivedBytes / 1024.0 / seconds() / Math.max(1, players.size())));
        }

        private static String describe(List<Long> nanos) {
            long[] sorted = nanos.stream().mapToLong(Long::longValue).sorted().toArray();
            if (sorted.length == 0) {
                return "nothing";
            }
            return String.format(Locale.ROOT, "%.3f ms per tick, 1 in 100 above %.3f ms, slowest %.3f ms",
                    Arrays.stream(sorted).average().orElse(0) / 1e6, sorted[sorted.length * 99 / 100] / 1e6,
                    sorted[sorted.length - 1] / 1e6);
        }
    }
}
