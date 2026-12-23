package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.flora.FaeCherry;
import dev.projectneutron.neutron.flora.FaeDecor;
import dev.projectneutron.neutron.flora.FaeFlora;
import dev.projectneutron.neutron.flora.FaeSaplingBlock;
import dev.projectneutron.neutron.flora.HangingLanternBlock;
import dev.projectneutron.neutron.flora.HolderEntity;
import dev.projectneutron.neutron.flora.PetalCarpetBlock;
import dev.projectneutron.neutron.flora.ShelfBlock;
import dev.projectneutron.neutron.flora.TrunkBlock;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The fae cherry: trees grow whole, pieces join and part, and nothing is lost when one breaks. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CherryGameTests {
    private static final BlockPos POS = new BlockPos(2, 2, 2), HIGH = new BlockPos(2, 30, 2);   // a tree is wider than the room and must clear its walls

    private CherryGameTests() {}

    private static Set<BlockPos> grown(ServerLevel level, BlockPos foot) {
        Set<BlockPos> tree = new HashSet<>();
        BlockPos.betweenClosedStream(foot.offset(-9, 0, -9), foot.offset(9, 10, 9)).filter(p -> level.getBlockState(p).getBlock() instanceof ShelfBlock || FaeCherry.kinds().values().stream().anyMatch(k -> level.getBlockState(p).is(k.trunk().get())))
            .forEach(p -> tree.add(p.immutable()));
        return tree;
    }

    private static void joined(GameTestHelper helper, ServerLevel level, Set<BlockPos> tree) {
        for (BlockPos at : tree) {
            BlockState state = level.getBlockState(at);
            if (state.getBlock() instanceof ShelfBlock) {
                for (Direction way : Direction.values()) {
                    helper.assertTrue(state.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(way)) == tree.contains(at.relative(way)), "the shelf at " + at + " must know what is " + way);
                }
            }
        }
    }

    private static int dropped(ServerLevel level, BlockPos at, Block block) {
        return Block.getDrops(level.getBlockState(at), level, at, null).stream().filter(s -> s.is(block.asItem())).mapToInt(ItemStack::getCount).sum();
    }

    @GameTest(template = "empty", batch = "cherry_grow", skyAccess = true)
    public static void aSaplingGrowsIntoAWholeTree(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos foot = helper.absolutePos(HIGH);
        ModuleGameTests.whenOver(helper, () -> grown(level, foot).forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)));
        for (FaeCherry.Kind kind : FaeCherry.kinds().values()) {
            level.setBlockAndUpdate(foot.below(), BuildingBlocks.PEARL.get().defaultBlockState());
            level.setBlockAndUpdate(foot, kind.sapling().get().defaultBlockState());
            helper.assertTrue(level.getBlockState(foot).is(kind.sapling().get()), "a sapling must stand on pearl");
            helper.assertTrue(kind.sapling().get().grow(level, foot, level.getRandom()), "it must grow where there is room");
            Set<BlockPos> tree = grown(level, foot);
            helper.assertTrue(tree.contains(foot) && tree.size() > 40, "a whole tree, not " + tree.size() + " blocks");
            joined(helper, level, tree);
            helper.assertTrue(tree.stream().allMatch(p -> dropped(level, p, level.getBlockState(p).getBlock()) == 1), "every piece must give itself back once");
            tree.forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));

            level.setBlockAndUpdate(foot, kind.sapling().get().defaultBlockState());
            level.setBlockAndUpdate(foot.above(), Blocks.STONE.defaultBlockState());
            helper.assertFalse(kind.sapling().get().grow(level, foot, level.getRandom()), "under a stone there is no room");
            helper.assertTrue(level.getBlockState(foot).is(kind.sapling().get()) && level.getBlockState(foot.above()).is(Blocks.STONE), "and nothing may change");
            level.setBlockAndUpdate(foot.above(), Blocks.AIR.defaultBlockState());
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "cherry_shapes", skyAccess = true)
    public static void everyShapeFitsInEveryTurn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos foot = helper.absolutePos(HIGH);
        FaeSaplingBlock sapling = FaeCherry.kinds().get("cerisel").sapling().get();
        helper.assertTrue(FaeCherry.shapes().size() == 4, "four shapes, not " + FaeCherry.shapes());
        ModuleGameTests.whenOver(helper, () -> grown(level, foot).forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)));
        for (String shape : FaeCherry.shapes()) {
            for (Rotation turn : Rotation.values()) {
                Map<BlockPos, BlockState> plan = sapling.tree(shape, turn, foot);
                FaeSaplingBlock.plant(level, plan);
                Set<BlockPos> tree = grown(level, foot);
                helper.assertTrue(tree.equals(plan.keySet()), shape + " turned " + turn + " must stand as planned");
                joined(helper, level, tree);
                tree.forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "cherry")
    public static void shelvesJoinAndPart(GameTestHelper helper) {
        Block crown = FaeCherry.kinds().get("cerisel").crown().get();
        helper.setBlock(POS, crown);
        helper.setBlock(POS.east(), FaeCherry.kinds().get("lunarel").crown().get());
        helper.setBlock(POS.above(), Blocks.STONE);
        BlockState state = helper.getBlockState(POS);
        helper.assertTrue(state.getValue(PipeBlock.EAST) && !state.getValue(PipeBlock.WEST) && !state.getValue(PipeBlock.UP), "a shelf joins other shelves, not stone: " + state);
        helper.setBlock(POS.east(), Blocks.AIR);
        helper.assertFalse(helper.getBlockState(POS).getValue(PipeBlock.EAST), "and closes again when one goes");
        helper.succeed();
    }

    /** A new tree beside an old trunk joins it, and the old shelf notices the new one. */
    @GameTest(template = "empty", batch = "cherry_beside", skyAccess = true)
    public static void aTreeJoinsWhatStandsBesideIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos foot = helper.absolutePos(HIGH);
        FaeCherry.Kind kind = FaeCherry.kinds().get("cerisel");
        ModuleGameTests.whenOver(helper, () -> grown(level, foot).forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)));
        Map<BlockPos, BlockState> plan = kind.sapling().get().tree("bent", Rotation.NONE, foot);
        List<BlockPos> outside = plan.keySet().stream().filter(p -> plan.get(p).getBlock() instanceof ShelfBlock).flatMap(p -> Direction.Plane.HORIZONTAL.stream().map(p::relative)).filter(p -> !plan.containsKey(p)).distinct().limit(2).toList();
        level.setBlockAndUpdate(outside.getFirst(), kind.trunk().get().defaultBlockState());
        level.setBlockAndUpdate(outside.getLast(), kind.crown().get().defaultBlockState());
        FaeSaplingBlock.plant(level, plan);
        joined(helper, level, grown(level, foot));
        helper.succeed();
    }

    /** Clicking on a leaning piece puts the next one where it leads, or nowhere. */
    @GameTest(template = "empty", batch = "cherry")
    public static void aLeaningTrunkNeverReplacesWhatIsInTheWay(GameTestHelper helper) {
        TrunkBlock trunk = FaeCherry.kinds().get("cerisel").trunk().get();
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(Vec3.atCenterOf(helper.absolutePos(new BlockPos(1, 1, 4))));
        for (Direction side : List.of(Direction.EAST, Direction.UP)) {
            for (boolean room : new boolean[] {false, true}) {
                helper.setBlock(POS, trunk.defaultBlockState().setValue(TrunkBlock.FORM, TrunkBlock.Form.LEAN).setValue(TrunkBlock.FACING, Direction.EAST));
                helper.setBlock(POS.east(), Blocks.AIR);
                Block over = side == Direction.UP ? Blocks.AIR : Blocks.STONE;   // the game asks first whether the clicked side is free
                helper.setBlock(POS.above(), over);
                helper.setBlock(POS.above().east(), room ? Blocks.AIR : Blocks.STONE);
                ItemStack stack = new ItemStack(trunk);
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                BlockPos at = helper.absolutePos(POS);
                boolean placed = ((BlockItem) stack.getItem()).place(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, new BlockHitResult(Vec3.atCenterOf(at), side, at, false))).consumesAction();
                helper.assertTrue(placed == room, "clicked " + side + (room ? " it must be placed" : " it must not be placed"));
                helper.assertTrue(helper.getBlockState(POS.above()).is(over), "what is above must stay as it was: " + over);
                helper.assertTrue(helper.getBlockState(POS.above().east()).is(room ? trunk : Blocks.STONE), "where it leads there must be " + (room ? "the next piece" : "the stone"));
            }
        }
        helper.succeed();
    }

    /** Clicks on the floor below with petals in the hand, as a player does. */
    private static boolean strew(GameTestHelper helper, Player player, Block petals) {
        BlockPos at = helper.absolutePos(POS);
        ItemStack stack = new ItemStack(petals);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        boolean lying = helper.getBlockState(POS).is(petals);
        BlockHitResult hit = lying ? new BlockHitResult(Vec3.atBottomCenterOf(at), Direction.UP, at, false) : new BlockHitResult(Vec3.atBottomCenterOf(at), Direction.UP, at.below(), false);
        return ((BlockItem) petals.asItem()).place(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, hit)).consumesAction();
    }

    @GameTest(template = "empty", batch = "cherry")
    public static void petalsGrowDenserAndComeBack(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(Vec3.atCenterOf(helper.absolutePos(POS.offset(1, 1, 1))));
        for (FaeCherry.Kind kind : FaeCherry.kinds().values()) {
            Block petals = kind.petals().get();
            helper.setBlock(POS.below(), Blocks.STONE);
            for (int dense = 1; dense <= 3; dense++) {
                helper.assertTrue(strew(helper, player, petals), "petals must lie on stone, time " + dense);
                helper.assertTrue(helper.getBlockState(POS).getValue(PetalCarpetBlock.DENSE) == dense, "denser each time, not " + helper.getBlockState(POS));
                int back = dropped(level, helper.absolutePos(POS), petals);
                helper.assertTrue(back == dense, dense + " went in, " + back + " come back");
            }
            strew(helper, player, petals);
            helper.assertTrue(helper.getBlockState(POS).is(petals) && helper.getBlockState(POS).getValue(PetalCarpetBlock.DENSE) == 3, "a closed carpet stays as it is");
            helper.setBlock(POS.below(), Blocks.AIR);
            helper.assertTrue(helper.getBlockState(POS).isAir(), "without a floor they are gone");
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "cherry")
    public static void aBranchHangsAsLongAsItsCeiling(GameTestHelper helper) {
        BlockPos top = new BlockPos(2, 4, 2);
        Block lantern = FaeFlora.all().values().stream().map(b -> (Block) b.get()).filter(HangingLanternBlock.class::isInstance).findFirst().orElseThrow();
        for (FaeCherry.Kind kind : FaeCherry.kinds().values()) {
            Block branch = kind.branch().get();
            helper.assertFalse(branch.defaultBlockState().canSurvive(helper.getLevel(), helper.absolutePos(top.below())), "a branch needs a ceiling");
            helper.setBlock(top, kind.crown().get());
            helper.setBlock(top.below(), branch);
            helper.setBlock(top.below(2), branch);
            helper.assertTrue(!helper.getBlockState(top.below()).getValue(HangingLanternBlock.TIP) && helper.getBlockState(top.below(2)).getValue(HangingLanternBlock.TIP), "only the lowest piece is a tip");
            helper.assertFalse(lantern.defaultBlockState().canSurvive(helper.getLevel(), helper.absolutePos(top.below(3))), "a lantern does not hang on a branch");
            helper.setBlock(top, Blocks.AIR);
            helper.assertTrue(helper.getBlockState(top.below()).isAir() && helper.getBlockState(top.below(2)).isAir(), "without its ceiling all of it falls");
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "cherry")
    public static void smallTreesFitIntoPots(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        BlockPos at = helper.absolutePos(POS);
        for (FaeCherry.Kind kind : FaeCherry.kinds().values()) {
            helper.setBlock(POS.below(), Blocks.STONE);
            helper.setBlock(POS, FaeDecor.holders().stream().filter(h -> h.getId().getPath().equals("pearl_pot")).findFirst().orElseThrow().get());
            ItemStack stack = new ItemStack(kind.sapling().get(), 2);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            helper.getBlockState(POS).useItemOn(stack, helper.getLevel(), player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
            helper.assertTrue(stack.getCount() == 1 && helper.getLevel().getBlockEntity(at) instanceof HolderEntity pot && pot.flowers().getFirst().is(kind.sapling().get().asItem()), kind.id() + " must stand in the pot");
            helper.setBlock(POS, Blocks.AIR);
        }
        helper.succeed();
    }

    /** A tree with petals below it and a branch in it, taken aboard. */
    @GameTest(template = "empty", batch = "cherry_ship", timeoutTicks = 200)
    public static void aTreeStaysWholeAboardAShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0)), foot = dock.offset(4, 1, 4);
        FaeCherry.Kind kind = FaeCherry.kinds().get("lunarel");
        Map<BlockPos, BlockState> before = new HashMap<>();
        for (BlockPos p : BlockPos.betweenClosed(dock, dock.offset(8, 0, 8))) {
            level.setBlock(p, Blocks.IRON_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
            before.put(p.immutable(), null);
        }
        Map<BlockPos, BlockState> tree = kind.sapling().get().tree("bent", Rotation.NONE, foot);
        FaeSaplingBlock.plant(level, tree);
        tree.keySet().forEach(p -> before.put(p, null));
        level.setBlock(foot.south(3), kind.petals().get().defaultBlockState().setValue(PetalCarpetBlock.DENSE, 2), Block.UPDATE_ALL);
        BlockPos low = tree.keySet().stream().filter(p -> level.getBlockState(p).getBlock() instanceof ShelfBlock && level.getBlockState(p.below()).isAir()).findFirst().orElseThrow();
        level.setBlock(low.below(), kind.branch().get().defaultBlockState(), Block.UPDATE_ALL);
        before.put(foot.south(3), null);
        before.put(low.below(), null);
        before.replaceAll((p, s) -> level.getBlockState(p));
        BlockPos least = before.keySet().stream().reduce((a, b) -> BlockPos.min(a, b)).orElseThrow(), most = before.keySet().stream().reduce((a, b) -> BlockPos.max(a, b)).orElseThrow();
        ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, List.copyOf(before.keySet()), new BoundingBox3i(least.getX(), least.getY(), least.getZ(), most.getX(), most.getY(), most.getZ())));
        BlockPos home = ship.getPlot().getCenterBlock();
        Runnable whole = () -> before.forEach((p, state) -> {
            BlockState now = level.getBlockState(home.offset(p.subtract(dock)));
            helper.assertTrue(now == state, "aboard at " + p.subtract(dock) + " must be " + state + ", not " + now);
        });
        whole.run();
        helper.startSequence().thenExecuteAfter(40, whole).thenSucceed();
    }
}
