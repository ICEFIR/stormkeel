package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.module.Fill;
import dev.projectneutron.neutron.module.LevelSite;
import dev.projectneutron.neutron.module.ModuleBodyBlock;
import dev.projectneutron.neutron.module.ModuleBodyEntity;
import dev.projectneutron.neutron.module.ModuleFootBlock;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.module.Part;
import dev.projectneutron.neutron.module.Wing;
import dev.projectneutron.neutron.module.WingShape.Pose;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A Fiorwing on its drum: growing, moving, waiting, saving, and going along with a ship. Each test has a hull of its own, high up. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ModuleGameTests {
    private static final int LONG = 300;

    private ModuleGameTests() {}

    // --- A hull five blocks high whose south side carries the drum; shut blades lie on its deck and under its belly ---------

    static BlockPos side(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(new BlockPos(2, 40, 2));
        ServerLevel level = helper.getLevel();
        load(level, at);
        clear(level, at, 14);
        whenOver(helper, () -> clear(level, at, 14));
        BlockPos.betweenClosed(at.offset(-4, -2, -12), at.offset(4, 2, -1)).forEach(p -> level.setBlock(p, BuildingBlocks.WHITE_CERAMIC.get().defaultBlockState(), Block.UPDATE_CLIENTS));
        return at;
    }

    /** The test's own chunk may end two blocks away, and beyond it nobody would fall. A chunk only ticks once all within two of it are there, so on a busy machine an arrow would hang in the air. */
    static void load(ServerLevel level, BlockPos at) {
        int x = at.getX() >> 4, z = at.getZ() >> 4;
        for (int i = -3; i <= 3; i++) {
            for (int k = -3; k <= 3; k++) {
                if (Math.max(Math.abs(i), Math.abs(k)) == 1 || i == 0 && k == 0) {
                    level.setChunkForced(x + i, z + k, true);
                }
                level.getChunk(x + i, z + k);
            }
        }
    }

    /** Once a test has ended, well or not. What it leaves standing would live on beside the next one, and a wing would mend its body into it. */
    static void whenOver(GameTestHelper helper, Runnable then) {
        helper.testInfo.addListener(new GameTestListener() {
            @Override
            public void testStructureLoaded(GameTestInfo test) {}

            @Override
            public void testPassed(GameTestInfo test, GameTestRunner runner) {
                then.run();
            }

            @Override
            public void testFailed(GameTestInfo test, GameTestRunner runner) {
                then.run();
            }

            @Override
            public void testAddedForRerun(GameTestInfo test, GameTestInfo again, GameTestRunner runner) {}
        });
    }

    /** A ship that goes when the test does, if it is still there. */
    static ServerSubLevel ship(GameTestHelper helper, ServerSubLevel ship) {
        whenOver(helper, () -> {
            if (!ship.isRemoved()) {
                SubLevelContainer.getContainer(helper.getLevel()).removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
            }
        });
        return ship;
    }

    /** Somebody who hangs in the air and goes when the test does. */
    static ArmorStand stand(GameTestHelper helper, Vec3 at) {
        ArmorStand someone = someone(helper);
        someone.setNoGravity(true);
        someone.setPos(at);
        helper.getLevel().addFreshEntity(someone);
        return someone;
    }

    /** Somebody who is not in the world yet, and goes when the test does. */
    private static ArmorStand someone(GameTestHelper helper) {
        ArmorStand someone = new ArmorStand(EntityType.ARMOR_STAND, helper.getLevel());
        whenOver(helper, someone::discard);
        return someone;
    }

    private static void clear(ServerLevel level, BlockPos at, int wide) {
        BlockPos.betweenClosed(at.offset(-wide, -14, -24), at.offset(wide, 14, 14)).forEach(p -> {
            if (!level.getBlockState(p).isAir()) {
                level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_SUPPRESS_DROPS);
            }
        });
        level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(wide + 14, 60, 40)).forEach(ItemEntity::discard);
    }

    /** The space in which the middle of a row lies when the wing is shut: 15 degrees up from flat. Rows below zero are the lower blade's. */
    private static BlockPos lying(BlockPos foot, int row) {
        double along = Math.abs(row), up = 3.25 + along * Math.sin(Math.toRadians(15));
        return foot.offset(0, (int) Math.round(row < 0 ? -up : up), (int) Math.round(2 - along * Math.cos(Math.toRadians(15))));
    }

    static ModuleFootEntity foot(ServerLevel level, BlockPos at, Direction out) {
        BlockState state = NeutronBlocks.FAE_FOOT.get().defaultBlockState().setValue(ModuleFootBlock.FACING, out);
        level.setBlock(at, state, Block.UPDATE_ALL);
        state.getBlock().setPlacedBy(level, at, state, null, ItemStack.EMPTY);
        return (ModuleFootEntity) level.getBlockEntity(at);
    }

    private static Wing.Refusal add(ModuleFootEntity foot, Block part) {
        return foot.wing().grow(part.defaultBlockState(), false);
    }

    static void blade(GameTestHelper helper, ModuleFootEntity foot, int rows, boolean lower) {
        for (int i = 0; i < rows; i++) {
            helper.assertTrue(foot.wing().grow(NeutronBlocks.FIORWING_ROW.get().defaultBlockState(), lower) == null, "row " + (i + 1) + " must grow");
        }
        helper.assertTrue(foot.wing().grow(NeutronBlocks.FIORWING_TIP.get().defaultBlockState(), lower) == null, "the tip must grow");
    }

    static ModuleFootEntity wing(GameTestHelper helper, BlockPos at, int rows) {
        ModuleFootEntity foot = foot(helper.getLevel(), at, Direction.SOUTH);
        blade(helper, foot, rows, false);
        return foot;
    }

    /** Redstone at the side of the drum, two blocks from the foot. */
    static void power(ServerLevel level, BlockPos foot, boolean on) {
        level.setBlockAndUpdate(foot.offset(3, 0, 1), on ? Blocks.REDSTONE_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState());
    }

    private static boolean body(ServerLevel level, BlockPos at) {
        return level.getBlockState(at).is(NeutronBlocks.MODULE_BODY.get());
    }

    private static Set<BlockPos> bodies(ServerLevel level, BlockPos around) {
        Set<BlockPos> out = new HashSet<>();
        BlockPos.betweenClosed(around.offset(-14, -14, -14), around.offset(14, 14, 14)).forEach(at -> {
            if (body(level, at)) {
                out.add(at.immutable());
            }
        });
        return out;
    }

    private static int drops(ServerLevel level, BlockPos around, Block block) {
        int count = 0;
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, new AABB(around).inflate(12, 60, 12), i -> i.getItem().is(block.asItem()))) {
            count += item.getItem().getCount();
            item.discard();
        }
        return count;
    }

    static void at(GameTestHelper helper, ModuleFootEntity foot, double opened, String when) {
        helper.assertTrue(foot.wing().settled() && Math.abs(foot.wing().opened(0) - opened) < 1e-9, when + ": opened " + foot.wing().opened(0) + ", at rest with its body " + foot.wing().settled() + ", stuck at " + foot.wing().stuck());
    }

    // --- Growing and breaking -------------------------------------------------------------------------------------

    @GameTest(template = "empty", batch = "module_grows", timeoutTicks = LONG)
    public static void wingGrowsRowByRowAndBreaksFromWhereItIsHit(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity foot = foot(level, at, Direction.SOUTH);
        Block row = NeutronBlocks.FIORWING_ROW.get(), tip = NeutronBlocks.FIORWING_TIP.get();
        helper.assertTrue(body(level, at.offset(2, 1, 0)) && body(level, at.offset(-1, -2, 3)), "the drum must fill its spaces");
        helper.assertTrue(add(foot, row) == null && add(foot, row) == null && add(foot, tip) != null, "two rows are too short for a tip");
        for (int i = 3; i <= Wing.MOST_ROWS; i++) {
            helper.assertTrue(add(foot, row) == null, "row " + i + " must grow");
        }
        helper.assertTrue(add(foot, row) != null && foot.wing().rows(false) == Wing.MOST_ROWS, "there must be no ninth row");
        helper.assertTrue(add(foot, tip) == null && foot.wing().finished() && add(foot, tip) != null, "the tip must close it");
        helper.startSequence().thenWaitUntil(() -> at(helper, foot, 0, "grown")).thenExecute(() -> {
            for (int i = 1; i <= Wing.MOST_ROWS; i++) {
                BlockState state = level.getBlockState(lying(at, i));
                helper.assertTrue(state.is(NeutronBlocks.MODULE_BODY.get()) && state.getValue(ModuleBodyBlock.FILLED) >= 2, "row " + i + " must fill its space, found " + state);
            }
            Player player = helper.makeMockPlayer(GameType.SURVIVAL);
            BlockState hit = level.getBlockState(lying(at, 5));
            hit.onDestroyedByPlayer(level, lying(at, 5), player, true, hit.getFluidState());
            helper.assertTrue(foot.wing().rows(false) == 4 && !foot.wing().finished(), "breaking row 5 must leave four, left " + foot.wing().rows(false));
            int rows = drops(level, at, row), tips = drops(level, at, tip);
            helper.assertTrue(rows == 4 && tips == 1, "four rows and the tip must drop, got " + rows + " and " + tips);
        }).thenWaitUntil(() -> at(helper, foot, 0, "broken")).thenExecute(() -> {
            helper.assertTrue(body(level, lying(at, 4)) && !body(level, lying(at, 6)), "only what is left may have a body");
            level.destroyBlock(at, true);
            int feet = drops(level, at, NeutronBlocks.FAE_FOOT.get()), rows = drops(level, at, row);
            helper.assertTrue(feet == 1 && rows == 4, "the foot and four rows must drop, got " + feet + " and " + rows);
        }).thenWaitUntil(() -> helper.assertTrue(bodies(level, at).isEmpty(), "nothing may be left, found " + bodies(level, at))).thenSucceed();
    }

    @GameTest(template = "empty", batch = "module_turns", timeoutTicks = 1200)
    public static void wrenchTurnsAllTheWayRoundAndLeavesNothingBehind(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        BlockPos.betweenClosed(at.offset(-4, -2, -12), at.offset(4, 2, -2)).forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));   // only a wall is left, or the blade would sweep the hull
        BlockPos.betweenClosed(at.offset(-4, -2, -1), at.offset(4, 2, -1)).forEach(p -> level.setBlock(p, p.closerThan(at, 1.5) ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
        ModuleFootEntity foot = wing(helper, at, 5);
        Set<BlockPos> before = new HashSet<>();
        int[] clicks = new int[1];
        helper.startSequence().thenWaitUntil(() -> at(helper, foot, 0, "grown")).thenExecute(() -> before.addAll(bodies(level, at))).thenWaitUntil(() -> {
            if (foot.wing().settled() && clicks[0] < 24) {
                helper.assertTrue(foot.wing().turnBy(Direction.SOUTH, false) == null, "nothing is in the way of click " + ++clicks[0]);
                helper.assertTrue(foot.wing().turnBy(Direction.SOUTH, false) != null, "a second click must wait for the first");
            }
            helper.assertTrue(clicks[0] == 24 && foot.wing().settled(), "at click " + clicks[0]);
        }).thenExecute(() -> {
            helper.assertTrue(foot.wing().pose().roll() == 0, "24 clicks must make a full turn, got " + foot.wing().pose().roll());
            helper.assertTrue(bodies(level, at).equals(before), "the body must be the same again: " + before.size() + " spaces, now " + bodies(level, at).size());
            level.setBlockAndUpdate(at.offset(4, 2, -2), Blocks.STONE.defaultBlockState());
            clicks[0] = 0;
        }).thenWaitUntil(() -> {
            helper.assertTrue(foot.wing().settled(), "turning");
            boolean refused = foot.wing().turnBy(Direction.SOUTH, false) != null;
            clicks[0] += refused ? 0 : 1;
            helper.assertTrue(refused, "clicked " + clicks[0]);
        }).thenExecute(() -> {
            helper.assertTrue(clicks[0] > 0 && clicks[0] < 6 && foot.wing().pose().roll() == -15 * clicks[0], "a stone beside it must stop it on the way there, after " + clicks[0] + " clicks at " + foot.wing().pose().roll());
            helper.assertTrue(foot.wing().turnBy(Direction.UP, false) == null, "there is room to stand up");
        }).thenWaitUntil(() -> helper.assertTrue(foot.wing().settled() && foot.wing().pose().shut() == 30, "shut at " + foot.wing().pose().shut())).thenExecute(() ->
            helper.assertTrue(foot.wing().turnBy(Direction.UP, true) == null, "sneaking must undo a click")
        ).thenWaitUntil(() -> helper.assertTrue(foot.wing().settled() && foot.wing().pose().shut() == 15 && foot.wing().pose().open() == 75, "shut, only the shut pose may change, at " + foot.wing().pose())).thenSucceed();
    }

    // --- Moving ---------------------------------------------------------------------------------------------------

    @GameTest(template = "empty", batch = "module_opens", timeoutTicks = LONG)
    public static void wingOpensAndShutsAndHasNoBodyOnTheWay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity foot = wing(helper, at, 8);
        blade(helper, foot, 5, true);
        Set<BlockPos> shut = new HashSet<>();
        helper.startSequence().thenWaitUntil(() -> at(helper, foot, 0, "grown")).thenExecute(() -> {
            helper.assertTrue(body(level, lying(at, -5)), "the lower blade must lie under the belly");
            shut.addAll(bodies(level, at));
            power(level, at, true);
        }).thenWaitUntil(() -> helper.assertTrue(foot.wing().opened(0) > 0.1, "on its way")).thenExecute(() -> {
            helper.assertTrue(foot.wing().moving(), "it must be on its way");
            helper.assertTrue(!body(level, lying(at, 4)) && body(level, at.east(2)), "only the drum may have a body on the way");
            helper.assertTrue(foot.wing().turnBy(Direction.UP, false) != null && add(foot, NeutronBlocks.FIORWING_ROW.get()) != null, "nobody may change it on the way");
        }).thenWaitUntil(() -> at(helper, foot, 1, "open")).thenExecute(() -> {
            helper.assertTrue(!body(level, lying(at, 5)) && body(level, at.offset(0, 8, 1)), "it must stand up now");
            helper.assertTrue(body(level, at.offset(0, -8, 1)) && !body(level, lying(at, -5)), "and the lower one must hang down");
            power(level, at, false);
        }).thenWaitUntil(() -> at(helper, foot, 0, "shut again")).thenExecute(() ->
            helper.assertTrue(bodies(level, at).equals(shut), "it must lie as before: " + shut.size() + " spaces, now " + bodies(level, at).size())
        ).thenSucceed();
    }

    @GameTest(template = "empty", batch = "module_unfinished", timeoutTicks = LONG)
    public static void wingWithoutTipStaysWhereItIs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity foot = foot(level, at, Direction.SOUTH);
        for (int i = 0; i < 4; i++) {
            add(foot, NeutronBlocks.FIORWING_ROW.get());
        }
        power(level, at, true);
        helper.startSequence().thenExecuteAfter(20, () -> {
            at(helper, foot, 0, "without a tip");
            helper.assertTrue(add(foot, NeutronBlocks.FIORWING_TIP.get()) == null, "the tip must grow");
        }).thenWaitUntil(() -> at(helper, foot, 1, "with a tip")).thenSucceed();
    }

    @GameTest(template = "empty", batch = "module_blocked", timeoutTicks = LONG)
    public static void wingStopsAtABlockShowsItAndGoesOn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper), stone = new BlockPos(1, 7, -2);
        ModuleFootEntity foot = wing(helper, at, 8);
        level.setBlockAndUpdate(at.offset(stone), Blocks.STONE.defaultBlockState());
        power(level, at, true);
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(stone.equals(foot.wing().stuck()), "it must show the stone, shows " + foot.wing().stuck());
            helper.assertTrue(foot.wing().settled() && foot.wing().opened(0) > 0.1 && foot.wing().opened(0) < 0.9, "it must rest before the stone with its body, at " + foot.wing().opened(0));
        }).thenExecuteAfter(20, () -> {
            helper.assertTrue(stone.equals(foot.wing().stuck()) && level.getBlockState(at.offset(stone)).is(Blocks.STONE), "it must keep waiting");
            level.setBlockAndUpdate(at.offset(stone), Blocks.AIR.defaultBlockState());
        }).thenWaitUntil(() -> at(helper, foot, 1, "after the stone is gone"))
            .thenExecute(() -> helper.assertTrue(foot.wing().stuck() == null, "nothing is in the way any more")).thenSucceed();
    }

    @GameTest(template = "empty", batch = "module_waits", timeoutTicks = LONG)
    public static void wingWaitsForWhoeverStandsOnIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity foot = wing(helper, at, 8);
        ArmorStand someone = someone(helper);
        double[] stood = new double[1];
        helper.startSequence().thenWaitUntil(() -> at(helper, foot, 0, "grown")).thenExecute(() -> {
            someone.setPos(Vec3.atBottomCenterOf(lying(at, 6).above(2)));
            level.addFreshEntity(someone);
        }).thenWaitUntil(() -> helper.assertTrue(someone.onGround(), "they have not landed yet")).thenExecute(() -> {
            stood[0] = someone.getY();
            helper.assertTrue(stood[0] > lying(at, 6).getY(), "they must stand on the blade, at " + stood[0]);
            power(level, at, true);
        }).thenExecuteAfter(40, () -> {
            helper.assertTrue(foot.wing().stuck() != null && foot.wing().opened(0) == 0 && foot.wing().settled(), "it must wait shut and solid, opened " + foot.wing().opened(0));
            helper.assertTrue(Math.abs(someone.getY() - stood[0]) < 0.01, "they must still stand on it, at " + someone.getY());
            someone.discard();
        }).thenWaitUntil(() -> at(helper, foot, 1, "after they left")).thenSucceed();
    }

    @GameTest(template = "empty", batch = "module_neighbors")
    public static void modulesKeepOutOfEachOther(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        wing(helper, at, 8);
        helper.startSequence().thenExecuteAfter(4, () -> {
            ModuleFootEntity other = foot(level, at.north(13), Direction.NORTH);   // on the other side of the hull, towards the first
            int rows = 0;
            while (rows < Wing.MOST_ROWS && add(other, NeutronBlocks.FIORWING_ROW.get()) == null) {
                rows++;
            }
            helper.assertTrue(rows == 7, "against 8 rows and a tip the deck has room for 7 rows, grew " + rows);
        }).thenSucceed();
    }

    // --- The body: found, not believed ------------------------------------------------------------------------------

    /** Every part and its cells in every space. */
    private static Map<BlockPos, Map<Part, Fill>> ledger(ServerLevel level, BlockPos around) {
        Map<BlockPos, Map<Part, Fill>> out = new HashMap<>();
        bodies(level, around).forEach(p -> out.put(p, ((ModuleBodyEntity) level.getBlockEntity(p)).fills().parts()));
        return out;
    }

    private static void nobodyShares(GameTestHelper helper, BlockPos around) {
        ledger(helper.getLevel(), around).forEach((p, fills) -> fills.forEach((part, fill) -> fills.forEach((other, theirs) ->
            helper.assertTrue(part.owner().equals(other.owner()) || ((fill.solid() | fill.claimed()) & (theirs.solid() | theirs.claimed())) == 0, "two wings have the same cells at " + p))));
    }

    @GameTest(template = "empty", batch = "module_unfillable", timeoutTicks = LONG)
    public static void rowIsRefusedWhereItsBodyCouldNotStand(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity foot = foot(level, at, Direction.SOUTH);
        helper.assertTrue(add(foot, NeutronBlocks.FIORWING_ROW.get()) == null, "the first row has room");
        for (Block thing : new Block[] {Blocks.WATER, Blocks.TORCH, Blocks.SHORT_GRASS}) {
            level.setBlock(lying(at, 2), thing.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            helper.assertTrue(add(foot, NeutronBlocks.FIORWING_ROW.get()) != null && foot.wing().rows(false) == 1, thing + " must keep the row out");
        }
        level.setBlock(lying(at, 2), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        helper.assertTrue(add(foot, NeutronBlocks.FIORWING_ROW.get()) == null, "without them it has room");
        helper.succeed();
    }

    /** Outside a ship the game reads air, and in the next plot over there is room as well. Neither is hers. */
    @GameTest(template = "empty", batch = "module_edge")
    public static void bodyIsRefusedOutsideItsOwnShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = side(helper).north();
        BoundingBox3i one = new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX(), dock.getY(), dock.getZ());
        ServerSubLevel ship = ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, List.of(dock), one));
        level.setBlock(dock, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        ServerSubLevel next = ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, List.of(dock), one));
        BlockPos foot = ship.getPlot().getCenterBlock(), stranger = next.getPlot().getCenterBlock();
        Part part = new Part(foot, 1);
        helper.assertTrue(new LevelSite(level).put(foot.above(), part, Fill.of(-1), Set.of()), "aboard there is room");
        for (BlockPos outside : List.of(stranger.above(), foot.north(600), dock.above(20), new BlockPos(foot.getX(), level.getMaxBuildHeight(), foot.getZ()))) {
            helper.assertTrue(level.getBlockState(outside).isAir(), "it must look free: " + outside);
            helper.assertTrue(!new LevelSite(level).free(outside, part, Fill.of(-1), Set.of()) && !new LevelSite(level).put(outside, part, Fill.of(-1), Set.of()), "it is not the ship's: " + outside);
            helper.assertTrue(level.getBlockState(outside).isAir(), "and must stay as it was: " + outside);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "module_promised", timeoutTicks = LONG)
    public static void twoWingsGrownInOneTickNeverShareSpace(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity one = foot(level, at, Direction.SOUTH), other = foot(level, at.north(13), Direction.NORTH);
        int ones = 0, others = 0;
        for (int i = 0; i < Wing.MOST_ROWS; i++) {
            ones += add(one, NeutronBlocks.FIORWING_ROW.get()) == null ? 1 : 0;
            others += add(other, NeutronBlocks.FIORWING_ROW.get()) == null ? 1 : 0;
        }
        ones += add(one, NeutronBlocks.FIORWING_TIP.get()) == null ? 1 : 0;
        others += add(other, NeutronBlocks.FIORWING_TIP.get()) == null ? 1 : 0;
        helper.assertTrue(ones + others > 15 && ones + others < 18, "they must meet in the middle, grew " + ones + " and " + others);
        helper.startSequence().thenWaitUntil(() -> {
            at(helper, one, 0, "the first");
            at(helper, other, 0, "the second");
        }).thenExecute(() -> nobodyShares(helper, at.north(6))).thenSucceed();
    }

    @GameTest(template = "empty", batch = "module_landing", timeoutTicks = LONG)
    public static void bladeKeepsItsLandingFreeAndNeverClosesAroundSomebody(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper), end = at.offset(0, 11, 0);   // where row 8 stands when it is open
        ModuleFootEntity foot = wing(helper, at, 8);
        ArmorStand[] someone = new ArmorStand[1];
        helper.startSequence().thenWaitUntil(() -> at(helper, foot, 0, "grown")).thenExecute(() -> power(level, at, true)).thenWaitUntil(() -> helper.assertTrue(foot.wing().opened(0) > 0.1, "on its way")).thenExecute(() -> {
            Player player = helper.makeMockPlayer(GameType.SURVIVAL);
            ItemStack stone = new ItemStack(Items.STONE);
            var placed = ((BlockItem) Items.STONE).place(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stone, new BlockHitResult(Vec3.atCenterOf(end), Direction.UP, end, true)));
            helper.assertTrue(!placed.consumesAction() && !level.getBlockState(end).is(Blocks.STONE), "nothing may be built where the blade will stand");
            helper.assertTrue(level.getBlockState(end).getCollisionShape(level, end).isEmpty(), "but one can still walk through");
        }).thenWaitUntil(() -> helper.assertTrue(!foot.wing().moving() && !foot.wing().settled(), "just landed")).thenExecute(() -> someone[0] = stand(helper, Vec3.atBottomCenterOf(end))).thenExecuteAfter(20, () -> {
            helper.assertTrue(level.getBlockState(end).getCollisionShape(level, end).toAabbs().stream().noneMatch(box -> box.move(end).intersects(someone[0].getBoundingBox())), "it must not close around somebody");
            helper.assertTrue(!level.getBlockState(at.offset(0, 6, 1)).getCollisionShape(level, at.offset(0, 6, 1)).isEmpty(), "the rest of the blade must be solid already");
            helper.assertTrue(foot.wing().stuck() != null && !foot.wing().settled(), "it must show who is there");
            someone[0].discard();
        }).thenWaitUntil(() -> at(helper, foot, 1, "after they left")).thenSucceed();
    }

    /** One wing keeps part of a space free for its landing, another one grows into the rest of it. A click there reaches the second. */
    @GameTest(template = "empty", batch = "module_shared", timeoutTicks = LONG)
    public static void clickReachesTheRightOneOfTwoWings(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper), shared = at.offset(-2, 6, 2);
        ModuleFootEntity opening = wing(helper, at, 8), growing = foot(level, at.offset(0, 7, 7), Direction.UP);
        helper.startSequence().thenWaitUntil(() -> {
            at(helper, opening, 0, "grown");
            at(helper, growing, 0, "placed");
        }).thenExecute(() -> power(level, at, true)).thenWaitUntil(() -> helper.assertTrue(opening.wing().opened(0) > 0.05, "on its way")).thenExecute(() -> {
            for (int i = 0; i < 3; i++) {
                helper.assertTrue(add(growing, NeutronBlocks.FIORWING_ROW.get()) == null, "there is room for row " + (i + 1));
            }
        }).thenWaitUntil(() -> {
            Map<Part, Fill> parts = level.getBlockEntity(shared) instanceof ModuleBodyEntity body ? body.fills().parts() : Map.of();
            helper.assertTrue(parts.size() == 2 && parts.values().iterator().next().solid() == 0 && parts.get(new Part(growing.getBlockPos(), 1)).solid() != 0, "the first only keeps cells free, the second is solid: " + parts);
        }).thenExecute(() -> {
            Player player = helper.makeMockPlayer(GameType.CREATIVE);
            BlockHitResult click = new BlockHitResult(Vec3.atCenterOf(shared), Direction.UP, shared, false);
            helper.assertTrue(((ModuleBodyEntity) level.getBlockEntity(shared)).struck(player, click) == growing, "a ghost must show the one that is solid");
            BlockState state = level.getBlockState(shared);
            state.onDestroyedByPlayer(level, shared, player, true, state.getFluidState());
            helper.assertTrue(growing.wing().rows(false) == 2 && opening.wing().rows(false) == 8 && opening.wing().tip(false), "and the click must reach it");
        }).thenWaitUntil(() -> at(helper, opening, 1, "open")).thenWaitUntil(() -> at(helper, growing, 0, "two rows")).thenExecute(() -> nobodyShares(helper, at)).thenSucceed();
    }

    /** Ghost and click ask the same question, and it knows what the game itself would refuse. */
    @GameTest(template = "empty", batch = "module_drum_click", timeoutTicks = LONG)
    public static void drumIsRefusedWhereAClickCouldNotPlaceIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootBlock drum = (ModuleFootBlock) NeutronBlocks.FAE_FOOT.get();
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        BlockPlaceContext click = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, new ItemStack(drum), new BlockHitResult(Vec3.atCenterOf(at).add(0.4, 0.4, -0.5), Direction.SOUTH, at.north(), false));
        helper.assertTrue(click.getClickedPos().equals(at) && drum.refuses(click) == null, "on a clear wall it has room");
        level.setBlock(at, Blocks.STONE_BUTTON.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        helper.assertTrue(drum.refuses(click) != null && !((BlockItem) drum.asItem()).place(click).consumesAction() && level.getBlockState(at).is(Blocks.STONE_BUTTON), "a button beside the click is in the way");
        level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(at.offset(2, 0, 2), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        helper.assertTrue(drum.refuses(click) != null && drum.getStateForPlacement(click) == null, "and so is a stone in the drum's room");
        level.setBlock(at.offset(2, 0, 2), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        helper.assertTrue(drum.refuses(click) == null && ((BlockItem) drum.asItem()).place(click).consumesAction() && level.getBlockState(at).is(drum), "without them it can be placed");
        helper.succeed();
    }

    /** What is only kept free cannot be hit; what is solid can. */
    @GameTest(template = "empty", batch = "module_blast", timeoutTicks = LONG)
    public static void blastTakesOnlyWhatIsSolid(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper), end = at.offset(0, 11, 0);
        ModuleFootEntity foot = wing(helper, at, 8);
        Consumer<BlockPos> blast = p -> level.getBlockState(p).onBlockExploded(level, p, new Explosion(level, null, p.getX(), p.getY(), p.getZ(), 1, false, Explosion.BlockInteraction.DESTROY));
        helper.startSequence().thenWaitUntil(() -> at(helper, foot, 0, "grown")).thenExecute(() -> power(level, at, true)).thenWaitUntil(() -> helper.assertTrue(foot.wing().opened(0) > 0.1, "on its way")).thenExecute(() -> {
            helper.assertTrue(body(level, end), "it must keep its landing free");
            blast.accept(end);
            helper.assertTrue(foot.wing().rows(false) == 8 && foot.wing().tip(false) && drops(level, at, NeutronBlocks.FIORWING_ROW.get()) == 0, "nothing of the wing was there");
        }).thenWaitUntil(() -> at(helper, foot, 1, "open")).thenExecute(() -> {
            blast.accept(end);
            helper.assertTrue(foot.wing().rows(false) < 8 && !foot.wing().tip(false) && drops(level, at, NeutronBlocks.FIORWING_TIP.get()) == 1, "now it is, left " + foot.wing().rows(false) + " rows");
            drops(level, at, NeutronBlocks.FIORWING_ROW.get());
        }).thenSucceed();
    }

    /** The surface people stand on is made of quarter cells and lies a little higher than the blade. */
    @GameTest(template = "empty", batch = "module_rider", timeoutTicks = LONG)
    public static void nobodyLosesTheFloorNearTheHinge(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity foot = wing(helper, at, 8);
        ArmorStand someone = someone(helper);
        double[] stood = new double[1];
        helper.startSequence().thenWaitUntil(() -> at(helper, foot, 0, "grown")).thenExecute(() -> {
            someone.setPos(at.getX() + 0.5, at.getY() + 0.5 + 3.25 + 1.3, at.getZ() + 0.5 + 2 - 1.02);
            level.addFreshEntity(someone);
        }).thenWaitUntil(() -> helper.assertTrue(someone.onGround(), "they have not landed yet")).thenExecute(() -> {
            stood[0] = someone.getY();
            helper.assertTrue(Math.abs(stood[0] - at.getY() - 5) < 0.01, "they must stand on the highest cells there, at " + (stood[0] - at.getY()));
            power(level, at, true);
        }).thenExecuteAfter(40, () -> {
            helper.assertTrue(Math.abs(someone.getY() - stood[0]) < 0.01 && foot.wing().opened(0) == 0 && foot.wing().stuck() != null, "they must still stand there, at " + (someone.getY() - at.getY()));
            someone.discard();
        }).thenWaitUntil(() -> at(helper, foot, 1, "after they left")).thenSucceed();
    }

    @GameTest(template = "empty", batch = "module_mended", timeoutTicks = LONG)
    public static void bodyIsMendedWhenACommandTakesPartOfIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity foot = wing(helper, at, 5);
        Map<BlockPos, Map<Part, Fill>> whole = new HashMap<>();
        helper.startSequence().thenWaitUntil(() -> at(helper, foot, 0, "grown")).thenExecute(() -> {
            whole.putAll(ledger(level, at));
            level.setBlock(lying(at, 3), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(at.offset(2, 1, 1), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(!foot.wing().settled(), "it must notice at once");
        }).thenWaitUntil(() -> at(helper, foot, 0, "mended")).thenExecute(() -> {
            helper.assertTrue(ledger(level, at).equals(whole), "everything must be as before");
            level.setBlock(lying(at, 3), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        }).thenExecuteAfter(20, () -> {
            helper.assertTrue(!foot.wing().settled() && foot.wing().stuck() != null && level.getBlockState(lying(at, 3)).is(Blocks.STONE), "a stone in its place must stay, and be shown");
            level.setBlock(lying(at, 3), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }).thenWaitUntil(() -> at(helper, foot, 0, "after the stone")).thenExecute(() -> helper.assertTrue(ledger(level, at).equals(whole), "everything must be as before the stone")).thenSucceed();
    }

    @GameTest(template = "empty", batch = "module_turn_by_turn", timeoutTicks = 1200)
    public static void manyWingsShareTheWorkAndClientsWaitForTheServer(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        clear(level, at, 34);
        whenOver(helper, () -> clear(level, at, 34));
        BlockPos.betweenClosed(at.offset(-20, -2, -12), at.offset(20, 2, -1)).forEach(p -> level.setBlock(p, BuildingBlocks.WHITE_CERAMIC.get().defaultBlockState(), Block.UPDATE_CLIENTS));
        List<ModuleFootEntity> wings = new ArrayList<>();
        for (int x = -18; x <= 18; x += 6) {
            wings.add(foot(level, at.east(x), Direction.SOUTH));
        }
        ModuleFootEntity last = wings.getLast(), seen = new ModuleFootEntity(last.getBlockPos(), last.getBlockState());
        var steps = helper.startSequence();
        for (ModuleFootEntity foot : wings) {
            steps.thenExecute(() -> {
                blade(helper, foot, 8, false);
                blade(helper, foot, 8, true);
            }).thenWaitUntil(() -> at(helper, foot, 0, "grown"));
        }
        steps.thenExecute(() -> wings.forEach(foot -> level.setBlockAndUpdate(foot.getBlockPos().north(), Blocks.REDSTONE_BLOCK.defaultBlockState())))
            .thenWaitUntil(() -> helper.assertTrue(last.wing().moving() && last.getUpdateTag(level.registryAccess()).getString("phase").equals("breath"), "the last one must take its breath")).thenExecute(() -> {
                seen.loadCustomOnly(last.getUpdateTag(level.registryAccess()), level.registryAccess());
                for (int i = 0; i < 100; i++) {
                    seen.wing().clientTick();
                }
                helper.assertTrue(seen.wing().opened(0) < 0.03, "a client must hold its breath until the server lets go, at " + seen.wing().opened(0));
            }).thenWaitUntil(() -> helper.assertTrue(last.getUpdateTag(level.registryAccess()).getString("phase").equals("wait"), "the last one must wait until its old place is clear")).thenExecute(() -> {
                seen.loadCustomOnly(last.getUpdateTag(level.registryAccess()), level.registryAccess());
                double here = seen.wing().opened(0);
                for (int i = 0; i < 100; i++) {
                    seen.wing().clientTick();
                }
                helper.assertTrue(seen.wing().opened(0) == here, "and a client must stand still with it, at " + seen.wing().opened(0));
            }).thenWaitUntil(() -> wings.forEach(foot -> at(helper, foot, 1, "all of them"))).thenExecute(() -> {
                nobodyShares(helper, at);
                wings.forEach(foot -> level.destroyBlock(foot.getBlockPos(), false));
            }).thenWaitUntil(() -> BlockPos.betweenClosed(at.offset(-20, -14, -14), at.offset(20, 14, 12)).forEach(p -> helper.assertTrue(!body(level, p), "nothing may be left at " + p))).thenExecute(() -> {
                BlockPos.betweenClosed(at.offset(-20, -14, -14), at.offset(20, 14, 12)).forEach(p -> {
                    level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_SUPPRESS_DROPS);
                });
                drops(level, at, NeutronBlocks.FIORWING_ROW.get());
                drops(level, at, NeutronBlocks.FIORWING_TIP.get());
            }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "module_damaged", timeoutTicks = LONG)
    public static void damagedDataLeavesAWingThatWorks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity foot = wing(helper, at, 5);
        CompoundTag good = foot.saveCustomOnly(level.registryAccess());
        List<Consumer<CompoundTag>> harms = List.of(
            tag -> tag.remove("mode"), tag -> tag.putString("mode", "tea"), tag -> tag.putString("phase", "travel"), tag -> tag.putString("phase", "nap"), tag -> tag.put("looks", new ListTag()), tag -> tag.putIntArray("places", new int[] {0, -1, Integer.MAX_VALUE}),
            tag -> tag.putIntArray("pose", new int[] {15, 0, 0}), tag -> tag.putIntArray("pose", new int[] {1}), tag -> tag.putDouble("from", Double.NaN), tag -> tag.putDouble("goal", Double.POSITIVE_INFINITY), tag -> tag.putInt("went", -5), tag -> tag.putIntArray("leaving", new int[] {-1, 7}), tag -> tag.putIntArray("pose", new int[] {Integer.MAX_VALUE, 0, 0}),
            tag -> List.copyOf(tag.getAllKeys()).forEach(tag::remove));
        for (int i = 0; i < harms.size(); i++) {
            CompoundTag tag = good.copy();
            harms.get(i).accept(tag);
            ModuleFootEntity loaded = new ModuleFootEntity(at, foot.getBlockState());
            loaded.setLevel(level);
            loaded.loadCustomOnly(tag, level.registryAccess());
            for (Direction side : Direction.values()) {
                Pose pose = loaded.wing().turned(side, true);
                helper.assertTrue(pose.shut() >= 0 && pose.open() > pose.shut() && pose.open() <= Pose.MOST_OPEN, "harm " + i + " gives the pose " + pose);
            }
            helper.assertTrue(Double.isFinite(loaded.wing().opened(0.5f)) && loaded.wing().opened(0.5f) >= 0 && loaded.wing().opened(0.5f) <= 1.1, "harm " + i + " opens it by " + loaded.wing().opened(0.5f));
            helper.assertTrue(loaded.wing().rows(false) == 5 || loaded.wing().rows(false) == 0, "harm " + i + " leaves " + loaded.wing().rows(false) + " rows");
        }
        // Loaded in the world, its ledger holds spaces that were never its own, and a body has lost half its numbers.
        helper.startSequence().thenWaitUntil(() -> at(helper, foot, 0, "grown")).thenExecute(() -> {
            CompoundTag body = level.getBlockEntity(lying(at, 3)).saveCustomOnly(level.registryAccess());
            body.putLongArray("solid", new long[0]);
            level.getBlockEntity(lying(at, 3)).loadCustomOnly(body, level.registryAccess());
            foot.loadCustomOnly(foot.saveCustomOnly(level.registryAccess()), level.registryAccess());
        }).thenWaitUntil(() -> at(helper, foot, 0, "mended")).thenExecute(() ->
            helper.assertTrue(!level.getBlockState(lying(at, 3)).getCollisionShape(level, lying(at, 3)).isEmpty(), "the damaged body must be filled again")
        ).thenSucceed();
    }

    @GameTest(template = "empty", batch = "module_copied", timeoutTicks = LONG)
    public static void copiedBodyHasNoSayOverAStranger(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper), far = at.west(9);
        ModuleFootEntity foot = wing(helper, at, 5), bare = foot(level, far, Direction.SOUTH);
        helper.startSequence().thenWaitUntil(() -> {
            at(helper, foot, 0, "grown");
            at(helper, bare, 0, "bare");
        }).thenExecute(() -> {
            BlockPos[] from = {lying(at, 4), at.offset(2, 0, 1)}, to = {lying(far, 4), far.offset(-6, 0, 1)};
            CompoundTag blade = level.getBlockEntity(from[0]).saveCustomOnly(level.registryAccess()), drum = level.getBlockEntity(from[1]).saveCustomOnly(level.registryAccess());
            level.setBlock(to[0], level.getBlockState(from[0]), Block.UPDATE_ALL);
            level.getBlockEntity(to[0]).loadCustomOnly(blade, level.registryAccess());
            drum.putLongArray("owners", new long[] {far.subtract(to[1]).asLong()});
            level.setBlock(to[1], level.getBlockState(from[1]), Block.UPDATE_ALL);
            level.getBlockEntity(to[1]).loadCustomOnly(drum, level.registryAccess());
            Player player = helper.makeMockPlayer(GameType.SURVIVAL);
            for (BlockPos copy : to) {
                BlockState state = level.getBlockState(copy);
                helper.assertTrue(((ModuleBodyEntity) level.getBlockEntity(copy)).owners(false).isEmpty(), "nobody knows the copy at " + copy);
                state.onDestroyedByPlayer(level, copy, player, true, state.getFluidState());
                helper.assertTrue(!body(level, copy) && level.getBlockEntity(far) == bare && bare.wing().settled(), "only the copy may break");
            }
            level.setBlock(to[0], level.getBlockState(from[0]), Block.UPDATE_ALL);
            level.getBlockEntity(to[0]).loadCustomOnly(blade, level.registryAccess());
        }).thenExecuteAfter(50, () -> helper.assertTrue(!body(level, lying(far, 4)) && foot.wing().settled() && bare.wing().settled(), "a copy left alone must go by itself")).thenSucceed();
    }

    /** What plates need: two that meet have some of the same cells. */
    @GameTest(template = "empty", batch = "module_joined")
    public static void joinedPartsKeepTheirCellsWhenOneGoes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos space = side(helper).above(6);
        Part one = new Part(space.east(), 1), two = new Part(space.east(), 2);
        Fill first = new Fill(0x00FF_FF00L, 0, 1), second = new Fill(0x0000_FFFFL, 0, 2);
        for (boolean firstGoes : new boolean[] {true, false}) {
            helper.assertTrue(new LevelSite(level).put(space, one, first, Set.of()), "the space is empty");
            helper.assertTrue(!new LevelSite(level).free(space, two, second, Set.of()) && !new LevelSite(level).put(space, two, second, Set.of()), "they share cells: refused unless they are joined");
            helper.assertTrue(new LevelSite(level).put(space, two, second, Set.of(one)), "joined, they may");
            helper.assertTrue(level.getBlockState(space).getValue(ModuleBodyBlock.FILLED) == 3, "the weights add up");
            new LevelSite(level).take(space, firstGoes ? one : two);
            Map<Part, Fill> left = ((ModuleBodyEntity) level.getBlockEntity(space)).fills().parts();
            helper.assertTrue(left.equals(firstGoes ? Map.of(two, second) : Map.of(one, first)), "the other keeps all its cells, has " + left);
            helper.assertTrue(level.getBlockState(space).getValue(ModuleBodyBlock.FILLED) == (firstGoes ? 2 : 1), "and its own weight");
            new LevelSite(level).take(space, firstGoes ? two : one);
            helper.assertTrue(level.getBlockState(space).isAir(), "with the last one the body goes");
        }
        helper.succeed();
    }

    // --- Saving and ships -------------------------------------------------------------------------------------------

    /** Puts the foot away and loads it again from what it would save now. */
    private static ModuleFootEntity reload(GameTestHelper helper, BlockPos at) {
        ServerLevel level = helper.getLevel();
        BlockEntity before = level.getBlockEntity(at);
        CompoundTag saved = before.saveWithFullMetadata(level.registryAccess());
        BlockState state = level.getBlockState(at);
        level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_MOVE_BY_PISTON);
        level.setBlock(at, state, Block.UPDATE_CLIENTS);
        level.setBlockEntity(BlockEntity.loadStatic(at, state, saved, level.registryAccess()));
        ModuleFootEntity after = (ModuleFootEntity) level.getBlockEntity(at);
        helper.assertTrue(after != before && after.saveWithFullMetadata(level.registryAccess()).equals(saved), "everything must be the same after loading");
        return after;
    }

    /** Loaded again in every tick of a whole movement, the wing ends as one that was left alone. */
    @GameTest(template = "empty", batch = "module_saved", timeoutTicks = 600)
    public static void wingSavedInAnyTickEndsTheSame(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity[] foot = {wing(helper, at, 8)};
        blade(helper, foot[0], 5, true);
        Map<BlockPos, Map<Part, Fill>> shut = new HashMap<>(), open = new HashMap<>();
        Set<String> phases = new HashSet<>();
        Consumer<Double> disturbed = goal -> {
            phases.add(foot[0].getUpdateTag(level.registryAccess()).getString("phase") + (foot[0].wing().settled() ? "" : " at work"));
            foot[0] = reload(helper, at);
            helper.assertTrue(!foot[0].wing().moving() && foot[0].wing().opened(0) == goal, "on the way");
        };
        helper.startSequence().thenWaitUntil(() -> at(helper, foot[0], 0, "grown")).thenExecute(() -> {
            shut.putAll(ledger(level, at));
            power(level, at, true);
        }).thenWaitUntil(() -> at(helper, foot[0], 1, "open")).thenExecute(() -> {
            open.putAll(ledger(level, at));
            power(level, at, false);
        }).thenExecuteAfter(1, () -> {}).thenWaitUntil(() -> disturbed.accept(0.0)).thenWaitUntil(() -> at(helper, foot[0], 0, "shut again")).thenExecute(() -> {
            helper.assertTrue(ledger(level, at).equals(shut), "shut, every part must have its cells again");
            power(level, at, true);
        }).thenExecuteAfter(1, () -> {}).thenWaitUntil(() -> disturbed.accept(1.0)).thenWaitUntil(() -> at(helper, foot[0], 1, "open again")).thenExecute(() -> {
            helper.assertTrue(ledger(level, at).equals(open), "open, every part must have its cells again");
            helper.assertTrue(phases.stream().anyMatch(p -> p.startsWith("claim")) && phases.stream().anyMatch(p -> p.startsWith("breath")) && phases.stream().anyMatch(p -> p.startsWith("travel")), "it must have been saved in every phase, was in " + phases);
        }).thenSucceed();
    }

    static ServerSubLevel launch(GameTestHelper helper, BlockPos at) {
        BlockPos low = at.offset(-12, -14, -14), high = at.offset(12, 14, 12);
        return ship(helper, SubLevelAssemblyHelper.assembleBlocks(helper.getLevel(), at, around(helper.getLevel(), at), new BoundingBox3i(low.getX(), low.getY(), low.getZ(), high.getX(), high.getY(), high.getZ())));
    }

    /** What a ship made here takes along. */
    private static Set<BlockPos> around(ServerLevel level, BlockPos at) {
        return BlockPos.betweenClosedStream(at.offset(-12, -14, -14), at.offset(12, 14, 12)).filter(p -> !level.getBlockState(p).isAir()).map(BlockPos::immutable).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** The same for a test in which the ship shall not fall: she lies on a floor of her own from the start. */
    static ServerSubLevel launchAtRest(GameTestHelper helper, BlockPos at) {
        BoundingBox box = BoundingBox.encapsulatingPositions(around(helper.getLevel(), at)).orElseThrow();
        ServerSubLevel ship = launch(helper, at);
        floorUnder(helper, new BlockPos(box.minX(), box.minY(), box.minZ()), new BlockPos(box.maxX(), box.maxY(), box.maxZ()));
        return ship;
    }

    /**
     * A floor right under a ship that was made of the blocks from `low` to `high`. Without it she comes down on the invisible cages round the places of
     * all tests. They stand ten blocks apart, and a ship over the first of a row has none to one side: she tips over there, and which test is the first
     * changes with every new one.
     */
    static void floorUnder(GameTestHelper helper, BlockPos low, BlockPos high) {
        ServerLevel level = helper.getLevel();
        List<BlockPos> floor = BlockPos.betweenClosedStream(low.offset(-3, -1, -3), new BlockPos(high.getX() + 3, low.getY() - 1, high.getZ() + 3)).map(BlockPos::immutable).filter(p -> level.getBlockState(p).isAir()).toList();
        whenOver(helper, () -> floor.forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)));
        floor.forEach(p -> level.setBlock(p, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS));
    }

    static void nothingLeft(GameTestHelper helper, BlockPos at) {
        ServerLevel level = helper.getLevel();
        int dropped = 0;
        for (Block part : new Block[] {NeutronBlocks.FIORWING_ROW.get(), NeutronBlocks.FIORWING_TIP.get(), NeutronBlocks.FAE_FOOT.get()}) {
            dropped += drops(level, at, part);
        }
        helper.assertTrue(bodies(level, at).isEmpty() && dropped == 0, "nothing may stay behind or drop: " + bodies(level, at).size() + " bodies, " + dropped + " items");
    }

    @GameTest(template = "empty", batch = "module_ship", timeoutTicks = LONG)
    public static void wingGoesAlongWithAShipAndOpensInFlight(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity docked = wing(helper, at, 8);
        ModuleFootEntity[] foot = new ModuleFootEntity[1];
        ServerSubLevel[] ship = new ServerSubLevel[1];
        double[] mass = new double[1];
        ArmorStand someone = someone(helper);
        helper.startSequence().thenWaitUntil(() -> at(helper, docked, 0, "grown")).thenExecute(() -> {
            level.setBlockAndUpdate(at.north(), Blocks.REDSTONE_LAMP.defaultBlockState());
            int spaces = bodies(level, at).size();
            ship[0] = launch(helper, at);
            BlockPos there = ship[0].getPlot().getCenterBlock();
            foot[0] = (ModuleFootEntity) level.getBlockEntity(there);
            helper.assertTrue(foot[0] != null && foot[0].wing().rows(false) == 8 && foot[0].wing().finished(), "the wing must come along whole");
            helper.assertTrue(bodies(level, there).size() == spaces, "with its body: " + spaces + " spaces, now " + bodies(level, there).size());
            nothingLeft(helper, at);
        }).thenExecuteAfter(2, () -> {
            mass[0] = ship[0].getMassTracker().getMass();
            SubLevelAdapter.Anchor anchor = SubLevelAdapter.anchorOf(level, foot[0].getBlockPos());
            someone.setPos(SubLevelAdapter.toWorldPos(level, anchor.subLevelId(), Vec3.atCenterOf(lying(anchor.localPos(), 6)).add(0, 0.3, 0)));
            level.addFreshEntity(someone);
            power(level, foot[0].getBlockPos(), true);
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(foot[0].wing().stuck() != null && !foot[0].wing().moving(), "someone aboard must make it wait");
            someone.discard();
        }).thenWaitUntil(() -> at(helper, foot[0], 1, "open in flight")).thenExecute(() -> {
            BlockPos there = foot[0].getBlockPos();
            helper.assertTrue(body(level, there.offset(0, 8, 1)) && !body(level, lying(there, 5)), "it must stand up aboard");
            power(level, there, false);
        }).thenWaitUntil(() -> at(helper, foot[0], 0, "shut in flight")).thenExecuteAfter(2, () ->
            helper.assertTrue(Math.abs(ship[0].getMassTracker().getMass() - mass[0]) < 1e-6, "its body must weigh nothing: " + mass[0] + ", then " + ship[0].getMassTracker().getMass())
        ).thenSucceed();
    }

    /** A selection may miss a space of the wing, or hold nothing else of it. Neither side may keep a hole or a remnant. */
    @GameTest(template = "empty", batch = "module_partly_taken", timeoutTicks = 600)
    public static void partOfAWingIsTakenAlong(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper), left = lying(at, 5);
        ModuleFootEntity docked = wing(helper, at, 8);
        ModuleFootEntity[] foot = new ModuleFootEntity[1];
        Map<BlockPos, Map<Part, Fill>> whole = new HashMap<>();
        helper.startSequence().thenWaitUntil(() -> at(helper, docked, 0, "grown")).thenExecuteAfter(60, () -> {   // long after anybody looked at its body
            whole.putAll(ledger(level, at));
            BoundingBox3i one = new BoundingBox3i(left.getX(), left.getY(), left.getZ(), left.getX(), left.getY(), left.getZ());
            ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, left, List.of(left), one));
            helper.assertTrue(!body(level, left) && !docked.wing().settled(), "the wing must notice that a ship took one of its spaces");
            foot[0] = docked;
        }).thenWaitUntil(() -> at(helper, docked, 0, "mended")).thenExecute(() -> helper.assertTrue(ledger(level, at).equals(whole), "it must be whole again")).thenExecuteAfter(60, () -> {
            Set<BlockPos> some = new LinkedHashSet<>(bodies(level, at));
            some.remove(left);
            some.add(at);
            BlockPos low = at.offset(-14, -14, -14), high = at.offset(14, 14, 14);
            ServerSubLevel ship = ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, at, some, new BoundingBox3i(low.getX(), low.getY(), low.getZ(), high.getX(), high.getY(), high.getZ())));
            foot[0] = (ModuleFootEntity) level.getBlockEntity(ship.getPlot().getCenterBlock());
        }).thenWaitUntil(() -> {
            helper.assertTrue(bodies(level, at).isEmpty(), "what stayed behind must go: " + bodies(level, at));
            at(helper, foot[0], 0, "aboard");
        }).thenExecute(() -> {
            helper.assertTrue(bodies(level, foot[0].getBlockPos()).size() == whole.size(), "and aboard it must be whole");
            nothingLeft(helper, at);
        }).thenSucceed();
    }

    /** A ship may take a wing along while it lets go, travels or lands. */
    private static void launchedIn(GameTestHelper helper, String phase) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity docked = wing(helper, at, 8);
        ModuleFootEntity[] foot = new ModuleFootEntity[1];
        helper.startSequence().thenWaitUntil(() -> at(helper, docked, 0, "grown")).thenExecute(() -> level.setBlockAndUpdate(at.north(), Blocks.REDSTONE_BLOCK.defaultBlockState())).thenWaitUntil(() -> {
            boolean now = docked.getUpdateTag(level.registryAccess()).getString("phase").equals(phase) && (!phase.equals("rest") || !docked.wing().settled() && docked.wing().opened(0) == 1);
            helper.assertTrue(now, "waiting for " + phase);
        }).thenExecute(() -> {
            ServerSubLevel ship = launch(helper, at);
            foot[0] = (ModuleFootEntity) level.getBlockEntity(ship.getPlot().getCenterBlock());
            nothingLeft(helper, at);
        }).thenWaitUntil(() -> at(helper, foot[0], 1, "aboard")).thenExecute(() -> {
            BlockPos there = foot[0].getBlockPos();
            helper.assertTrue(foot[0].wing().rows(false) == 8 && body(level, there.offset(0, 8, 1)) && !body(level, lying(there, 5)), "whole, open and with its body");
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "module_launch_claim", timeoutTicks = LONG)
    public static void wingIsLaunchedWhileItClaims(GameTestHelper helper) {
        launchedIn(helper, "claim");
    }

    @GameTest(template = "empty", batch = "module_launch_breath", timeoutTicks = LONG)
    public static void wingIsLaunchedWhileItLetsGo(GameTestHelper helper) {
        launchedIn(helper, "breath");
    }

    @GameTest(template = "empty", batch = "module_launch_travel", timeoutTicks = LONG)
    public static void wingIsLaunchedOnTheWay(GameTestHelper helper) {
        launchedIn(helper, "travel");
    }

    @GameTest(template = "empty", batch = "module_launch_landing", timeoutTicks = LONG)
    public static void wingIsLaunchedWhileItLands(GameTestHelper helper) {
        launchedIn(helper, "rest");
    }

    /** Back to the terrain, turned or not: the other way from a launch. */
    static void land(ServerLevel level, BlockPos from, BlockPos to, Rotation turned) {
        List<BlockPos> all = new ArrayList<>();
        BlockPos.betweenClosed(from.offset(-14, -14, -14), from.offset(14, 14, 14)).forEach(p -> {
            if (!level.getBlockState(p).isAir()) {
                all.add(p.immutable());
            }
        });
        BlockPos one = new BlockPos(1, 0, 2);
        var move = IntStream.range(0, 4).mapToObj(angle -> new SubLevelAssemblyHelper.AssemblyTransform(from, to, angle, turned, level))
            .filter(t -> t.apply(from.offset(one)).equals(to.offset(one.rotate(turned)))).findFirst().orElseThrow();   // places must turn the way blocks do
        SubLevelAssemblyHelper.moveBlocks(level, move, all);
    }

    /** A ship that lands may be turned by quarters, and its wings with it, at rest or not, on a side as well as on a deck. */
    private static void landsIn(GameTestHelper helper, String phase) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity[] foot = new ModuleFootEntity[1];
        ServerSubLevel[] ship = new ServerSubLevel[1];
        var steps = helper.startSequence();
        for (Direction out : new Direction[] {Direction.SOUTH, Direction.UP, Direction.DOWN}) {
            for (Rotation turned : Rotation.values()) {
                String what = out + " turned " + turned + " in " + phase + ": ";
                Map<BlockPos, Map<Integer, Long>> before = new HashMap<>();
                steps.thenExecute(() -> {
                    clear(level, at, 14);
                    foot[0] = foot(level, at, out);
                    blade(helper, foot[0], 8, false);
                    level.setBlock(at.relative(out.getOpposite()), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                }).thenWaitUntil(() -> at(helper, foot[0], 0, what + "grown")).thenExecute(() -> {
                    ship[0] = launch(helper, at);
                    foot[0] = (ModuleFootEntity) level.getBlockEntity(ship[0].getPlot().getCenterBlock());
                    if (!phase.equals("rest")) {
                        level.setBlockAndUpdate(foot[0].getBlockPos().relative(out.getOpposite()), Blocks.REDSTONE_BLOCK.defaultBlockState());
                    }
                }).thenWaitUntil(() -> helper.assertTrue(foot[0].getUpdateTag(level.registryAccess()).getString("phase").equals(phase) && (!phase.equals("rest") || foot[0].wing().settled()), what + "waiting")).thenExecute(() -> {
                    BlockPos there = foot[0].getBlockPos();
                    ledger(level, there).forEach((p, fills) -> before.put(at.offset(p.subtract(there).rotate(turned)), numbers(fills)));
                    land(level, there, at, turned);
                    nothingLeft(helper, there);
                    foot[0] = reload(helper, at);   // also saved once more before its first tick
                    helper.assertTrue(foot[0] != null && foot[0].wing().rows(false) == 8 && foot[0].wing().finished() && foot[0].wing().out() == turned.rotate(out), what + "the wing must land whole");
                }).thenExecuteAfter(1, () -> {
                    if (phase.equals("rest")) {
                        Map<BlockPos, Map<Integer, Long>> now = new HashMap<>();
                        ledger(level, at).forEach((p, fills) -> now.put(p, numbers(fills)));
                        helper.assertTrue(now.keySet().equals(before.keySet()) && before.entrySet().stream().allMatch(e -> e.getValue().equals(now.get(e.getKey()))), what + "its body must lie as before, at once");
                    }
                }).thenWaitUntil(() -> at(helper, foot[0], phase.equals("rest") ? 0 : 1, what + "landed")).thenExecute(() -> {
                    ledger(level, at).forEach((p, fills) -> fills.keySet().forEach(part -> helper.assertTrue(part.owner().equals(at) && foot[0].owns(p, part.number()), what + "a stranger's body at " + p)));
                });
            }
        }
        steps.thenSucceed();
    }

    /** How many cells each part has: turning a space moves its cells about but changes no number. */
    private static Map<Integer, Long> numbers(Map<Part, Fill> fills) {
        return fills.entrySet().stream().collect(Collectors.toMap(e -> e.getKey().number(), e -> (long) Long.bitCount(e.getValue().solid())));
    }

    @GameTest(template = "empty", batch = "module_lands_rest", timeoutTicks = 2000)
    public static void wingLandsTurnedAtRest(GameTestHelper helper) {
        landsIn(helper, "rest");
    }

    @GameTest(template = "empty", batch = "module_lands_claim", timeoutTicks = 2000)
    public static void wingLandsTurnedWhileItClaims(GameTestHelper helper) {
        landsIn(helper, "claim");
    }

    @GameTest(template = "empty", batch = "module_lands_breath", timeoutTicks = 2000)
    public static void wingLandsTurnedWhileItLetsGo(GameTestHelper helper) {
        landsIn(helper, "breath");
    }

    @GameTest(template = "empty", batch = "module_lands_travel", timeoutTicks = 2000)
    public static void wingLandsTurnedOnTheWay(GameTestHelper helper) {
        landsIn(helper, "travel");
    }

    /**
     * A shut wing lies across the border of a chunk, and one of the two chunks goes: that of its foot, or that of its outer rows. Beside a
     * loaded chunk the game keeps it in memory, but nobody can reach it. Then both go, and come back from the disk. This happens at rest,
     * when the wing is about to open, and on its way back. Once all is there again it must be whole.
     */
    @GameTest(template = "empty", batch = "module_half_unloaded", timeoutTicks = 8000)
    public static void wingIsWholeAgainAfterHalfOfItWasUnloaded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos near = helper.absolutePos(new BlockPos(2, 40, 2));
        BlockPos at = new BlockPos((near.getX() >> 4 << 4) + 408, near.getY(), (near.getZ() >> 4 << 4) + 403);   // far from the chunks of all other tests
        int x = at.getX() >> 4, z = at.getZ() >> 4;
        ModuleFootEntity[] foot = new ModuleFootEntity[1];
        Map<BlockPos, Map<Part, Fill>> shut = new HashMap<>();
        level.setChunkForced(x, z, true);
        whenOver(helper, () -> {
            clear(level, at, 14);
            for (int k = -3; k <= 2; k++) {
                level.setChunkForced(x, z + k, false);
            }
        });
        var steps = helper.startSequence().thenWaitUntil(() -> helper.assertTrue(level.isPositionEntityTicking(at), "its chunk must tick")).thenExecute(() -> foot[0] = wing(helper, at, 8))
            .thenWaitUntil(() -> at(helper, foot[0], 0, "grown")).thenExecute(() -> {
                shut.putAll(ledger(level, at));
                helper.assertTrue(shut.keySet().stream().anyMatch(p -> p.getZ() >> 4 == z - 1) && shut.keySet().stream().anyMatch(p -> p.getZ() >> 4 == z), "it must lie in both chunks");
            });
        for (String gone : List.of("without its foot", "without its rows", "without both")) {
            // A chunk two away from a forced one is still there, the next is not.
            boolean both = gone.equals("without both"), footGoes = gone.equals("without its foot");
            int stays = footGoes ? z - 1 : z, goes = footGoes ? z : z - 1, beyond = footGoes ? z - 3 : z + 2;
            for (String phase : List.of("rest", "claim", "breath", "travel", "claim back", "travel back")) {
                String what = gone + ", " + phase + ": ";
                boolean back = phase.endsWith("back");
                steps.thenExecute(() -> {
                    if (!phase.equals("rest")) {
                        power(level, at, true);
                    }
                });
                if (back) {
                    steps.thenWaitUntil(() -> at(helper, foot[0], 1, what + "open")).thenExecute(() -> power(level, at, false));
                }
                steps.thenWaitUntil(() -> helper.assertTrue(foot[0].getUpdateTag(level.registryAccess()).getString("phase").equals(phase.replace(" back", "")), what + "waiting for it")).thenExecute(() -> {
                    level.setChunkForced(x, beyond, !both);
                    level.setChunkForced(x, z, false);
                }).thenWaitUntil(() -> {
                    helper.assertTrue(level.getChunkSource().getChunkNow(x, goes) == null, what + "one half must go");
                    helper.assertTrue(both ? foot[0].isRemoved() : level.getChunkSource().getChunkNow(x, stays) != null, what + (both ? "and be unloaded for good" : "and the other stay"));
                }).thenExecuteAfter(40, () -> {
                    helper.assertTrue(level.getChunkSource().getChunkNow(x, goes) == null && (level.getChunkSource().getChunkNow(x, stays) == null) == both, what + "nobody may load it meanwhile");
                    level.setChunkForced(x, z, true);
                    level.setChunkForced(x, beyond, false);
                }).thenWaitUntil(() -> helper.assertTrue(level.isPositionEntityTicking(at) && level.isLoaded(at.north(16)), what + "all must be back")).thenExecute(() -> {
                    ModuleFootEntity now = (ModuleFootEntity) level.getBlockEntity(at);
                    helper.assertTrue(both == (now != foot[0]), what + "the foot must be " + (both ? "a new one" : "the same"));
                    foot[0] = now;
                    power(level, at, false);
                }).thenExecuteAfter(4, () -> {}).thenWaitUntil(() -> at(helper, foot[0], 0, what + "shut again"))
                    .thenExecute(() -> helper.assertTrue(ledger(level, at).equals(shut), what + "every part must have its cells again"));
            }
        }
        steps.thenSucceed();
    }
}
