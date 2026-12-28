package io.github.casjur.distantships.gametest;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import io.github.casjur.distantships.DistantShips;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * {@code /testworld} fills the test world with ships: a crowded spawn, communities, and ships far away from everyone.
 * See {@code testworld/README.md}. This is not part of the released mod.
 */
@EventBusSubscriber(modid = DistantShips.MODID)
final class TestWorldCommand {
    private static final int SEA_LEVEL = 62;
    private static final int HALF_WORLD = 5000;
    /** The distance between communities and the ships that are far away from everyone. */
    private static final int REMOTE_DISTANCE = 700;
    /** Long enough for the mod to look at every new ship, which it does with one per tick. */
    private static final int LOADED_TICKS = 300;
    private static final int UPDATE_CLIENTS_ONLY = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    /** An optional structure of a real, large ship. */
    private static final ResourceLocation LARGE_SHIP =
            ResourceLocation.fromNamespaceAndPath(DistantShips.MODID, "large_ship");

    private static final List<Site> SITES = List.of(
            new Site(0, 0, 110, 330, 250, 3),
            new Site(2600, -1800, 60, 170, 45, 1),
            new Site(-3100, 900, 60, 170, 45, 1),
            new Site(1500, 3300, 60, 170, 45, 1),
            new Site(-1900, -3300, 60, 170, 45, 1),
            new Site(4200, 1400, 45, 120, 20, 0),
            new Site(-4300, -2600, 45, 120, 20, 0));
    private static final int REMOTE_SHIPS = 30;

    /** These fly in circles above the other ships, see the data pack. */
    private static final List<Vec3i> PATROLS = List.of(
            new Vec3i(500, 270, 0), new Vec3i(-600, 280, 200), new Vec3i(0, 290, 900),
            new Vec3i(-1200, 270, -900), new Vec3i(1700, 280, 300), new Vec3i(-2700, 270, 900));

    private static final Deque<Runnable> TASKS = new ArrayDeque<>();
    /** The chunks that are kept loaded, with the tick in which that ends, earliest first. */
    private static final Deque<LoadedChunk> LOADED_CHUNKS = new ArrayDeque<>();

    private TestWorldCommand() {}

    @SubscribeEvent
    static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("testworld")
                .requires(source -> source.hasPermission(Commands.LEVEL_OWNERS))
                .executes(context -> {
                    plan(context.getSource().getServer().overworld());
                    return 1;
                }));
    }

    @SubscribeEvent
    static void onServerTick(ServerTickEvent.Post event) {
        int now = event.getServer().getTickCount();
        while (!LOADED_CHUNKS.isEmpty() && LOADED_CHUNKS.peek().untilTick < now) {
            LoadedChunk chunk = LOADED_CHUNKS.remove();
            event.getServer().overworld().setChunkForced(chunk.pos.x, chunk.pos.z, false);
        }
        if (!TASKS.isEmpty()) {
            TASKS.remove().run();
            if (TASKS.isEmpty()) {
                DistantShips.LOGGER.info("The test world is finished");
            }
        }
    }

    private static void plan(ServerLevel level) {
        RandomGenerator random = new SplittableRandom(1);
        List<Ship> ships = new ArrayList<>();
        for (int i = 0; i < PATROLS.size(); i++) {
            Vec3i start = PATROLS.get(i);
            String name = "patrol_" + (i + 1);
            boolean isLarge = i == 0;
            ships.add(new Ship(new BlockPos(start), isLarge ? 95 : 20 + 5 * i, isLarge, 0, name));
        }
        for (Site site : SITES) {
            TASKS.add(() -> makeIsland(level, site, random));
            for (int i = 0; i < site.ships; i++) {
                boolean isLarge = i < site.largeShips;
                // Most ships are small.
                int length = isLarge ? 95 : (int) (8 + 32 * Math.pow(random.nextDouble(), 2));
                addWhereFree(ships, random, site.x, site.z, site.shipRadius, length, isLarge);
            }
        }
        for (int i = 0; i < REMOTE_SHIPS; ) {
            int x = random.nextInt(-HALF_WORLD, HALF_WORLD);
            int z = random.nextInt(-HALF_WORLD, HALF_WORLD);
            if (SITES.stream().allMatch(site -> Math.hypot(site.x - x, site.z - z) > REMOTE_DISTANCE)) {
                boolean isLarge = i % 6 == 0;
                addWhereFree(ships, random, x, z, 10, isLarge ? 95 : random.nextInt(12, 40), isLarge);
                i++;
            }
        }
        ships.forEach(ship -> TASKS.add(() -> build(level, ship, random)));
        DistantShips.LOGGER.info("Adding {} ships", ships.size());
    }

    private static void addWhereFree(
            List<Ship> ships, RandomGenerator random, int x, int z, int radius, int length, boolean isLarge) {
        for (int attempt = 0; attempt < 1000; attempt++) {
            double angle = random.nextDouble(2 * Math.PI);
            double distance = radius * Math.sqrt(random.nextDouble());
            BlockPos center = new BlockPos((int) (x + distance * Math.cos(angle)),
                    SEA_LEVEL + 15 + length / 2 + random.nextInt(110), (int) (z + distance * Math.sin(angle)));
            Ship ship = new Ship(center, length, isLarge, random.nextDouble(2 * Math.PI), null);
            if (ships.stream().noneMatch(ship::touches)) {
                ships.add(ship);
                return;
            }
        }
        DistantShips.LOGGER.warn("There is no space for a ship of {} blocks at {}, {}", length, x, z);
    }

    private static void makeIsland(ServerLevel level, Site site, RandomGenerator random) {
        int radius = site.islandRadius;
        for (BlockPos pos : BlockPos.betweenClosed(site.x - radius, 0, site.z - radius,
                site.x + radius, 0, site.z + radius)) {
            double angle = Math.atan2(pos.getZ() - site.z, pos.getX() - site.x);
            double edge = radius * (0.85 + 0.1 * Math.sin(3 * angle + site.x) + 0.05 * Math.sin(7 * angle));
            double inside = edge - Math.hypot(pos.getX() - site.x, pos.getZ() - site.z);
            if (inside <= 0) {
                continue;
            }
            int top = SEA_LEVEL + (int) Math.min(5, inside / 6);
            for (int y = SEA_LEVEL - (int) Math.min(10, inside); y <= top; y++) {
                BlockState block = inside < 8 ? Blocks.SANDSTONE.defaultBlockState()
                        : y == top ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.DIRT.defaultBlockState();
                level.setBlock(pos.atY(y), block, UPDATE_CLIENTS_ONLY);
            }
        }
        for (int i = 0; i < radius / 5; i++) {
            double angle = random.nextDouble(2 * Math.PI);
            double distance = random.nextDouble(0.5) * radius;
            BlockPos start = new BlockPos((int) (site.x + distance * Math.cos(angle)), SEA_LEVEL + 5,
                    (int) (site.z + distance * Math.sin(angle)));
            TestShips.house(random).forEach(
                    (pos, block) -> level.setBlock(start.offset(pos), block, UPDATE_CLIENTS_ONLY));
        }
    }

    private static void build(ServerLevel level, Ship ship, RandomGenerator random) {
        ChunkPos chunk = new ChunkPos(ship.center);
        level.setChunkForced(chunk.x, chunk.z, true);
        LOADED_CHUNKS.add(new LoadedChunk(chunk, level.getServer().getTickCount() + LOADED_TICKS));

        List<BlockPos> blocks = ship.isLarge ? placeLargeShip(level, ship.center) : List.of();
        if (blocks.isEmpty()) {
            Map<BlockPos, BlockState> design = TestShips.random(random, Math.min(ship.length, 60));
            design.forEach((pos, block) -> level.setBlock(ship.center.offset(pos), block, UPDATE_CLIENTS_ONLY));
            blocks = design.keySet().stream().map(ship.center::offset).toList();
        }

        BoundingBox3i bounds = new BoundingBox3i(
                blocks.stream().mapToInt(Vec3i::getX).min().orElseThrow(),
                blocks.stream().mapToInt(Vec3i::getY).min().orElseThrow(),
                blocks.stream().mapToInt(Vec3i::getZ).min().orElseThrow(),
                blocks.stream().mapToInt(Vec3i::getX).max().orElseThrow(),
                blocks.stream().mapToInt(Vec3i::getY).max().orElseThrow(),
                blocks.stream().mapToInt(Vec3i::getZ).max().orElseThrow());
        ServerSubLevel subLevel = SubLevelAssemblyHelper.assembleBlocks(level, blocks.getFirst(), blocks, bounds);
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        container.physicsSystem().getPipeline().teleport(subLevel,
                new Vector3d(subLevel.logicalPose().position()), new Quaterniond().rotateY(ship.angle));
        if (ship.name != null) {
            subLevel.setName(ship.name);
            level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),
                    "sable forceload add @e[name=" + ship.name + "]");
        }
    }

    /** Returns the positions of the blocks, or nothing if there is no structure of a large ship. */
    private static List<BlockPos> placeLargeShip(ServerLevel level, BlockPos center) {
        StructureTemplate template = level.getStructureManager().get(LARGE_SHIP).orElse(null);
        if (template == null) {
            return List.of();
        }
        Vec3i size = template.getSize();
        BlockPos start = center.offset(-size.getX() / 2, -size.getY() / 2, -size.getZ() / 2);
        template.placeInWorld(level, start, start, new StructurePlaceSettings().setKnownShape(true),
                level.getRandom(), UPDATE_CLIENTS_ONLY);
        return BlockPos.betweenClosedStream(start, start.offset(size).offset(-1, -1, -1))
                .filter(pos -> !level.getBlockState(pos).isAir())
                .map(BlockPos::immutable)
                .toList();
    }

    /**
     * An island with ships above it.
     *
     * @param largeShips how many of the ships are large
     */
    private record Site(int x, int z, int islandRadius, int shipRadius, int ships, int largeShips) {}

    private record Ship(BlockPos center, int length, boolean isLarge, double angle, String name) {
        boolean touches(Ship other) {
            double distance = (length + other.length) / 2.0 + 2;
            return center.distSqr(other.center) < distance * distance;
        }
    }

    private record LoadedChunk(ChunkPos pos, int untilTick) {}
}
