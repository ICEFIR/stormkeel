package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.Neutron;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Asks the game which edge a player gets onto out of the water, and through how low a passage. The search for traps, scripts/ship_parts/traps.py, counts on the answers. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PondEdgeGameTests {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS, LONG = 200;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState(), STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState LADDER = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.NORTH);

    private PondEdgeGameTests() {}

    /** The tick in which someone who fell into a pond of three by three, swims against its shore and jumps, stands on the shore; or -1. The shore stands on ground as high as the water's block. */
    private static int out(GameTestHelper helper, int deep, BlockState shore, BlockState overWater, boolean sprints, float turned) {
        BlockPos middle = new BlockPos(5, 3, 5);
        for (BlockPos at : BlockPos.betweenClosed(middle.offset(-4, -1, -4), middle.offset(4, 8, 4))) {
            BlockPos in = at.subtract(middle);
            boolean pond = Math.max(Math.abs(in.getX()), Math.abs(in.getZ())) <= 1 && in.getY() >= 0;
            BlockState dry = in.getY() < deep ? STONE : in.getY() == deep ? shore : AIR;
            BlockState wet = in.getY() < deep ? Blocks.WATER.defaultBlockState() : in.getY() == deep && in.getZ() == 1 ? overWater : AIR;
            helper.getLevel().setBlock(helper.absolutePos(at), pond ? wet : dry, QUIET);
        }
        BlockPos foot = helper.absolutePos(middle);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(foot.getX() + 0.5, foot.getY() + deep, foot.getZ() + 0.5, turned, 0);
        for (int tick = 0; tick < LONG; tick++) {
            if (tick > 20) {   // it has sunk by now
                player.setJumping(true);
                player.zza = 1;
                player.setSprinting(sprints);
            }
            player.tick();
            boolean beside = Math.max(Math.abs(player.getX() - foot.getX() - 0.5), Math.abs(player.getZ() - foot.getZ() - 0.5)) > 1.5;
            if (beside && player.onGround() && player.getY() >= foot.getY() + deep) {
                return tick;
            }
        }
        return -1;
    }

    /** Runs every way to swim against a shore; the slowest tick, or -1 if one of them does not lead out, and in `any` whether one does. */
    private static int slowest(GameTestHelper helper, BlockState shore, BlockState overWater, boolean[] any) {
        int slowest = 0;
        for (int deep = 1; deep <= 3; deep++) {
            for (boolean sprints : new boolean[] {false, true}) {
                for (float turned : new float[] {0, 20, 45}) {
                    int tick = out(helper, deep, shore, overWater, sprints, turned);
                    any[0] |= tick >= 0;
                    slowest = tick < 0 || slowest < 0 ? -1 : Math.max(slowest, tick);
                }
            }
        }
        return slowest;
    }

    @GameTest(template = "empty", batch = "pond_edge")
    public static void aSwimmerGetsOntoHalfABlockAndNeverOntoAWholeOne(GameTestHelper helper) {
        for (int layers = 1; layers <= 8; layers++) {   // a player sinks through the topmost
            boolean[] any = {false};
            int tick = slowest(helper, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers), AIR, any);
            Neutron.LOGGER.info("a shore {}/16 over the water's block: the slowest way out takes until tick {}, one leads out: {}", 2 * (layers - 1), tick, any[0]);
            helper.assertTrue(layers > 5 || tick >= 0, "nobody is kept in by a shore " + 2 * (layers - 1) + "/16 over the water's block");
        }
        boolean[] any = {false};
        slowest(helper, STONE, AIR, any);
        helper.assertTrue(!any[0], "a shore of a whole block keeps everybody in");
        helper.succeed();
    }

    /** A passage a block and a half high, with a step of a whole block in it. */
    @GameTest(template = "empty", batch = "low_passage")
    public static void oneCrouchesThroughABlockAndAHalfAndUpAStep(GameTestHelper helper) {
        BlockState roof = Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP);
        for (BlockPos at : BlockPos.betweenClosed(new BlockPos(4, 2, 0), new BlockPos(6, 5, 9))) {
            boolean floor = at.getY() == 2 || at.getY() == 3 && at.getZ() >= 5, over = at.getY() == (at.getZ() == 3 ? 4 : 5) && at.getZ() >= 3 && at.getZ() <= 7;
            helper.getLevel().setBlock(helper.absolutePos(at), floor || at.getX() != 5 ? STONE : over ? roof : AIR, QUIET);
        }
        BlockPos start = helper.absolutePos(new BlockPos(5, 3, 1));
        for (boolean crouches : new boolean[] {false, true}) {
            Player player = helper.makeMockPlayer(GameType.SURVIVAL);
            player.moveTo(start.getX() + 0.5, start.getY(), start.getZ() + 0.5, 0, 0);
            for (int tick = 0; tick < LONG && player.getZ() < start.getZ() + 7.5; tick++) {
                player.setShiftKeyDown(crouches);
                player.setJumping(true);
                player.zza = crouches ? 0.3f : 1;   // as slow as the keys make it
                player.tick();
            }
            helper.assertTrue(crouches == player.getZ() >= start.getZ() + 7.5, "crouching " + crouches + ", one came " + (player.getZ() - start.getZ()) + " blocks far");
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "pond_ladder")
    public static void aLadderThatBeginsAboveTheWaterLeadsOut(GameTestHelper helper) {
        for (int deep = 1; deep <= 3; deep++) {
            helper.assertTrue(out(helper, deep, STONE, LADDER, false, 0) >= 0, "a ladder over water " + deep + " deep");
        }
        helper.succeed();
    }
}
