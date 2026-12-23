package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.NeutronMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

/**
 * The halts of a rail line in a ship, as {@code _rail} in {@code koldrun_rooms.py} draws them: a cart comes in at full speed, stops, and goes on
 * by the button alone, with and without a rider. In the middle of a line the track dips into a pit of four braking slopes, two blocks deep; at an
 * end it climbs two blocks to a buffer.
 */
@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class HaltGameTests {
    private static final int FAR = 24_000, LEVEL = 80, RUN = 60, SET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final int LAUNCH = 60, STILL = 25, LATEST = 1100;

    private HaltGameTests() {}

    @GameTest(template = "empty", batch = "halts", timeoutTicks = 1200)
    public static void anEmptyCartFromTheWestGoesOnByTheButton(GameTestHelper helper) {
        pit(helper, 0, Direction.EAST, false);
    }

    @GameTest(template = "empty", batch = "halts", timeoutTicks = 1200)
    public static void anEmptyCartFromTheEastGoesOnByTheButton(GameTestHelper helper) {
        pit(helper, 1, Direction.WEST, false);
    }

    @GameTest(template = "empty", batch = "halts", timeoutTicks = 1200)
    public static void aRiderFromTheWestGoesOnByTheButton(GameTestHelper helper) {
        pit(helper, 2, Direction.EAST, true);
    }

    @GameTest(template = "empty", batch = "halts", timeoutTicks = 1200)
    public static void aRiderFromTheEastGoesOnByTheButton(GameTestHelper helper) {
        pit(helper, 3, Direction.WEST, true);
    }

    @GameTest(template = "empty", batch = "halts", timeoutTicks = 1200)
    public static void anEmptyCartComesBackFromTheEndByTheButton(GameTestHelper helper) {
        end(helper, 4, false);
    }

    @GameTest(template = "empty", batch = "halts", timeoutTicks = 1200)
    public static void aRiderComesBackFromTheEndByTheButton(GameTestHelper helper) {
        end(helper, 5, true);
    }

    /** The pit lies at 0 to 3, with a run of track on both sides. */
    private static void pit(GameTestHelper helper, int lane, Direction to, boolean rider) {
        ServerLevel level = helper.getLevel();
        BlockPos zero = zero(level, lane);
        track(level, zero, -RUN, 0, 3);
        track(level, zero, 4, RUN + 4, 3);
        int[] up = {-1, -2, -2, -1};
        for (int x = 0; x < up.length; x++) {
            for (int y = -4; y < 0; y++) {
                level.setBlock(zero.offset(x, y, 0), (y < up[x] ? Blocks.STONE : Blocks.AIR).defaultBlockState(), SET);
            }
            level.setBlock(zero.offset(x, up[x], 0), slope(x < 2 ? RailShape.ASCENDING_WEST : RailShape.ASCENDING_EAST), SET);
        }
        drives(helper, level, zero, to == Direction.EAST ? -RUN + 3 : RUN, to, rider, 0, 4, to);
    }

    /** The line ends in the east: its last two pieces climb, and stone stands behind them. */
    private static void end(GameTestHelper helper, int lane, boolean rider) {
        ServerLevel level = helper.getLevel();
        BlockPos zero = zero(level, lane);
        track(level, zero, -RUN, 0, 2);
        level.setBlock(zero, slope(RailShape.ASCENDING_EAST), SET);
        level.setBlock(zero.east(), Blocks.STONE.defaultBlockState(), SET);
        level.setBlock(zero.east().above(), slope(RailShape.ASCENDING_EAST), SET);
        for (int y = 0; y < 3; y++) {
            level.setBlock(zero.offset(2, y, 0), Blocks.STONE.defaultBlockState(), SET);
        }
        drives(helper, level, zero, -RUN + 3, Direction.EAST, rider, 0, 2, Direction.WEST);
    }

    /** The start of a lane in chunks of its own: whichever test ends first lets go of its chunks, and a cart beside it would freeze with them. */
    private static BlockPos zero(ServerLevel level, int lane) {
        BlockPos zero = new BlockPos(FAR, LEVEL, FAR + 8 + 32 * lane);
        for (int x = zero.getX() - RUN - 16 >> 4; x <= zero.getX() + RUN + 20 >> 4; x++) {
            level.setChunkForced(x, zero.getZ() >> 4, true);
            level.getChunk(x, zero.getZ() >> 4);
        }
        for (int x = -RUN - 1; x <= RUN + 4; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = -4; y < 4; y++) {
                    level.setBlock(zero.offset(x, y, z), (y < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState(), SET);
                }
            }
        }
        level.setBlock(zero.south(), Blocks.POLISHED_BLACKSTONE_BUTTON.defaultBlockState().setValue(ButtonBlock.FACE, AttachFace.FLOOR), SET);
        return zero;
    }

    /** Plain rails from {@code from} up to {@code to}; every sixth piece drives, the first one {@code near} pieces from the halt. */
    private static void track(ServerLevel level, BlockPos zero, int from, int to, int near) {
        for (int x = from; x < to; x++) {
            boolean drive = (from < 0 ? to - x : x - from + 1) % 6 == near;
            if (drive) {
                level.setBlock(zero.offset(x, -1, 0), Blocks.REDSTONE_BLOCK.defaultBlockState(), SET);
            }
            level.setBlock(zero.offset(x, 0, 0), drive
                    ? Blocks.POWERED_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE, RailShape.EAST_WEST).setValue(PoweredRailBlock.POWERED, true)
                    : Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST), SET);
        }
    }

    private static BlockState slope(RailShape shape) {
        return Blocks.POWERED_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE, shape);
    }

    /** Sends a cart off, waits until it stands between {@code low} and {@code high}, presses the button and waits until it has gone {@code on}. */
    private static void drives(GameTestHelper helper, ServerLevel level, BlockPos zero, int start, Direction to, boolean rider, int low, int high, Direction on) {
        AbstractMinecart cart = EntityType.MINECART.create(level);
        cart.setPos(zero.getX() + start + 0.5, zero.getY() + 0.0625, zero.getZ() + 0.5);
        level.addFreshEntity(cart);
        Player player = rider ? helper.makeMockPlayer(GameType.SURVIVAL) : null;
        if (rider) {
            player.setPos(cart.position());
            helper.assertTrue(player.startRiding(cart, true), "the rider did not get into the cart");
        }
        int[] tick = {0}, still = {0};
        double[] last = {cart.getX()};
        boolean[] pressed = {false}, done = {false};
        helper.onEachTick(() -> {
            if (done[0]) {
                return;
            }
            double x = cart.getX() - zero.getX();
            helper.assertTrue(rider ? cart.getPassengers().equals(List.of(player)) : cart.getPassengers().isEmpty(), "the wrong passengers at " + x);
            if (tick[0]++ == LAUNCH) {
                cart.setDeltaMovement(0.4 * to.getStepX(), 0, 0);
            }
            still[0] = Math.abs(cart.getX() - last[0]) < 0.002 ? still[0] + 1 : 0;
            last[0] = cart.getX();
            if (!pressed[0] && tick[0] > LAUNCH + STILL && still[0] == STILL) {
                helper.assertTrue(x > low && x < high, "the cart stands at " + x + ", not in the halt");
                BlockState button = level.getBlockState(zero.south());
                ((ButtonBlock) button.getBlock()).press(button, level, zero.south(), null);
                pressed[0] = true;
            }
            boolean arrived = pressed[0] && (on == Direction.EAST ? x > RUN - 10 : x < -RUN + 14);
            if (arrived || tick[0] == LATEST) {
                done[0] = true;
                cart.ejectPassengers();
                cart.discard();
                for (int c = zero.getX() - RUN - 16 >> 4; c <= zero.getX() + RUN + 20 >> 4; c++) {
                    level.setChunkForced(c, zero.getZ() >> 4, false);
                }
                helper.assertTrue(arrived, "the cart " + (pressed[0] ? "did not go on: it is at " : "never came to rest: it is at ") + x);
                helper.succeed();
            }
        });
    }
}
