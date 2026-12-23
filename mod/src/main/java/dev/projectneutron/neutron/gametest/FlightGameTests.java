package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.ShieldProjectorBlockEntity;
import dev.projectneutron.neutron.sim.Launch;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/**
 * Shells in the running game: they are launched without a gun and meet real blocks, bodies and shields. How they fly and
 * what armour does is tested in Rust. Each test has a batch of its own, so all rounds in the air are its own.
 */
@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FlightGameTests {
    private static final int DECK_GUN = 1;
    private static final int ARMOUR_PIERCING = 1;
    private static final BlockState GLASS = Blocks.GLASS.defaultBlockState();
    private static final BlockState IRON = Blocks.IRON_BLOCK.defaultBlockState();

    private FlightGameTests() {}

    /** It gets through one light block and not through the second. */
    @GameTest(template = "empty", batch = "flight_wall", timeoutTicks = 200)
    public static void aShellBreaksWhatItGetsThrough(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = List.of(muzzle.east(12), muzzle.east(13), muzzle.east(14));
        List<Launch.Result> results = new ArrayList<>();
        ticking(helper, muzzle).thenExecute(() -> {
            wall.forEach(at -> level.setBlockAndUpdate(at, GLASS));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, results);
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(results.size() == 1 && results.getFirst().flew() && results.getFirst().push() > 0.0f, "it must fly and push its gun: " + results);
            helper.assertTrue(inTheAir() == 1 && level.getBlockState(wall.getFirst()).is(Blocks.GLASS), "it is on its way");
        }).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(level.getBlockState(wall.get(0)).isAir(), "the first block must break");
            helper.assertTrue(level.getBlockState(wall.get(1)).is(Blocks.GLASS), "the second must stop it");
            clear(level, wall);
        }).thenSucceed();
    }

    /** Iron stops it if it comes straight on, and throws it off if it comes flat. */
    @GameTest(template = "empty", batch = "flight_iron", timeoutTicks = 200)
    public static void ironStopsAShellOrThrowsItOff(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> plate = List.of(muzzle.east(10));
        List<BlockPos> floor = BlockPos.betweenClosedStream(muzzle.offset(4, -2, 0), muzzle.offset(16, -2, 0)).map(BlockPos::immutable).toList();
        List<BlockPos> behind = BlockPos.betweenClosedStream(muzzle.offset(20, -4, 0), muzzle.offset(20, 8, 0)).map(BlockPos::immutable).toList();
        ticking(helper, muzzle).thenExecute(() -> {
            plate.forEach(at -> level.setBlockAndUpdate(at, IRON));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(2, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(level.getBlockState(plate.getFirst()).is(Blocks.IRON_BLOCK), "iron must stand");
            clear(level, plate);
            floor.forEach(at -> level.setBlockAndUpdate(at, IRON));
            behind.forEach(at -> level.setBlockAndUpdate(at, GLASS));
            fire(level, muzzle, new Vec3(1.0, -0.15, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(2, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(floor.stream().allMatch(at -> level.getBlockState(at).is(Blocks.IRON_BLOCK)), "the floor must stand");
            List<BlockPos> hit = behind.stream().filter(at -> level.getBlockState(at).isAir()).toList();
            // Straight on it would have come out below the floor.
            helper.assertTrue(hit.size() == 1 && hit.getFirst().getY() > floor.getFirst().getY(), "it must bounce into the glass above the floor, which broke at " + hit);
            clear(level, floor);
            clear(level, behind);
        }).thenSucceed();
    }

    /** Whatever stands before a shield is hit first, and what stands behind it is not hit at all. */
    @GameTest(template = "empty", batch = "flight_shield", timeoutTicks = 200)
    public static void aShieldStopsAShell(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos motor = muzzle.offset(20, -1, 0);
        BlockPos inside = muzzle.east(16);
        BlockPos outside = muzzle.east(8);
        float[] before = new float[1];
        ticking(helper, muzzle).thenExecute(() -> {
            ShieldGameTests.powered(level, motor, 0, 0.8f, 1);
            level.setBlockAndUpdate(inside, GLASS);
            level.setBlockAndUpdate(outside, IRON);
        }).thenExecuteAfter(3, () -> {
            before[0] = strength(level, motor);
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(strength(level, motor) > before[0] - 0.02f, "the shield must not pay for a shell that iron stopped before it: " + strength(level, motor));
            level.setBlockAndUpdate(outside, Blocks.AIR.defaultBlockState());
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            helper.assertTrue(level.getBlockState(inside).is(Blocks.GLASS), "the block behind the shield must stand");
            helper.assertTrue(strength(level, motor) < before[0] - 0.05f, "the shell must cost the shield strength: " + strength(level, motor));
            clear(level, List.of(inside, motor.above(), motor));
        }).thenSucceed();
    }

    /** Two rounds at the same place in the same tick: the second finds the hole that the first one made. */
    @GameTest(template = "empty", batch = "flight_two", timeoutTicks = 200)
    public static void theSecondShellGoesThroughTheHole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = List.of(muzzle.east(12), muzzle.east(13), muzzle.east(14));
        ticking(helper, muzzle).thenExecute(() -> {
            wall.forEach(at -> level.setBlockAndUpdate(at, GLASS));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 2)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(level.getBlockState(wall.get(0)).isAir() && level.getBlockState(wall.get(1)).isAir(), "each must break one block");
            helper.assertTrue(level.getBlockState(wall.get(2)).is(Blocks.GLASS), "neither gets farther");
            clear(level, wall);
        }).thenSucceed();
    }

    /** Somebody in the way is hit once, however many ticks the shell takes, and does not stop it. */
    @GameTest(template = "empty", batch = "flight_body", timeoutTicks = 200)
    public static void aShellHitsABodyOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> glass = List.of(muzzle.east(24));
        List<IronGolem> golems = new ArrayList<>();
        ticking(helper, muzzle).thenExecute(() -> {
            glass.forEach(at -> level.setBlockAndUpdate(at, GLASS));
            // So close to each other that the shell is inside one of them when a tick ends.
            for (int x = 6; x <= 20; x += 2) {
                IronGolem golem = new IronGolem(EntityType.IRON_GOLEM, level);
                golem.setPos(Vec3.atCenterOf(muzzle).add(x, -1.3, 0.0));
                golem.setNoGravity(true);
                golem.setNoAi(true);
                level.addFreshEntity(golem);
                golems.add(golem);
            }
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            for (IronGolem golem : golems) {
                helper.assertTrue(golem.getHealth() == 40.0f, "each of 100 must be left with 40, not " + golem.getHealth() + " at " + golem.position());
                golem.discard();
            }
            helper.assertTrue(level.getBlockState(glass.getFirst()).isAir(), "it must fly on");
        }).thenSucceed();
    }

    /** A round that starts inside its gun leaves it whole. The same block, if it is not the gun's, is hit. */
    @GameTest(template = "empty", batch = "flight_gun", timeoutTicks = 200)
    public static void aShellLeavesItsOwnGunWhole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> glass = List.of(muzzle, muzzle.east(1), muzzle.east(12));
        ticking(helper, muzzle).thenExecute(() -> {
            glass.forEach(at -> level.setBlockAndUpdate(at, GLASS));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, ARMOUR_PIERCING, at -> at.getX() <= muzzle.getX() + 1, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(level.getBlockState(glass.get(0)).is(Blocks.GLASS) && level.getBlockState(glass.get(1)).is(Blocks.GLASS), "its gun must stand");
            helper.assertTrue(level.getBlockState(glass.get(2)).isAir(), "it must get to the glass");
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(level.getBlockState(glass.get(0)).isAir(), "without a gun it breaks what it starts in");
            clear(level, glass);
        }).thenSucceed();
    }

    /** No such gun, bedrock, and the end of the loaded world. */
    @GameTest(template = "empty", batch = "flight_ends", timeoutTicks = 600)
    public static void someShellsGetNowhere(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> rock = List.of(muzzle.east(9));
        List<Launch.Result> results = new ArrayList<>();
        ticking(helper, muzzle).thenExecute(() -> {
            rock.forEach(at -> level.setBlockAndUpdate(at, Blocks.BEDROCK.defaultBlockState()));
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), 99, results);
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(results.size() == 1 && !results.getFirst().flew(), "there is no such gun: " + results);
            landed(helper, 1);
        }).thenWaitUntil(() -> landed(helper)).thenExecute(() -> {
            helper.assertTrue(level.getBlockState(rock.getFirst()).is(Blocks.BEDROCK), "bedrock must stand");
            clear(level, rock);
            fire(level, muzzle, new Vec3(0.0, 1.0, -3.0), DECK_GUN, null);
        }).thenExecuteAfter(1, () -> landed(helper, 1)).thenWaitUntil(() -> landed(helper)).thenSucceed();
    }

    /** As many as there may be, all at a wall at once. Says what they cost; the limit is what still leaves room for a battle. */
    @GameTest(template = "empty", batch = "flight_many", timeoutTicks = 400)
    public static void aFullSkyOfShells(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos muzzle = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = BlockPos.betweenClosedStream(muzzle.offset(40, -16, -16), muzzle.offset(41, 15, 15)).map(BlockPos::immutable).toList();
        List<Launch.Result> results = new ArrayList<>();
        List<Long> micros = new ArrayList<>();
        ticking(helper, muzzle).thenExecute(() -> {
            wall.forEach(at -> level.setBlock(at, GLASS, Block.UPDATE_CLIENTS));
            for (int y = -16; y < 16; y++) {
                for (int z = -16; z < 16; z++) {
                    fire(level, muzzle.offset(0, y, z), new Vec3(1.0, 0.0, 0.0), DECK_GUN, results);
                }
            }
            fire(level, muzzle, new Vec3(1.0, 0.0, 0.0), DECK_GUN, results);
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(results.stream().filter(Launch.Result::flew).count() == 1024 && results.size() == 1025, "all but one must fly, of " + results.size());
        }).thenWaitUntil(() -> {
            micros.add(NeutronSimManager.getInstance().lastFlightMicros());
            landed(helper);
        }).thenExecute(() -> {
            long left = wall.stream().filter(at -> level.getBlockState(at).is(Blocks.GLASS)).count();
            NeutronMod.LOGGER.info("1024 shells in the air took, in us for each tick: {}; {} blocks of glass are left", micros, left);
            // A shell falls by half a block on its way, so a few meet a hole that another one made.
            helper.assertTrue(left > 900 && left < 1124, "each must break about one block, " + left + " of 2048 are left");
            long[] sorted = micros.stream().mapToLong(Long::longValue).sorted().toArray();
            helper.assertTrue(sorted[sorted.length / 2] < 10_000L, "too slow, in us for each tick: " + Arrays.toString(sorted));
            wall.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
        }).thenSucceed();
    }

    private static void fire(ServerLevel level, BlockPos muzzle, Vec3 bore, int gun, List<Launch.Result> results) {
        fire(level, muzzle, bore, gun, ARMOUR_PIERCING, at -> false, results);
    }

    private static void fire(ServerLevel level, BlockPos muzzle, Vec3 bore, int gun, int shell, Predicate<BlockPos> own, List<Launch.Result> results) {
        NeutronSimManager.getInstance().launch(new Launch(level, Vec3.atCenterOf(muzzle), bore, gun, shell, own, null, result -> {
            if (results != null) {
                results.add(result);
            }
        }));
    }

    private static int inTheAir() {
        return NeutronSimManager.getInstance().roundsInTheAir();
    }

    private static void landed(GameTestHelper helper) {
        landed(helper, 0);
    }

    private static void landed(GameTestHelper helper, int left) {
        helper.assertTrue(inTheAir() == left, inTheAir() + " are in the air, not " + left);
    }

    private static float strength(ServerLevel level, BlockPos motor) {
        return ((ShieldProjectorBlockEntity) level.getBlockEntity(motor.above())).strength();
    }

    private static GameTestSequence ticking(GameTestHelper helper, BlockPos muzzle) {
        return ShieldGameTests.ticking(helper, muzzle, 48);
    }

    private static void clear(ServerLevel level, List<BlockPos> blocks) {
        blocks.forEach(at -> level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState()));
    }
}
