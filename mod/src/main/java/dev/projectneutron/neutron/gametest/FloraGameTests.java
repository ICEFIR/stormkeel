package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.flora.BoughBlock;
import dev.projectneutron.neutron.flora.ClimbingFlowerBlock;
import dev.projectneutron.neutron.flora.CrownBlock;
import dev.projectneutron.neutron.flora.FaeFlora;
import dev.projectneutron.neutron.flora.FaeLilyBlock;
import dev.projectneutron.neutron.flora.GarlandBlock;
import dev.projectneutron.neutron.flora.HangingLanternBlock;
import dev.projectneutron.neutron.flora.HedgeBlock;
import dev.projectneutron.neutron.flora.LightCrystalBlock;
import dev.projectneutron.neutron.flora.NightFlowerBlock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.minecraft.advancements.critereon.BlockPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.AdventureModePredicate;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.WallSide;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.DeferredBlock;

/** The fae plants: where they stand, what falls with what, how a tree joins up and how a light crystal grows and is harvested. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FloraGameTests {
    private static final BlockPos FOOT = new BlockPos(2, 2, 2), GROUND = FOOT.below();

    private FloraGameTests() {}

    /** The first plant of a shape in the table. */
    private static Block of(String shape) {
        return FaeFlora.all().entrySet().stream().filter(e -> e.getKey().shape().equals(shape)).findFirst().orElseThrow().getValue().get();
    }

    private static List<Block> all(String shape) {
        return FaeFlora.all().entrySet().stream().filter(e -> e.getKey().shape().equals(shape)).map(e -> e.getValue().get()).toList();
    }

    /** Puts a plant down as a player does, by clicking a side of a block that is there. */
    private static boolean put(GameTestHelper helper, Block plant, BlockPos clicked, Direction side) {
        return put(helper, plant, clicked, side, 0);
    }

    private static boolean put(GameTestHelper helper, Block plant, BlockPos clicked, Direction side, double higher) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(helper.absolutePos(new BlockPos(0, 2, 0))));
        ItemStack stack = new ItemStack(plant);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockPos at = helper.absolutePos(clicked);
        Vec3 point = Vec3.atCenterOf(at).add(Vec3.atLowerCornerOf(side.getNormal()).scale(0.5)).add(0, higher, 0);
        stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(point, side, at, false)));
        return stack.isEmpty();
    }

    /** Counts what lies around as an item of the plant, and takes it away. */
    private static int dropped(GameTestHelper helper, Block plant) {
        List<ItemEntity> items = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(FOOT)).inflate(5), i -> i.getItem().is(plant.asItem()));
        int count = items.stream().mapToInt(i -> i.getItem().getCount()).sum();
        items.forEach(ItemEntity::discard);
        return count;
    }

    private static <T extends Comparable<T>> void is(GameTestHelper helper, BlockPos pos, net.minecraft.world.level.block.state.properties.Property<T> property, T wanted, String when) {
        BlockState state = helper.getBlockState(pos);
        helper.assertTrue(state.hasProperty(property) && state.getValue(property).equals(wanted), when + ": wanted " + property.getName() + "=" + wanted + ", got " + state);
    }

    private static void use(GameTestHelper helper, BlockPos pos, Player player) {
        BlockPos at = helper.absolutePos(pos);
        helper.getLevel().getBlockState(at).useWithoutItem(helper.getLevel(), player, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
    }

    @GameTest(template = "empty", batch = "flora")
    public static void everyFaePlantGivesItselfBack(GameTestHelper helper) {
        helper.assertTrue(FaeFlora.all().size() >= 10, "the table of plants is short: " + FaeFlora.all().keySet());
        for (Map.Entry<FaeFlora.Row, DeferredBlock<Block>> plant : FaeFlora.all().entrySet()) {
            Block block = plant.getValue().get();
            int most = 0;
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                List<ItemStack> drops = Block.getDrops(state, helper.getLevel(), helper.absolutePos(FOOT), null, null, new ItemStack(Items.IRON_AXE));
                boolean silent = block instanceof DoublePlantBlock && state.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER;
                int count = drops.stream().filter(s -> s.is(block.asItem())).mapToInt(ItemStack::getCount).sum();
                helper.assertTrue(count == (silent ? 0 : 1), state + " must drop itself " + (silent ? "from its lower half" : "once") + ", got " + drops);
                most = Math.max(most, state.getLightEmission());
            }
            helper.assertTrue(most == plant.getKey().light(), plant.getKey() + " gives light " + most);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "flora")
    public static void flowersStandOnSoilMossAndPearl(GameTestHelper helper) {
        for (String shape : List.of("low", "tall", "queen", "crystal", "bell", "fan", "night", "spire", "showpiece")) {
            Block plant = of(shape);
            boolean tall = plant instanceof DoublePlantBlock;
            for (Block ground : List.of(Blocks.GRASS_BLOCK, Blocks.MOSS_BLOCK, BuildingBlocks.PEARL.get())) {
                helper.setBlock(GROUND, ground);
                helper.assertTrue(put(helper, plant, GROUND, Direction.UP), shape + " must stand on " + ground);
                helper.assertBlockPresent(plant, FOOT);
                helper.assertTrue(helper.getBlockState(FOOT.above()).is(plant) == tall, shape + " has the wrong height on " + ground);
                helper.setBlock(GROUND, Blocks.AIR);
                helper.assertBlockPresent(Blocks.AIR, FOOT);
                helper.assertBlockPresent(Blocks.AIR, FOOT.above());
                int left = dropped(helper, plant);
                helper.assertTrue(left == 1, shape + " must fall off as one item without its ground, got " + left);
            }
            helper.setBlock(GROUND, Blocks.STONE);
            helper.assertTrue(!put(helper, plant, GROUND, Direction.UP), shape + " must not stand on stone");
        }
        helper.setBlock(GROUND, Blocks.GRASS_BLOCK);
        helper.setBlock(FOOT.above(), Blocks.STONE);
        helper.assertTrue(!put(helper, of("tall"), GROUND, Direction.UP), "a tall flower needs two free blocks");
        helper.setBlock(FOOT.above(), Blocks.AIR);
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "flora")
    public static void aLilyFloatsAndChangesByHand(GameTestHelper helper) {
        Block lily = of("lily");
        helper.setBlock(GROUND, Blocks.WATER);
        BlockState state = lily.defaultBlockState();
        helper.assertTrue(state.canSurvive(helper.getLevel(), helper.absolutePos(FOOT)), "a lily floats on water");
        helper.setBlock(FOOT, state);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        use(helper, FOOT, player);
        is(helper, FOOT, FaeLilyBlock.FORM, FaeLilyBlock.Form.BLOOM, "without sneaking nothing changes");
        player.setShiftKeyDown(true);
        for (FaeLilyBlock.Form form : List.of(FaeLilyBlock.Form.BUD, FaeLilyBlock.Form.PAD, FaeLilyBlock.Form.BLOOM)) {
            use(helper, FOOT, player);
            is(helper, FOOT, FaeLilyBlock.FORM, form, "sneaking with an empty hand");
        }
        helper.setBlock(GROUND, Blocks.STONE);
        helper.assertBlockPresent(Blocks.AIR, FOOT);
        helper.succeed();
    }

    /** By the item, on the water one looks at; in adventure mode only with leave to build on water. */
    @GameTest(template = "empty", batch = "flora")
    public static void aLilyIsPutOnTheWaterOneLooksAt(GameTestHelper helper) {
        Block lily = of("lily");
        helper.setBlock(GROUND, Blocks.WATER);
        FakePlayer player = FakePlayerFactory.getMinecraft(helper.getLevel());
        BlockPos water = helper.absolutePos(GROUND);
        player.moveTo(water.getX() + 0.5, water.getY() + 1.2, water.getZ() + 0.5, 0, 90);
        for (int round = 0; round < 3; round++) {   // may build, may not, may build on water
            player.gameMode.changeGameModeForPlayer(round == 0 ? GameType.SURVIVAL : GameType.ADVENTURE);
            ItemStack stack = new ItemStack(lily);
            if (round == 2) {
                stack.set(DataComponents.CAN_PLACE_ON, new AdventureModePredicate(List.of(BlockPredicate.Builder.block().of(Blocks.WATER).build()), true));
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            stack.use(helper.getLevel(), player, InteractionHand.MAIN_HAND);
            helper.assertTrue(helper.getBlockState(FOOT).is(round == 1 ? Blocks.AIR : lily), "round " + round + ": above the water is " + helper.getBlockState(FOOT));
            helper.setBlock(FOOT, Blocks.AIR);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "flora")
    public static void aClimberNeedsItsWallAndFlowersAtTheTop(GameTestHelper helper) {
        Block climber = of("climber");
        for (Direction out : Direction.Plane.HORIZONTAL) {
            BlockPos wall = FOOT.relative(out.getOpposite());
            helper.setBlock(wall, BuildingBlocks.PEARL.get());
            helper.setBlock(wall.above(), BuildingBlocks.PEARL.get());
            helper.assertTrue(put(helper, climber, wall, out) && put(helper, climber, wall.above(), out), "a climber must hold on to a wall that looks " + out);
            is(helper, FOOT, ClimbingFlowerBlock.FACING, out, "on the wall");
            is(helper, FOOT, ClimbingFlowerBlock.TOP, false, "below another");
            is(helper, FOOT.above(), ClimbingFlowerBlock.TOP, true, "the topmost");
            helper.setBlock(wall.above(), Blocks.AIR);
            helper.assertBlockPresent(Blocks.AIR, FOOT.above());
            is(helper, FOOT, ClimbingFlowerBlock.TOP, true, "after the upper one fell");
            helper.setBlock(wall, Blocks.AIR);
            helper.assertBlockPresent(Blocks.AIR, FOOT);
            int left = dropped(helper, climber);
            helper.assertTrue(left == 2, "two climbers must fall as two items, got " + left);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "flora")
    public static void aLanternHangsAtTheEndOfItsStrand(GameTestHelper helper) {
        Block lantern = of("lantern");
        BlockPos ceiling = FOOT.above(3);
        helper.setBlock(ceiling, BuildingBlocks.PEARL.get());
        for (BlockPos above = ceiling; above.getY() > FOOT.getY(); above = above.below()) {
            helper.assertTrue(put(helper, lantern, above, Direction.DOWN), "a lantern must hang below " + helper.getBlockState(above));
        }
        is(helper, FOOT.above(2), HangingLanternBlock.TIP, false, "at the ceiling");
        is(helper, FOOT.above(), HangingLanternBlock.TIP, false, "in the middle");
        is(helper, FOOT, HangingLanternBlock.TIP, true, "at the end");
        helper.assertTrue(helper.getBlockState(FOOT).getLightEmission() > 0 && helper.getBlockState(FOOT.above()).getLightEmission() == 0, "only the end gives light");
        helper.setBlock(FOOT, Blocks.AIR);
        is(helper, FOOT.above(), HangingLanternBlock.TIP, true, "after the end was cut off");
        helper.setBlock(ceiling, Blocks.AIR);
        helper.assertBlockPresent(Blocks.AIR, FOOT.above(2));
        helper.assertBlockPresent(Blocks.AIR, FOOT.above());
        helper.succeed();
    }

    /** Its crown is higher than the ceiling of the test room, so the room is left open. */
    @GameTest(template = "empty", batch = "flora", skyAccess = true)
    public static void aTreeJoinsUp(GameTestHelper helper) {
        Block bough = of("bough"), crown = of("tier");
        helper.setBlock(GROUND, Blocks.GRASS_BLOCK);
        for (int i = 0; i < 4; i++) {
            helper.assertTrue(put(helper, bough, GROUND.above(i), Direction.UP), "a trunk is stacked");
        }
        BoughBlock.Girth[] wanted = {BoughBlock.Girth.THICK, BoughBlock.Girth.THICK, BoughBlock.Girth.MIDDLE, BoughBlock.Girth.THIN};
        for (int i = 0; i < 4; i++) {
            is(helper, FOOT.above(i), BoughBlock.GIRTH, wanted[i], "piece " + i);
            is(helper, FOOT.above(i), BoughBlock.ROOTS, i == 0, "piece " + i);
            is(helper, FOOT.above(i), BoughBlock.FACING, helper.getBlockState(FOOT).getValue(BoughBlock.FACING), "one bend for the whole trunk");
        }
        helper.assertTrue(put(helper, crown, FOOT.above(3), Direction.UP), "a crown on top");
        is(helper, FOOT.above(4), CrownBlock.PLACE, CrownBlock.Place.SEATED, "on the trunk");
        helper.assertTrue(put(helper, crown, FOOT.above(1), Direction.EAST, -0.3) && put(helper, crown, FOOT.above(1), Direction.WEST, 0.3), "crowns beside the trunk");
        is(helper, FOOT.above().east(), CrownBlock.PLACE, CrownBlock.Place.HANGING, "clicked low");
        is(helper, FOOT.above().west(), CrownBlock.PLACE, CrownBlock.Place.RAISED, "clicked high");
        is(helper, FOOT.above(), BoughBlock.ARMS.get(Direction.EAST), BoughBlock.Arm.LOW, "towards the low crown");
        is(helper, FOOT.above(), BoughBlock.ARMS.get(Direction.WEST), BoughBlock.Arm.HIGH, "towards the high crown");
        is(helper, FOOT.above(), BoughBlock.ARMS.get(Direction.NORTH), BoughBlock.Arm.NONE, "where no crown is");
        BlockState turned = helper.getBlockState(FOOT.above()).rotate(helper.getLevel(), helper.absolutePos(FOOT.above()), Rotation.CLOCKWISE_90);
        helper.assertTrue(turned.getValue(BoughBlock.ARMS.get(Direction.SOUTH)) == BoughBlock.Arm.LOW && turned.getValue(BoughBlock.ARMS.get(Direction.NORTH)) == BoughBlock.Arm.HIGH, "arms turn with the trunk, got " + turned);
        helper.setBlock(FOOT.above().east(), Blocks.AIR);
        is(helper, FOOT.above(), BoughBlock.ARMS.get(Direction.EAST), BoughBlock.Arm.NONE, "after its crown is gone");
        helper.setBlock(FOOT.above(3), Blocks.AIR);
        is(helper, FOOT.above(2), BoughBlock.GIRTH, BoughBlock.Girth.THIN, "the new top");
        is(helper, FOOT.above(1), BoughBlock.GIRTH, BoughBlock.Girth.MIDDLE, "below the new top");
        is(helper, FOOT.above(4), CrownBlock.PLACE, CrownBlock.Place.HANGING, "without its trunk");
        helper.succeed();
    }

    /** Crowns reach into each other; drawn exactly on the grid, their leaves would lie in one plane. */
    @GameTest(template = "empty", batch = "flora")
    public static void neighbouringCrownsAreDrawnAHairApart(GameTestHelper helper) {
        BlockState crown = of("tier").defaultBlockState();
        int same = 0;
        for (BlockPos at : BlockPos.betweenClosed(0, 0, 0, 31, 0, 31)) {
            Vec3 one = crown.getOffset(helper.getLevel(), at), two = crown.getOffset(helper.getLevel(), at.east());
            helper.assertTrue(Math.max(Math.abs(one.x), Math.max(Math.abs(one.y), Math.abs(one.z))) <= 0.031, "more than half a pixel: " + one);
            same += one.equals(two) ? 1 : 0;
        }
        helper.assertTrue(same < 10, "of 1024 pairs so many lie alike: " + same);
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "flora")
    public static void aLightCrystalIsHarvestedAndStartsAnew(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        LightCrystalBlock crystal = (LightCrystalBlock) of("crystal");
        BlockPos at = helper.absolutePos(FOOT);
        helper.setBlock(GROUND, Blocks.GRASS_BLOCK);
        helper.setBlock(FOOT, crystal);
        crystal.grow(level.getBlockState(at), level, at);
        is(helper, FOOT, LightCrystalBlock.AGE, 1, "after one step");
        helper.setBlock(FOOT.above(), Blocks.STONE);
        crystal.grow(level.getBlockState(at), level, at);
        is(helper, FOOT, LightCrystalBlock.AGE, 1, "without room above");
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        for (int half = 0; half < 2; half++) {
            helper.setBlock(FOOT, crystal.defaultBlockState().setValue(LightCrystalBlock.AGE, 1));
            helper.setBlock(FOOT.above(), Blocks.AIR);
            crystal.grow(level.getBlockState(at), level, at);
            is(helper, FOOT, LightCrystalBlock.AGE, 2, "ripe");
            is(helper, FOOT.above(), LightCrystalBlock.HALF, DoubleBlockHalf.UPPER, "ripe");
            use(helper, FOOT.above(half), player);
            is(helper, FOOT, LightCrystalBlock.AGE, 0, "harvested");
            helper.assertBlockPresent(Blocks.AIR, FOOT.above());
            int got = dropped(helper, crystal);
            helper.assertTrue(got == 1, "a harvest gives one, got " + got);
            use(helper, FOOT, player);
            helper.assertTrue(dropped(helper, crystal) == 0, "a bud gives nothing");
        }
        for (int half = 0; half < 2; half++) {   // broken instead of harvested
            helper.setBlock(FOOT, crystal.defaultBlockState().setValue(LightCrystalBlock.AGE, 1));
            crystal.grow(level.getBlockState(at), level, at);
            level.destroyBlock(at.above(half), true);
            int got = dropped(helper, crystal);
            helper.assertTrue(got == (half == 0 ? 2 : 1), "breaking half " + half + " gives " + got);
            helper.assertTrue(helper.getBlockState(FOOT).is(half == 0 ? Blocks.AIR : crystal), "what is left of half " + half + ": " + helper.getBlockState(FOOT));
            helper.assertBlockPresent(Blocks.AIR, FOOT.above());
        }
        helper.succeed();
    }

    /** At the top of the world it cannot ripen, and halves that do not belong together leave their neighbours alone. */
    @GameTest(template = "empty", batch = "flora")
    public static void aLightCrystalKeepsToItsOwnHalves(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        LightCrystalBlock crystal = (LightCrystalBlock) of("crystal");
        int quiet = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
        BlockPos highest = helper.absolutePos(FOOT).atY(level.getMaxBuildHeight() - 1);
        BlockState growing = crystal.defaultBlockState().setValue(LightCrystalBlock.AGE, 1);
        level.setBlock(highest.below(), Blocks.GRASS_BLOCK.defaultBlockState(), quiet);
        level.setBlock(highest, growing, quiet);
        crystal.grow(growing, level, highest);
        BlockState after = level.getBlockState(highest);
        level.setBlock(highest, Blocks.AIR.defaultBlockState(), quiet);
        level.setBlock(highest.below(), Blocks.AIR.defaultBlockState(), quiet);
        helper.assertTrue(after == growing, "nothing ripens at the top of the world, got " + after);

        BlockPos foot = helper.absolutePos(FOOT);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        BlockState lower = growing.setValue(LightCrystalBlock.AGE, LightCrystalBlock.RIPE), upper = lower.setValue(LightCrystalBlock.HALF, DoubleBlockHalf.UPPER);
        level.setBlock(foot, Blocks.GOLD_BLOCK.defaultBlockState(), quiet);
        level.setBlock(foot.above(), upper, quiet);
        use(helper, FOOT.above(), player);
        helper.assertBlockPresent(Blocks.GOLD_BLOCK, FOOT);
        level.setBlock(foot, lower, quiet);
        level.setBlock(foot.above(), Blocks.GOLD_BLOCK.defaultBlockState(), quiet);
        crystal.playerWillDestroy(level, foot, lower, helper.makeMockPlayer(GameType.CREATIVE));
        helper.assertBlockPresent(Blocks.GOLD_BLOCK, FOOT.above());
        level.setBlock(foot, Blocks.AIR.defaultBlockState(), quiet);
        level.setBlock(foot.above(), Blocks.AIR.defaultBlockState(), quiet);
        helper.succeed();
    }

    /** By day under the open sky it grows; under a roof or at night it does not. */
    @GameTest(template = "empty", batch = "flora_sun", timeoutTicks = 200, skyAccess = true)
    public static void aLightCrystalGrowsOnlyInTheSun(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Block crystal = of("crystal");
        BlockPos open = helper.absolutePos(FOOT), covered = open.offset(2, 0, 2);
        long before = level.getDayTime();
        for (BlockPos at : List.of(open, covered)) {
            level.setBlockAndUpdate(at.below(), Blocks.GRASS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(at, crystal.defaultBlockState());
        }
        level.setBlockAndUpdate(covered.above(2), Blocks.STONE.defaultBlockState());
        level.setDayTime(18000);
        helper.runAfterDelay(20, () -> {
            tick(level, open);
            helper.assertTrue(level.getBlockState(open).getValue(LightCrystalBlock.AGE) == 0, "it grew at night");
            level.setDayTime(6000);
        });
        helper.runAfterDelay(40, () -> {
            tick(level, open);
            tick(level, covered);
            level.setDayTime(before);
            helper.assertTrue(level.getBlockState(covered).getValue(LightCrystalBlock.AGE) == 0, "it grew under a roof");
            helper.assertTrue(level.getBlockState(open).getValue(LightCrystalBlock.AGE) == LightCrystalBlock.RIPE, "it did not ripen in the sun: " + level.getBlockState(open));
            helper.succeed();
        });
    }

    private static void tick(ServerLevel level, BlockPos at) {
        RandomSource dice = RandomSource.create(7);
        for (int i = 0; i < 100; i++) {
            if (level.getBlockState(at).isRandomlyTicking()) {
                level.getBlockState(at).randomTick(level, at, dice);
            }
        }
    }

    /** It opens and closes one step at a time, and neighbours do not move together. */
    @GameTest(template = "empty", batch = "flora_night", timeoutTicks = 900)
    public static void aNightFlowerOpensSlowly(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long before = level.getDayTime();
        level.setDayTime(6000);
        Block flower = of("night");
        BlockPos first = helper.absolutePos(FOOT);
        List<BlockPos> bed = List.of(first, first.east(), first.south(), first.east().south());
        for (BlockPos at : bed) {
            level.setBlockAndUpdate(at.below(), Blocks.MOSS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(at, flower.defaultBlockState());
        }
        List<Integer> seen = new ArrayList<>(List.of(0));
        int[] done = new int[bed.size()];
        helper.onEachTick(() -> {
            int open = level.getBlockState(first).getValue(NightFlowerBlock.OPEN);
            if (open != seen.getLast()) {
                seen.add(open);
            }
            for (int i = 0; i < done.length; i++) {
                if (done[i] == 0 && level.getBlockState(bed.get(i)).getValue(NightFlowerBlock.OPEN) == NightFlowerBlock.WIDE) {
                    done[i] = (int) helper.getTick();
                }
            }
        });
        helper.runAfterDelay(5, () -> tick(level, first));
        helper.runAfterDelay(100, () -> {
            helper.assertTrue(level.getBlockState(first).getValue(NightFlowerBlock.OPEN) == 0, "it must stay closed by day");
            level.setDayTime(18000);
        });
        helper.runAfterDelay(110, () -> {
            bed.forEach(at -> tick(level, at));
        });
        helper.runAfterDelay(400, () -> {
            helper.assertTrue(Arrays.stream(done).allMatch(d -> d > 0), "all must be open, but did so at " + Arrays.toString(done));
            helper.assertTrue(Arrays.stream(done).distinct().count() > 1, "a bed must not open in one moment, but did so at " + Arrays.toString(done));
            level.setDayTime(6000);
        });
        helper.runAfterDelay(410, () -> tick(level, first));
        helper.runAfterDelay(700, () -> {
            level.setDayTime(before);
            helper.assertTrue(seen.equals(List.of(0, 1, 2, 3, 2, 1, 0)), "one step at a time, there and back, but it went " + seen);
            helper.succeed();
        });
    }

    @GameTest(template = "empty", batch = "flora")
    public static void reedStandsInShallowWater(GameTestHelper helper) {
        Block reed = of("reed");
        helper.setBlock(GROUND, Blocks.SAND);
        helper.assertTrue(put(helper, reed, GROUND, Direction.UP), "reed stands on dry sand");
        is(helper, FOOT, BlockStateProperties.WATERLOGGED, false, "on dry sand");
        BooleanProperty wet = (BooleanProperty) reed.getStateDefinition().getProperty("wet");
        is(helper, FOOT.above(), wet, false, "over a dry foot");
        helper.setBlock(FOOT, helper.getBlockState(FOOT).setValue(BlockStateProperties.WATERLOGGED, true));
        is(helper, FOOT.above(), wet, true, "after a bucket of water");
        helper.getLevel().removeBlock(helper.absolutePos(FOOT), false);
        helper.setBlock(FOOT, Blocks.WATER);
        helper.assertTrue(put(helper, reed, GROUND, Direction.UP), "reed stands in water one block deep");
        is(helper, FOOT, BlockStateProperties.WATERLOGGED, true, "in water");
        is(helper, FOOT.above(), BlockStateProperties.WATERLOGGED, false, "its head");
        is(helper, FOOT.above(), wet, true, "over a foot in water");
        SimpleWaterloggedBlock vessel = (SimpleWaterloggedBlock) reed;
        BlockPos foot = helper.absolutePos(FOOT);
        helper.assertTrue(!vessel.canPlaceLiquid(null, helper.getLevel(), foot, helper.getBlockState(FOOT), Fluids.WATER), "a wet foot takes no second bucket");
        helper.assertTrue(!vessel.canPlaceLiquid(null, helper.getLevel(), foot.above(), helper.getBlockState(FOOT.above()), Fluids.WATER), "its head takes no water");
        for (int half = 0; half < 2; half++) {   // broken in the water, by either half
            helper.setBlock(FOOT, Blocks.WATER);
            dropped(helper, reed);
            helper.assertTrue(put(helper, reed, GROUND, Direction.UP), "reed stands in the water again");
            helper.getLevel().destroyBlock(foot.above(half), true);
            helper.assertBlockPresent(Blocks.AIR, FOOT.above());
            helper.assertTrue(helper.getBlockState(FOOT).is(Blocks.WATER) && helper.getLevel().getFluidState(foot).isSource(), "the water stays when half " + half + " is broken, got " + helper.getBlockState(FOOT));
            int got = dropped(helper, reed);
            helper.assertTrue(got == 1, "one reed from half " + half + ", got " + got);
        }
        helper.setBlock(FOOT, Blocks.WATER);
        helper.setBlock(FOOT.above(), Blocks.WATER);
        helper.assertTrue(!put(helper, reed, GROUND, Direction.UP), "reed must not stand in deep water");
        helper.setBlock(FOOT.above(), Blocks.AIR);
        helper.setBlock(FOOT, Blocks.AIR);
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "flora")
    public static void aGarlandHangsOnWallsAndRailings(GameTestHelper helper) {
        Block garland = of("garland");
        for (Block holder : List.of(BuildingBlocks.PEARL.get(), Blocks.OAK_FENCE, Blocks.OAK_SLAB, Blocks.IRON_BARS, Blocks.CHEST, Blocks.COBBLESTONE_WALL)) {
            BlockPos behind = FOOT.north();
            helper.setBlock(behind, holder);
            helper.assertTrue(put(helper, garland, behind, Direction.SOUTH), "a garland must hang on " + holder);
            boolean railing = holder == Blocks.OAK_FENCE || holder == Blocks.IRON_BARS;
            is(helper, FOOT, GarlandBlock.CLOSE, railing, "on " + holder);
            helper.setBlock(behind, railing ? Blocks.COBBLESTONE_WALL : Blocks.OAK_FENCE);
            is(helper, FOOT, GarlandBlock.CLOSE, !railing, "after another holder took the place of " + holder);
            helper.setBlock(behind, Blocks.AIR);
            helper.assertBlockPresent(Blocks.AIR, FOOT);
        }
        BlockState wall = Blocks.COBBLESTONE_WALL.defaultBlockState().setValue(WallBlock.UP, false).setValue(WallBlock.EAST_WALL, WallSide.LOW).setValue(WallBlock.WEST_WALL, WallSide.LOW);
        helper.setBlock(FOOT.north(), wall);
        helper.assertTrue(put(helper, garland, FOOT.north(), Direction.SOUTH), "a garland must hang between the posts of a wall");
        is(helper, FOOT, GarlandBlock.CLOSE, true, "between the posts of a wall");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "flora")
    public static void coloursOfOneKindGrowTogether(GameTestHelper helper) {
        List<Block> lanterns = all("lantern"), climbers = all("climber");
        helper.assertTrue(lanterns.size() > 1 && climbers.size() > 1, "more than one colour of each");
        BlockPos ceiling = FOOT.above(2);
        helper.setBlock(ceiling, BuildingBlocks.PEARL.get());
        helper.assertTrue(put(helper, lanterns.get(0), ceiling, Direction.DOWN) && put(helper, lanterns.get(1), FOOT.above(), Direction.DOWN), "one colour hangs below another");
        is(helper, FOOT.above(), HangingLanternBlock.TIP, false, "above another colour");
        helper.setBlock(FOOT, Blocks.AIR);
        is(helper, FOOT.above(), HangingLanternBlock.TIP, true, "after the other colour is gone");
        helper.setBlock(ceiling, Blocks.AIR);
        for (int i = 0; i < 2; i++) {
            helper.setBlock(FOOT.north().above(i), BuildingBlocks.PEARL.get());
            helper.assertTrue(put(helper, climbers.get(i), FOOT.north().above(i), Direction.SOUTH), "a climber of colour " + i);
        }
        is(helper, FOOT, ClimbingFlowerBlock.TOP, false, "below another colour");
        is(helper, FOOT.above(), ClimbingFlowerBlock.TOP, true, "the topmost");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "flora")
    public static void onlyTheLowestHedgeHasAFoot(GameTestHelper helper) {
        Block hedge = of("hedge");
        helper.setBlock(GROUND, Blocks.STONE);
        helper.assertTrue(put(helper, hedge, GROUND, Direction.UP) && put(helper, hedge, FOOT, Direction.UP), "hedges stack");
        is(helper, FOOT, HedgeBlock.FOOT, true, "the lowest");
        is(helper, FOOT.above(), HedgeBlock.FOOT, false, "the upper one");
        helper.setBlock(FOOT, Blocks.AIR);
        is(helper, FOOT.above(), HedgeBlock.FOOT, true, "without the lower one");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "flora")
    public static void boneMealGivesAnotherFlower(GameTestHelper helper) {
        helper.setBlock(GROUND, Blocks.GRASS_BLOCK);
        for (String shape : List.of("low", "tall", "queen", "bell", "spire", "night")) {
            helper.assertTrue(put(helper, of(shape), GROUND, Direction.UP), shape + " stands");
            helper.assertTrue(BoneMealItem.growCrop(new ItemStack(Items.BONE_MEAL), helper.getLevel(), helper.absolutePos(FOOT)), shape + " takes bone meal");
            int got = dropped(helper, of(shape));
            helper.assertTrue(got == 1, "bone meal gives one more " + shape + ", got " + got);
            helper.getLevel().removeBlock(helper.absolutePos(FOOT), false);
            dropped(helper, of(shape));
        }
        helper.setBlock(FOOT, of("crystal"));
        helper.assertTrue(!BoneMealItem.growCrop(new ItemStack(Items.BONE_MEAL), helper.getLevel(), helper.absolutePos(FOOT)), "a crystal lives on light, not on bone meal");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "flora")
    public static void everyFaePlantHasItsRecipe(GameTestHelper helper) {
        for (Map.Entry<FaeFlora.Row, DeferredBlock<Block>> plant : FaeFlora.all().entrySet()) {
            var recipe = helper.getLevel().getRecipeManager().byKey(plant.getValue().getId());
            helper.assertTrue(recipe.isPresent(), "no recipe was loaded for " + plant.getKey().id());
            helper.assertTrue(recipe.get().value().getResultItem(helper.getLevel().registryAccess()).is(plant.getValue().get().asItem()), "the recipe makes something else than " + plant.getKey().id());
            helper.assertTrue(recipe.get().value().getIngredients().stream().noneMatch(i -> i.isEmpty() || i.getItems().length == 0 || i.getItems()[0].is(Items.BARRIER)), "an ingredient of " + plant.getKey().id() + " does not exist");
        }
        helper.succeed();
    }
}
