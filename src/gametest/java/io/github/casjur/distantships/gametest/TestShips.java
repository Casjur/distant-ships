package io.github.casjur.distantships.gametest;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Designs of simple ships for {@link TestWorldCommand}. They point to the positive x and are around 0, 0, 0. */
final class TestShips {
    private static final List<Block> WOOL = List.of(Blocks.WHITE_WOOL, Blocks.RED_WOOL, Blocks.BLUE_WOOL,
            Blocks.YELLOW_WOOL, Blocks.LIME_WOOL, Blocks.ORANGE_WOOL, Blocks.PURPLE_WOOL, Blocks.CYAN_WOOL,
            Blocks.BLACK_WOOL, Blocks.LIGHT_GRAY_WOOL);
    private static final List<Block> PLANKS = List.of(Blocks.OAK_PLANKS, Blocks.SPRUCE_PLANKS,
            Blocks.DARK_OAK_PLANKS, Blocks.BIRCH_PLANKS, Blocks.MANGROVE_PLANKS);

    private final Map<BlockPos, BlockState> blocks = new HashMap<>();
    private final RandomGenerator random;

    private TestShips(RandomGenerator random) {
        this.random = random;
    }

    /** @param length in blocks, at least 8 */
    static Map<BlockPos, BlockState> random(RandomGenerator random, int length) {
        TestShips ship = new TestShips(random);
        switch (random.nextInt(5)) {
            case 0 -> ship.addBarge(length);
            case 1 -> ship.addPlane(length);
            default -> ship.addAirship(length);
        }
        return ship.blocks;
    }

    static Map<BlockPos, BlockState> house(RandomGenerator random) {
        TestShips house = new TestShips(random);
        Block wall = house.pick(PLANKS);
        house.fill(-3, 0, -2, 3, 3, 2, wall);
        house.fill(-2, 1, -1, 2, 3, 1, Blocks.AIR);
        house.fill(-1, 2, -2, 1, 2, 2, Blocks.GLASS);
        house.set(0, 3, 0, Blocks.SEA_LANTERN);
        for (int step = 0; step <= 3; step++) {
            house.fill(-4, 4 + step, step - 3, 4, 4 + step, 3 - step, Blocks.DARK_OAK_PLANKS);
        }
        return house.blocks;
    }

    private void addAirship(int length) {
        Block first = pick(WOOL);
        Block second = pick(WOOL);
        int stripe = 2 + random.nextInt(4);
        double radiusX = length / 2.0;
        double radius = Math.max(2.5, length / 5.0);
        int size = (int) Math.ceil(radiusX);
        for (BlockPos pos : BlockPos.betweenClosed(-size, -size, -size, size, size, size)) {
            double distance = Math.sqrt(square(pos.getX() / radiusX) + square(pos.getY() / radius)
                    + square(pos.getZ() / radius));
            if (distance <= 1 && distance > 1 - 1.8 / radius) {
                set(pos.getX(), pos.getY(), pos.getZ(),
                        Math.floorMod(pos.getX(), 2 * stripe) < stripe ? first : second);
            }
        }

        int bottom = (int) -radius;
        int deck = bottom - 3 - length / 12;
        int hullLength = length / 4;
        int hullWidth = Math.max(1, length / 12);
        for (int x : new int[] {-hullLength + 1, hullLength - 1}) {
            for (int z : new int[] {-hullWidth, hullWidth}) {
                fill(x, deck, z, x, 0, z, Blocks.SPRUCE_FENCE, false);
            }
        }
        addHull(hullLength, hullWidth, deck);
        int fin = Math.max(2, length / 6);
        fill(-size - 1, 0, 0, -size + fin, fin, 0, second);
        fill(-size - 1, 0, -fin, -size + fin / 2, 0, fin, second);
    }

    private void addBarge(int length) {
        int half = length / 2;
        int width = Math.max(2, length / 6);
        addHull(half, width, 0);
        for (int x = -half + 2; x + 2 < half - 3; x += 4) {
            fill(x, 1, -width + 1, x + 2, 1 + random.nextInt(3), width - 1, pick(WOOL));
        }
        fill(half - 3, 1, -1, half - 1, 3, 1, Blocks.GLASS);
        fill(half - 3, 4, -1, half - 1, 4, 1, Blocks.STONE_BRICKS);
        set(half - 2, 1, 0, Blocks.SEA_LANTERN);
    }

    private void addPlane(int length) {
        Block color = pick(WOOL);
        int half = length / 2;
        int body = Math.max(1, length / 16);
        fill(-half, -body, -body, half, body, body, color);
        fill(half - 3, body, -body, half - 2, body + 1, body, Blocks.GLASS);
        fill(0, 0, -half, Math.max(1, length / 6), 0, half, Blocks.IRON_BLOCK);
        fill(-half, 0, -length / 5, -half + 1, 0, length / 5, Blocks.IRON_BLOCK);
        fill(-half, 0, 0, -half + 1, body + length / 6, 0, color);
        set(0, 0, -half, Blocks.REDSTONE_LAMP);
        set(0, 0, half, Blocks.SEA_LANTERN);
    }

    private void addHull(int halfLength, int halfWidth, int deck) {
        Block planks = pick(PLANKS);
        int depth = 1 + halfWidth / 2;
        for (int y = 0; y <= depth; y++) {
            int width = Math.max(0, halfWidth - y);
            fill(-halfLength + y, deck - y, -width, halfLength - y, deck - y, width, planks);
        }
        for (int x = -halfLength + 1; x < halfLength; x += 3) {
            set(x, deck, -halfWidth, Blocks.SEA_LANTERN);
            set(x, deck, halfWidth, Blocks.SEA_LANTERN);
        }
        fill(-halfLength, deck + 1, -halfWidth, halfLength, deck + 1, -halfWidth, Blocks.OAK_FENCE, false);
        fill(-halfLength, deck + 1, halfWidth, halfLength, deck + 1, halfWidth, Blocks.OAK_FENCE, false);
    }

    private void fill(int x1, int y1, int z1, int x2, int y2, int z2, Block block) {
        fill(x1, y1, z1, x2, y2, z2, block, true);
    }

    private void fill(int x1, int y1, int z1, int x2, int y2, int z2, Block block, boolean replace) {
        for (BlockPos pos : BlockPos.betweenClosed(x1, y1, z1, x2, y2, z2)) {
            if (replace || !blocks.containsKey(pos)) {
                set(pos.getX(), pos.getY(), pos.getZ(), block);
            }
        }
    }

    private void set(int x, int y, int z, Block block) {
        BlockPos pos = new BlockPos(x, y, z);
        if (block == Blocks.AIR) {
            blocks.remove(pos);
        } else {
            blocks.put(pos, block.defaultBlockState());
        }
    }

    private Block pick(List<Block> options) {
        return options.get(random.nextInt(options.size()));
    }

    private static double square(double value) {
        return value * value;
    }
}
