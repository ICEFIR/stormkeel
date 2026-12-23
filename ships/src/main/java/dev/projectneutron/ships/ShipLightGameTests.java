package dev.projectneutron.ships;

import java.util.ArrayDeque;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Light in the host level: a hull gets the light that a flood fill predicts. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipLightGameTests {
    private static final Vec3i HULL = new Vec3i(40, 20, 24);

    private ShipLightGameTests() {}

    /** A hull with decks, side walls, lamps, a window strip and random clutter. */
    private static BlockState hull(int x, int y, int z) {
        boolean shell = x == 0 || z == 0 || x == HULL.getX() - 1 || z == HULL.getZ() - 1 || y % 6 == 0;
        if (y % 6 == 5 && x % 9 == 4 && z % 7 == 3) {
            return Blocks.GLOWSTONE.defaultBlockState();
        }
        if (shell) {
            return x % 11 == 5 && y % 6 == 3 ? Blocks.GLASS.defaultBlockState() : Blocks.SPRUCE_PLANKS.defaultBlockState();
        }
        int clutter = RandomSource.create(BlockPos.asLong(x, y, z) * 31).nextInt(40);
        return clutter == 0 ? Blocks.STONE.defaultBlockState() : clutter == 1 ? Blocks.BARREL.defaultBlockState() : Blocks.AIR.defaultBlockState();
    }

    private static final int MARGIN = 17;

    /** Light worked out independently of Minecraft: 15 at every source, one less per step, stopped by opaque blocks. */
    private static int[][][] floodFill(LightLayer layer) {
        int[][][] light = new int[HULL.getX() + 2 * MARGIN][HULL.getY() + 2 * MARGIN][HULL.getZ() + 2 * MARGIN];
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        for (int x = 0; x < light.length; x++) {
            for (int z = 0; z < light[0][0].length; z++) {
                for (int y = light[0].length - 1; y >= 0; y--) {
                    BlockState state = hullOrAir(x - MARGIN, y - MARGIN, z - MARGIN);
                    if (layer == LightLayer.SKY && opaque(state)) {
                        break;
                    }
                    if (layer == LightLayer.SKY || state.is(Blocks.GLOWSTONE)) {
                        light[x][y][z] = 15;
                        queue.add(new BlockPos(x, y, z));
                    }
                }
            }
        }
        while (!queue.isEmpty()) {
            BlockPos from = queue.poll();
            int next = light[from.getX()][from.getY()][from.getZ()] - 1;
            for (Direction side : Direction.values()) {
                BlockPos to = from.relative(side);
                boolean inside = to.getX() >= 0 && to.getY() >= 0 && to.getZ() >= 0
                    && to.getX() < light.length && to.getY() < light[0].length && to.getZ() < light[0][0].length;
                if (inside && light[to.getX()][to.getY()][to.getZ()] < next
                    && !opaque(hullOrAir(to.getX() - MARGIN, to.getY() - MARGIN, to.getZ() - MARGIN))) {
                    light[to.getX()][to.getY()][to.getZ()] = next;
                    queue.add(to);
                }
            }
        }
        return light;
    }

    private static BlockState hullOrAir(int x, int y, int z) {
        boolean inside = x >= 0 && y >= 0 && z >= 0 && x < HULL.getX() && y < HULL.getY() && z < HULL.getZ();
        return inside ? hull(x, y, z) : Blocks.AIR.defaultBlockState();
    }

    private static boolean opaque(BlockState state) {
        return !state.isAir() && !state.is(Blocks.GLASS);
    }

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void hullIsLitRight(GameTestHelper helper) {
        ServerShip ship = FixedPath.launch(helper.getLevel().dimension(), Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 60, -700), HULL); // Away from the lanes of the smaller ships.
        helper.startSequence()
            .thenIdle(10)
            .thenExecute(() -> {
                for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, HULL.getX() - 1, HULL.getY() - 1, HULL.getZ() - 1)) {
                    ship.host.setBlock(ship.origin.offset(pos), hull(pos.getX(), pos.getY(), pos.getZ()), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
            })
            .thenWaitUntil(() -> {
                String wrong = wrongPositions(ship);
                helper.assertTrue(wrong.isEmpty(), "wrong positions: " + wrong);
            })
            .thenSucceed();
    }

    /** Empty when every block in and just around the hull is lit as it should be. */
    private static String wrongPositions(ServerShip ship) {
        String result = "";
        for (LightLayer layer : LightLayer.values()) {
            int[][][] expected = floodFill(layer);
            int errors = 0;
            for (BlockPos pos : BlockPos.betweenClosed(-2, -2, -2, HULL.getX() + 1, HULL.getY() + 1, HULL.getZ() + 1)) {
                int truth = expected[pos.getX() + MARGIN][pos.getY() + MARGIN][pos.getZ() + MARGIN];
                errors += ship.host.getBrightness(layer, ship.origin.offset(pos)) == truth ? 0 : 1;
            }
            result += errors == 0 ? "" : layer + " " + errors + " ";
        }
        return result;
    }
}
