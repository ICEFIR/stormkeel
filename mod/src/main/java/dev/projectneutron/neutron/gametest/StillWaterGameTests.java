package dev.projectneutron.neutron.gametest;

import com.mojang.authlib.GameProfile;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingParts;
import dev.projectneutron.neutron.block.StillWaterBlock;
import dev.projectneutron.neutron.block.StillWaterBlock.Look;
import dev.projectneutron.neutron.client.look.Immersion;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.advancements.critereon.BlockPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.AdventureModePredicate;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A pond stays exactly where it was poured, and is otherwise used like water. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StillWaterGameTests {
    private static final int LONG = 60;   // ticks; water needs 5 for each block it runs

    private StillWaterGameTests() {}

    private static BlockState pond(Look look, Direction.Axis axis) {
        return BuildingParts.STILL_WATER.get().defaultBlockState().setValue(StillWaterBlock.LOOK, look).setValue(StillWaterBlock.AXIS, axis);
    }

    /** A basin of stone with a pond of three by three in it, every block with a look of its own; the pond by place. */
    private static Map<BlockPos, BlockState> basin(GameTestHelper helper, BlockPos corner) {
        Awake.land(helper, helper.absolutePos(corner), 12);
        Map<BlockPos, BlockState> water = new HashMap<>();
        for (BlockPos at : BlockPos.betweenClosed(corner, corner.offset(4, 1, 4))) {
            BlockPos in = at.subtract(corner);
            boolean inside = in.getX() % 4 != 0 && in.getZ() % 4 != 0 && in.getY() == 1;
            BlockState state = inside ? pond(Look.values()[(in.getX() + 3 * in.getZ()) % 5], in.getX() == 2 ? Direction.Axis.X : Direction.Axis.Z) : Blocks.STONE.defaultBlockState();
            helper.setBlock(at, state);
            if (inside) {
                water.put(at.immutable(), state);
            }
        }
        return water;
    }

    private static void only(GameTestHelper helper, Map<BlockPos, BlockState> water, BlockPos from, BlockPos to) {
        for (BlockPos at : BlockPos.betweenClosed(from, to)) {
            BlockState there = helper.getBlockState(at), wanted = water.get(at);
            helper.assertTrue(wanted == null ? there.getFluidState().isEmpty() : there == wanted, "at " + at + " stands " + there + ", not " + (wanted == null ? "something dry" : wanted));
        }
    }

    @GameTest(template = "empty", batch = "still_water_holed", timeoutTicks = 200)
    public static void aPondStaysWhenItsWallAndFloorAreHoled(GameTestHelper helper) {
        BlockPos corner = new BlockPos(1, 20, 1);
        Map<BlockPos, BlockState> water = basin(helper, corner);
        helper.setBlock(corner.offset(2, 1, 0), Blocks.AIR);
        helper.setBlock(corner.offset(4, 1, 2), Blocks.AIR);
        helper.setBlock(corner.offset(2, 0, 2), Blocks.AIR);
        helper.startSequence().thenExecuteAfter(LONG, () -> only(helper, water, corner.offset(-2, -6, -2), corner.offset(6, 3, 6))).thenSucceed();
    }

    /** There the fog of the pond holds and our shader keeps its hands off. */
    @GameTest(template = "empty", batch = "still_water_eye")
    public static void anEyeIsInAPondOnlyBelowItsSurface(GameTestHelper helper) {
        BlockPos low = new BlockPos(1, 20, 1), top = low.above(), spring = low.offset(2, 0, 0);
        helper.setBlock(low, pond(Look.values()[0], Direction.Axis.X));
        helper.setBlock(top, pond(Look.values()[0], Direction.Axis.X));
        helper.setBlock(spring, Blocks.WATER);
        eye(helper, low, 0.95, true);
        eye(helper, top, 0.8, true);
        eye(helper, top, 0.95, false);
        eye(helper, top.above(), 0.1, false);
        eye(helper, spring, 0.5, true);
        eye(helper, spring.above(), 0.1, false);
        helper.succeed();
    }

    private static void eye(GameTestHelper helper, BlockPos at, double high, boolean under) {
        Vec3 place = helper.absoluteVec(Vec3.atLowerCornerOf(at).add(0.5, high, 0.5));
        helper.assertTrue(Immersion.isBelowSurface(helper.getLevel(), place) == under, "an eye at " + high + " of block " + at + (under ? " is under water" : " is in the air"));
    }

    /** A space between blocks of a pond stays dry, and water that runs against a pond stops there. */
    @GameTest(template = "empty", batch = "still_water_source", timeoutTicks = 200)
    public static void aPondMakesNoSourceAndRunningWaterStopsAtIt(GameTestHelper helper) {
        BlockPos corner = new BlockPos(1, 20, 1), gap = corner.offset(2, 1, 2), spring = corner.offset(1, 1, 1);
        Map<BlockPos, BlockState> water = basin(helper, corner);
        water.remove(gap);
        helper.setBlock(gap, Blocks.AIR);
        helper.startSequence().thenExecuteAfter(LONG, () -> {
            only(helper, water, corner.offset(-2, -6, -2), corner.offset(6, 3, 6));
            helper.setBlock(spring, Blocks.WATER);
            helper.setBlock(gap.above(), Blocks.WATER);
            water.remove(spring);
        }).thenExecuteAfter(LONG, () -> {
            water.forEach((at, state) -> helper.assertTrue(helper.getBlockState(at) == state, "water changed the pond at " + at + " into " + helper.getBlockState(at)));
            helper.assertTrue(helper.getBlockState(gap).is(Blocks.WATER), "running water should fill the space the pond left");
        }).thenSucceed();
    }

    private static Player player(GameTestHelper helper, BlockPos over, Item held, float yaw) {
        Player player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "[pond]"));   // the game counts what a bucket does, for real players only
        Vec3 feet = helper.absoluteVec(Vec3.atBottomCenterOf(over));
        player.moveTo(feet.x, feet.y, feet.z, yaw, 90);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(held));
        return player;
    }

    @GameTest(template = "empty", batch = "still_water_bucket")
    public static void aBucketPoursAPondAndTakesItUp(GameTestHelper helper) {
        BlockPos floor = new BlockPos(2, 20, 2), at = floor.above();
        ServerLevel level = helper.getLevel();
        helper.setBlock(floor, Blocks.STONE);
        for (float yaw : new float[] {0, 90}) {
            Player player = player(helper, at.above(), BuildingParts.STILL_WATER_BUCKET.get(), yaw);
            ItemStack left = player.getMainHandItem().use(level, player, InteractionHand.MAIN_HAND).getObject();
            helper.assertTrue(left.is(Items.BUCKET) && left.getCount() == 1, "an empty bucket should be left, not " + left);
            helper.assertTrue(helper.getBlockState(at) == pond(Look.PLAIN, yaw == 0 ? Direction.Axis.Z : Direction.Axis.X), "poured " + helper.getBlockState(at));
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(BuildingParts.STILL_WATER_BUCKET.get()));
            helper.assertTrue(player.getMainHandItem().use(level, player, InteractionHand.MAIN_HAND).getObject().is(BuildingParts.STILL_WATER_BUCKET.get()), "a bucket poured into the same water should stay full");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            ItemStack full = player.getMainHandItem().use(level, player, InteractionHand.MAIN_HAND).getObject();
            helper.assertTrue(full.is(BuildingParts.STILL_WATER_BUCKET.get()), "the bucket should hold still water, not " + full);
            helper.assertTrue(helper.getBlockState(at).isAir(), "the pond should be gone");
        }
        helper.succeed();
    }

    private static Player looks(Player player, Vec3 from, Vec3 to) {
        Vec3 way = to.subtract(from);
        player.moveTo(from.x, from.y - player.getEyeHeight(), from.z, (float) Math.toDegrees(Math.atan2(-way.x, way.z)), (float) -Math.toDegrees(Math.atan2(way.y, way.horizontalDistance())));
        return player;
    }

    private static boolean pours(GameTestHelper helper, Player player) {
        return player.getMainHandItem().use(helper.getLevel(), player, InteractionHand.MAIN_HAND).getObject().is(Items.BUCKET);
    }

    /** Beyond the border of the world nothing is poured, though the block clicked lies inside it. */
    @GameTest(template = "empty", batch = "still_water_border")
    public static void aBucketPoursNothingWhereOneMayNotBuild(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos wall = new BlockPos(2, 20, 2), beside = wall.east();
        helper.setBlock(wall, Blocks.STONE);
        Player player = looks(player(helper, beside, BuildingParts.STILL_WATER_BUCKET.get(), 0), helper.absoluteVec(Vec3.atCenterOf(beside.east())), helper.absoluteVec(Vec3.atCenterOf(wall)));
        WorldBorder border = level.getWorldBorder();
        double x = border.getCenterX(), z = border.getCenterZ(), size = border.getSize();
        BlockPos at = helper.absolutePos(wall);
        try {
            border.setCenter(at.getX() + 1 - 50, at.getZ());
            border.setSize(100);
            helper.assertTrue(border.isWithinBounds(at) && !border.isWithinBounds(at.east()), "the border should run between the two");
            helper.assertFalse(pours(helper, player), "the bucket should stay full beyond the border");
        } finally {
            border.setCenter(x, z);
            border.setSize(size);
        }
        helper.assertTrue(helper.getBlockState(beside).isAir(), "beyond the border stands " + helper.getBlockState(beside));
        helper.assertTrue(pours(helper, player) && helper.getBlockState(beside).getBlock() instanceof StillWaterBlock, "inside the border it should pour");
        helper.succeed();
    }

    /** In adventure mode the bucket has to be allowed on the block clicked, also when that is grass the water takes the place of. */
    @GameTest(template = "empty", batch = "still_water_adventure")
    public static void anAdventurerPoursOnlyWhereTheBucketIsAllowed(GameTestHelper helper) {
        BlockPos floor = new BlockPos(2, 20, 2), grass = floor.above(), behind = grass.west();
        for (Block on : new Block[] {null, Blocks.STONE, Blocks.SHORT_GRASS}) {
            helper.setBlock(floor, Blocks.GRASS_BLOCK);
            helper.setBlock(grass, Blocks.SHORT_GRASS);
            helper.setBlock(behind, Blocks.STONE);
            Player player = looks(player(helper, grass, BuildingParts.STILL_WATER_BUCKET.get(), 0), helper.absoluteVec(Vec3.atCenterOf(grass).add(2, -0.2, 0)), helper.absoluteVec(Vec3.atCenterOf(grass).add(0, -0.2, 0)));
            player.getAbilities().mayBuild = false;
            if (on != null) {
                player.getMainHandItem().set(DataComponents.CAN_PLACE_ON, new AdventureModePredicate(List.of(BlockPredicate.Builder.block().of(on).build()), true));
            }
            boolean may = on == Blocks.SHORT_GRASS;
            helper.assertTrue(pours(helper, player) == may, "allowed on " + on + ", the bucket " + (may ? "should" : "should not") + " pour");
            helper.assertTrue(may ? helper.getBlockState(grass).getBlock() instanceof StillWaterBlock : helper.getBlockState(grass).is(Blocks.SHORT_GRASS), "allowed on " + on + ", there stands " + helper.getBlockState(grass));
        }
        helper.succeed();
    }

    /** No bucket is filled by water that stays, whoever asks; a dispenser takes up a pond as a hand does. */
    @GameTest(template = "empty", batch = "still_water_pickup")
    public static void onlyWaterThatIsGoneFillsABucket(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = new BlockPos(2, 20, 2), dispenser = at.west();
        BlockState water = pond(Look.GOLD, Direction.Axis.X);
        helper.setBlock(at, water);
        LevelAccessor refuses = (LevelAccessor) Proxy.newProxyInstance(StillWaterGameTests.class.getClassLoader(), new Class<?>[] {LevelAccessor.class}, (self, method, args) -> method.getReturnType() == boolean.class ? false : null);
        helper.assertTrue(((StillWaterBlock) water.getBlock()).pickupBlock(null, refuses, helper.absolutePos(at), water).isEmpty(), "a level that keeps its water should fill no bucket");
        helper.setBlock(dispenser, Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.EAST));
        DispenserBlockEntity store = helper.getBlockEntity(dispenser);
        store.setItem(0, new ItemStack(Items.BUCKET));
        helper.setBlock(dispenser.above(), Blocks.REDSTONE_BLOCK);
        helper.runAfterDelay(10, () -> {
            helper.assertTrue(store.getItem(0).is(BuildingParts.STILL_WATER_BUCKET.get()), "the dispenser holds " + store.getItem(0));
            helper.assertTrue(helper.getBlockState(at).isAir(), "the dispenser left " + helper.getBlockState(at));
            helper.succeed();
        });
    }

    /** Only a sneaking player with an empty hand meets the surface; each click gives the next look, and a hit takes nothing away. */
    @GameTest(template = "empty", batch = "still_water_look")
    public static void aSneakingHandPicksTheLook(GameTestHelper helper) {
        BlockPos floor = new BlockPos(2, 20, 2), at = floor.above();
        ServerLevel level = helper.getLevel();
        helper.setBlock(floor, Blocks.STONE);
        helper.setBlock(at, pond(Look.PLAIN, Direction.Axis.X));
        Player player = player(helper, at.above(), Items.AIR, 0);
        Vec3 eye = player.getEyePosition();
        for (boolean sneaks : new boolean[] {false, true}) {
            for (Item held : new Item[] {Items.AIR, Items.STICK}) {
                player.setShiftKeyDown(sneaks);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(held));
                BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(0, -5, 0), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
                BlockPos wanted = helper.absolutePos(sneaks && held == Items.AIR ? at : floor);
                helper.assertTrue(hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(wanted), (sneaks ? "sneaking" : "standing") + " with " + held + " one aims at " + hit.getBlockPos());
            }
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(helper.absolutePos(at)), Direction.UP, helper.absolutePos(at), false);
        for (int i = 1; i <= Look.values().length; i++) {
            helper.getBlockState(at).useWithoutItem(level, player, hit);
            helper.assertTrue(helper.getBlockState(at) == pond(Look.values()[i % Look.values().length], Direction.Axis.X), "click " + i + " gave " + helper.getBlockState(at));
        }
        helper.setBlock(at, pond(Look.BRIGHT, Direction.Axis.X));
        level.destroyBlock(helper.absolutePos(at), true);
        helper.assertTrue(helper.getBlockState(at) == pond(Look.BRIGHT, Direction.Axis.X), "a broken pond should close again as it was, not as " + helper.getBlockState(at));
        helper.assertTrue(pond(Look.GOLD, Direction.Axis.X).rotate(level, helper.absolutePos(at), Rotation.CLOCKWISE_90) == pond(Look.GOLD, Direction.Axis.Z), "a turned pond should turn its strokes");
        helper.assertFalse(Blocks.LILY_PAD.defaultBlockState().canSurvive(level, helper.absolutePos(at.above())), "the game's lily pad needs the game's water");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "still_water_swim", timeoutTicks = 200)
    public static void aPondPutsOutFireAndBreaksAFall(GameTestHelper helper) {
        BlockPos corner = new BlockPos(1, 20, 1);
        basin(helper, corner);
        Pig pig = helper.spawnWithNoFreeWill(EntityType.PIG, corner.offset(2, 14, 2)), dry = helper.spawnWithNoFreeWill(EntityType.PIG, corner.offset(9, 13, 2));
        helper.setBlock(corner.offset(9, 0, 2), Blocks.STONE);
        pig.igniteForSeconds(30);
        helper.startSequence().thenExecuteAfter(LONG, () -> {
            helper.assertTrue(pig.isInFluidType(BuildingParts.STILL_WATER_TYPE.get()), "the pig should be in the pond, not at " + helper.relativePos(pig.blockPosition()));
            helper.assertFalse(pig.isOnFire(), "the pond should put out fire");
            helper.assertTrue(pig.isAlive() && pig.getHealth() > pig.getMaxHealth() - 4, "a pond should break a fall of twelve blocks; health is " + pig.getHealth());
            helper.assertTrue(dry.getHealth() < dry.getMaxHealth(), "the same fall beside the pond should hurt; the pig is at " + helper.relativePos(dry.blockPosition()));
        }).thenSucceed();
    }

    /** A ship takes its pond along as it is, also when a wall of it is shot away. */
    @GameTest(template = "empty", batch = "still_water_ship", timeoutTicks = 200)
    public static void aPondStaysAboardAShipWithAHole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = SubLevelGameTests.dock(helper);
        BlockState stone = Blocks.STONE.defaultBlockState();
        List<BlockState> row = List.of(stone, pond(Look.BRIGHT, Direction.Axis.X), pond(Look.FAINT, Direction.Axis.Z), stone);
        Map<BlockPos, BlockState> ship = new HashMap<>();
        for (int i = 0; i < row.size(); i++) {
            ship.put(new BlockPos(i, 1, 0), row.get(i));
            ship.put(new BlockPos(i, 0, 0), stone);
        }
        ship.forEach((at, state) -> level.setBlock(dock.offset(at), state, Block.UPDATE_ALL));
        ServerSubLevel body = SubLevelAssemblyHelper.assembleBlocks(level, dock, ship.keySet().stream().map(at -> dock.offset(at)).toList(),
            new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX() + row.size() - 1, dock.getY() + 1, dock.getZ()));
        BlockPos home = body.getPlot().getCenterBlock();
        Runnable whole = () -> ship.forEach((at, state) -> helper.assertTrue(level.getBlockState(home.offset(at)) == state, "aboard at " + at + " stands " + level.getBlockState(home.offset(at)) + ", not " + state));
        whole.run();
        ship.forEach((at, state) -> helper.assertTrue(level.getBlockState(dock.offset(at)).isAir(), "left behind at the dock: " + level.getBlockState(dock.offset(at))));
        BlockPos wall = new BlockPos(3, 1, 0), floor = new BlockPos(1, 0, 0);
        for (BlockPos hole : List.of(wall, floor)) {
            level.setBlock(home.offset(hole), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            ship.put(hole, Blocks.AIR.defaultBlockState());
        }
        Pig pig = new Pig(EntityType.PIG, level);   // falls into the plain space of the row, which has a floor
        pig.moveTo(dock.getX() + 2.5, dock.getY() + 9, dock.getZ() + 0.5, 0, 0);
        level.addFreshEntity(pig);
        boolean[] wet = {false};
        helper.onEachTick(() -> wet[0] |= pig.isInFluidType(BuildingParts.STILL_WATER_TYPE.get()));
        helper.startSequence().thenExecuteAfter(LONG, () -> {
            whole.run();
            helper.assertTrue(wet[0] && pig.getHealth() == pig.getMaxHealth(), "a pig should fall into the pond aboard unhurt; in the water " + wet[0] + ", health " + pig.getHealth());
            pig.discard();
            for (BlockPos at : BlockPos.betweenClosed(home.offset(-2, -3, -2), home.offset(6, 3, 2))) {
                helper.assertTrue(level.getFluidState(at).isEmpty() || ship.containsKey(at.subtract(home)), "the pond ran to " + at.subtract(home));
            }
        }).thenSucceed();
    }
}
