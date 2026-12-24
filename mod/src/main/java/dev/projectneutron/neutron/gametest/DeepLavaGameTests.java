package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.whenOver;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.DeepLava;
import dev.projectneutron.neutron.block.HeatGlassLidBlock;
import dev.projectneutron.neutron.block.HeatGlassPipeBlock;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.item.NeutronItems;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Chicken;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Lava led through covered gutters runs far, drains wholly and rests; in the open it is like any lava. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DeepLavaGameTests {
    private static final int REST = 40;   // ticks after which anything still moving would show

    private DeepLavaGameTests() {}

    /** Whatever a test built, and whatever ran out of it, goes when the test is over: another one takes every block near its ship along. */
    private static void clearAfter(GameTestHelper helper, BlockPos from, BlockPos to) {
        whenOver(helper, () -> BlockPos.betweenClosed(helper.absolutePos(from), helper.absolutePos(to)).forEach(at -> helper.getLevel().setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)));
    }

    private static BlockState source() {
        return NeutronBlocks.DEEP_LAVA.get().defaultBlockState();
    }

    /** Cells that follow each other, each one step from the last: `e`, `w`, `n`, `s` along a gutter and `d` down. */
    private static List<BlockPos> way(BlockPos from, String steps) {
        List<BlockPos> out = new ArrayList<>(List.of(from));
        for (char step : steps.toCharArray()) {
            BlockPos last = out.getLast();
            out.add(switch (step) {
                case 'e' -> last.east();
                case 'w' -> last.west();
                case 'n' -> last.north();
                case 's' -> last.south();
                default -> last.below();
            });
        }
        return out;
    }

    /** Cuts the cells out of solid stone and pours lava into the first. */
    private static void cut(GameTestHelper helper, List<BlockPos> cells) {
        clearAfter(helper, cells.stream().reduce(BlockPos::min).orElseThrow().offset(-2, -2, -2), cells.stream().reduce(BlockPos::max).orElseThrow().offset(2, 2, 2));
        for (BlockPos cell : cells) {
            BlockPos at = helper.absolutePos(cell);
            helper.getLevel().setChunkForced(SectionPos.blockToSectionCoord(at.getX()), SectionPos.blockToSectionCoord(at.getZ()), true);   // the runner lets go of it after the batch
            for (BlockPos wall : BlockPos.betweenClosed(cell.offset(-1, -1, -1), cell.offset(1, 1, 1))) {
                if (!cells.contains(wall)) {
                    helper.setBlock(wall, Blocks.STONE);
                }
            }
        }
        cells.forEach(cell -> helper.setBlock(cell, Blocks.AIR));
        helper.setBlock(cells.getFirst(), source());
    }

    private static FluidState lava(GameTestHelper helper, BlockPos cell) {
        FluidState there = helper.getBlockState(cell).getFluidState();
        helper.assertTrue(there.getType() instanceof DeepLava, "no lava at " + cell + ", there stands " + helper.getBlockState(cell));
        return there;
    }

    private static int run(GameTestHelper helper, BlockPos cell) {
        FluidState there = lava(helper, cell);
        return there.isSource() ? 0 : there.getValue(DeepLava.RUN);
    }

    private static void rests(GameTestHelper helper, List<BlockPos> cells) {
        ServerLevel level = helper.getLevel();
        for (BlockPos cell : cells) {
            BlockPos at = helper.absolutePos(cell);
            helper.assertFalse(level.getFluidTicks().hasScheduledTick(at, level.getFluidState(at).getType()), "the lava at " + cell + " should rest, " + helper.getBlockState(cell));
        }
    }

    /** As in a hall: down a pipe of eight blocks, two blocks on, round a corner, down three steps and along to a wall. Every foot counts anew. */
    @GameTest(template = "empty", batch = "deep_lava_hall", timeoutTicks = 1600)
    public static void aGutterLeadsLavaRoundACornerAndDownAStairAndDrains(GameTestHelper helper) {
        String steps = "e" + "d".repeat(8) + "ee" + "ssss" + "sd" + "sd" + "sd" + "s".repeat(12);
        List<BlockPos> cells = way(new BlockPos(1, 30, 1), steps);
        cut(helper, cells);
        List<BlockState> settled = new ArrayList<>();
        helper.startSequence().thenWaitUntil(() -> lava(helper, cells.getLast())).thenExecuteAfter(REST, () -> {
            int counted = 0;
            for (int i = 1; i < cells.size(); i++) {
                counted = steps.charAt(i - 1) == 'd' ? 0 : counted + 1;
                helper.assertTrue(run(helper, cells.get(i)) == counted, "cell " + i + " should be number " + counted + " from its foot, not " + helper.getBlockState(cells.get(i)));
            }
            rests(helper, cells);
            cells.forEach(cell -> settled.add(helper.getBlockState(cell)));
        }).thenExecuteAfter(REST, () -> {
            for (int i = 0; i < cells.size(); i++) {
                helper.assertTrue(helper.getBlockState(cells.get(i)) == settled.get(i), "cell " + i + " changed at rest");
            }
            helper.setBlock(cells.getFirst(), Blocks.STONE);
        }).thenWaitUntil(() -> cells.stream().skip(1).forEach(cell -> helper.assertTrue(helper.getBlockState(cell).isAir(), "without its source the gutter should drain; at " + cell + " stands " + helper.getBlockState(cell))))
            .thenSucceed();
    }

    /** It ends after its reach. Where the cover is broken it loses two levels a block, as in the open, and closing the cover brings it back. */
    @GameTest(template = "empty", batch = "deep_lava_reach", timeoutTicks = 2400)
    public static void aGutterHasAReachAndABrokenCoverLeaksLittle(GameTestHelper helper) {
        List<BlockPos> cells = way(new BlockPos(1, 30, 1), "e".repeat(DeepLava.REACH + 3));
        cut(helper, cells);
        BlockPos hole = cells.get(10).above();
        Runnable full = () -> {
            for (int i = 0; i < cells.size(); i++) {
                if (i <= DeepLava.REACH) {
                    helper.assertTrue(run(helper, cells.get(i)) == i, "cell " + i + " holds " + helper.getBlockState(cells.get(i)));
                } else {
                    helper.assertTrue(helper.getBlockState(cells.get(i)).isAir(), "it ran on to cell " + i);
                }
            }
            rests(helper, cells);
        };
        helper.startSequence().thenWaitUntil(() -> lava(helper, cells.get(DeepLava.REACH))).thenExecuteAfter(REST, () -> {
            full.run();
            helper.setBlock(hole, Blocks.AIR);
        }).thenWaitUntil(() -> {
            int[] left = {5, 3, 1};
            for (int i = 10; i < cells.size(); i++) {
                BlockState there = helper.getBlockState(cells.get(i));
                helper.assertTrue(i < 13 ? there.getFluidState().getAmount() == left[i - 10] : there.isAir(), "behind the hole cell " + i + " holds " + there);
            }
        }).thenExecuteAfter(REST, () -> {
            helper.assertTrue(helper.getBlockState(hole).isAir(), "lava should not rise through the hole");
            rests(helper, cells);
            helper.setBlock(hole, Blocks.STONE);
        }).thenWaitUntil(full).thenExecute(() -> helper.setBlock(cells.getFirst(), Blocks.STONE))
            .thenWaitUntil(() -> cells.stream().skip(1).forEach(cell -> helper.assertTrue(helper.getBlockState(cell).isAir(), "the whole reach should drain; at " + cell + " stands " + helper.getBlockState(cell)))).thenSucceed();
    }

    /** Through a hole in its side it runs three blocks out over an open floor, and the gutter behind the hole stays full. */
    @GameTest(template = "empty", batch = "deep_lava_side", timeoutTicks = 900)
    public static void aBrokenSideLeaksThreeBlocks(GameTestHelper helper) {
        List<BlockPos> cells = way(new BlockPos(1, 30, 1), "e".repeat(12));
        cut(helper, cells);
        BlockPos hole = cells.get(6).south(), from = hole.offset(-6, 0, 1), to = hole.offset(6, 0, 7);
        clearAfter(helper, from.offset(0, -4, 0), to.above(2));
        BlockPos.betweenClosed(from.below(), to.below()).forEach(at -> helper.setBlock(at, Blocks.STONE));
        helper.startSequence().thenWaitUntil(() -> lava(helper, cells.getLast())).thenExecuteAfter(REST, () -> helper.setBlock(hole, Blocks.AIR)).thenExecuteAfter(400, () -> {
            helper.assertTrue(run(helper, hole) == 7, "the hole is a gutter too, not " + helper.getBlockState(hole));
            for (BlockPos at : BlockPos.betweenClosed(from, to)) {
                int away = at.distManhattan(hole), left = helper.getBlockState(at).getFluidState().getAmount(), wanted = Math.max(0, 7 - 2 * away);
                helper.assertTrue(left == wanted, away + " blocks from the hole it is " + left + " deep, not " + wanted);
            }
            for (int i = 1; i < cells.size(); i++) {
                helper.assertTrue(run(helper, cells.get(i)) == i, "cell " + i + " holds " + helper.getBlockState(cells.get(i)));
            }
            rests(helper, cells);
        }).thenSucceed();
    }

    /** Two streams that meet go on as one, and a covered room more than one block wide is no gutter. */
    @GameTest(template = "empty", batch = "deep_lava_meeting", timeoutTicks = 900)
    public static void streamsMeetAndGoOn(GameTestHelper helper) {
        List<BlockPos> cells = way(new BlockPos(1, 30, 1), "eee" + "s".repeat(10));
        BlockPos other = cells.get(3).east(3);
        cells.addAll(way(other, "ww"));
        cut(helper, cells);
        helper.setBlock(other, source());
        List<BlockPos> room = new ArrayList<>(way(new BlockPos(1, 34, 1), "e".repeat(12)));
        room.addAll(way(room.get(1).south(), "e".repeat(11)));
        cut(helper, room);
        helper.startSequence().thenWaitUntil(() -> lava(helper, cells.get(13))).thenExecuteAfter(REST, () -> {
            for (int i = 1; i <= 13; i++) {
                helper.assertTrue(run(helper, cells.get(i)) == i, "cell " + i + " holds " + helper.getBlockState(cells.get(i)));
            }
            rests(helper, cells);
            helper.assertTrue(helper.getBlockState(room.get(6)).isAir(), "in a room two blocks wide it should run as in the open, not to " + helper.getBlockState(room.get(6)));
        }).thenExecute(() -> {
            helper.setBlock(cells.getFirst(), Blocks.STONE);
            helper.setBlock(other, Blocks.STONE);
        }).thenWaitUntil(() -> cells.stream().filter(cell -> !cell.equals(cells.getFirst()) && !cell.equals(other)).forEach(cell -> helper.assertTrue(helper.getBlockState(cell).isAir(), "it should drain, also at " + cell))).thenSucceed();
    }

    /** Fed by two springs, it stays full everywhere when the nearer one is closed and when it is opened again: every block changes its number once at most, and then all is calm. */
    @GameTest(template = "empty", batch = "deep_lava_springs", timeoutTicks = 1600)
    public static void oneOfTwoSpringsIsClosedWithoutABlink(GameTestHelper helper) {
        List<BlockPos> near = way(new BlockPos(1, 30, 8), "eee"), far = way(near.getLast().north(6), "ssssss"), on = way(near.getLast(), "e".repeat(12));
        Set<BlockPos> all = new LinkedHashSet<>(near);
        all.addAll(far);
        all.addAll(on);
        List<BlockPos> cells = List.copyOf(all);   // the near spring first
        cut(helper, cells);
        helper.setBlock(far.getFirst(), source());
        Map<BlockPos, BlockState> seen = new HashMap<>();
        Map<BlockPos, Integer> changes = new HashMap<>();
        boolean[] counts = {false};
        int[] tick = {0}, last = {0};
        helper.onEachTick(() -> {
            tick[0]++;
            for (BlockPos cell : counts[0] ? cells.subList(1, cells.size()) : List.<BlockPos>of()) {
                BlockState now = helper.getBlockState(cell), before = seen.put(cell, now);
                helper.assertTrue(now.getFluidState().getType() instanceof DeepLava, "it blinks at " + cell);
                if (before != null && before != now) {
                    changes.merge(cell, 1, Integer::sum);
                    last[0] = tick[0];
                }
            }
        });
        Runnable calm = () -> {
            changes.forEach((cell, times) -> helper.assertTrue(times == 1, cell + " changed " + times + " times"));
            helper.assertTrue(!changes.isEmpty() && tick[0] - last[0] > REST, "after " + changes.size() + " changes it should be calm, not still changing " + (tick[0] - last[0]) + " ticks ago");
            rests(helper, cells);
            changes.clear();
        };
        helper.startSequence().thenWaitUntil(() -> lava(helper, on.getLast())).thenExecuteAfter(REST, () -> {
            helper.assertTrue(run(helper, near.getLast()) == 3 && run(helper, on.getLast()) == 15, "both count from the near spring");
            counts[0] = true;
        }).thenExecuteAfter(2, () -> helper.setBlock(near.getFirst(), Blocks.STONE)).thenExecuteAfter(400, () -> {
            calm.run();
            helper.assertTrue(run(helper, near.getLast()) == 6 && run(helper, on.getLast()) == 18 && run(helper, near.get(1)) == 8, "all count from the far spring, not " + helper.getBlockState(on.getLast()));
            helper.setBlock(near.getFirst(), source());
        }).thenExecuteAfter(700, () -> {   // lava that rises takes its time, as in the game
            calm.run();
            helper.assertTrue(run(helper, near.getLast()) == 3 && run(helper, on.getLast()) == 15, "and again from the near one");
        }).thenSucceed();
    }

    /** On an open floor it covers what the game's own lava covers. */
    @GameTest(template = "empty", batch = "deep_lava_open", timeoutTicks = 600)
    public static void inTheOpenItRunsAsFarAsLava(GameTestHelper helper) {
        BlockPos ours = new BlockPos(5, 30, 5), games = ours.above(8);
        clearAfter(helper, ours.offset(-5, -1, -5), games.offset(5, 0, 5));
        for (BlockPos middle : List.of(ours, games)) {
            for (BlockPos at : BlockPos.betweenClosed(middle.offset(-5, -1, -5), middle.offset(5, -1, 5))) {
                helper.setBlock(at, Blocks.STONE);
                BlockPos there = helper.absolutePos(at);
                helper.getLevel().setChunkForced(SectionPos.blockToSectionCoord(there.getX()), SectionPos.blockToSectionCoord(there.getZ()), true);
            }
        }
        helper.setBlock(ours, source());
        helper.setBlock(games, Blocks.LAVA);
        helper.startSequence().thenExecuteAfter(240, () -> {
            int wet = 0;
            for (BlockPos at : BlockPos.betweenClosed(ours.offset(-5, 0, -5), ours.offset(5, 0, 5))) {
                FluidState one = helper.getBlockState(at).getFluidState(), other = helper.getBlockState(at.above(8)).getFluidState();
                helper.assertTrue(one.getAmount() == other.getAmount(), "at " + at.subtract(ours) + " ours is " + one.getAmount() + " deep and lava " + other.getAmount());
                wet += one.isEmpty() ? 0 : 1;
            }
            helper.assertTrue(wet == 25, "it covers " + wet + " blocks");
        }).thenSucceed();
    }

    /** It burns who is in it and nobody above its cover. */
    @GameTest(template = "empty", batch = "deep_lava_burns", timeoutTicks = 200)
    public static void itBurnsOnlyWhoTouchesIt(GameTestHelper helper) {
        BlockPos pool = new BlockPos(2, 30, 2), covered = pool.east(4);
        for (BlockPos cell : List.of(pool, covered)) {
            cut(helper, List.of(cell));
        }
        helper.setBlock(pool.above(), Blocks.AIR);
        Pig in = helper.spawnWithNoFreeWill(EntityType.PIG, pool.above()), on = helper.spawnWithNoFreeWill(EntityType.PIG, covered.above(2));
        helper.startSequence().thenExecuteAfter(30, () -> {
            helper.assertTrue(in.isOnFire() && in.getHealth() < in.getMaxHealth(), "a pig in the lava should burn; its health is " + in.getHealth());
            helper.assertTrue(!on.isOnFire() && on.getHealth() == on.getMaxHealth(), "a pig on the cover should not");
            on.discard();
        }).thenSucceed();
    }

    /** Whoever is in a pipe when it fills burns too. */
    @GameTest(template = "empty", batch = "deep_lava_pipe_burns", timeoutTicks = 200)
    public static void aFilledPipeBurns(GameTestHelper helper) {
        BlockPos foot = new BlockPos(2, 30, 2), top = foot.above(2);
        clearAfter(helper, foot.offset(-1, -1, -1), top.offset(1, 1, 1));
        helper.setBlock(foot.below(), Blocks.STONE);
        for (BlockPos cell : List.of(foot, foot.above())) {
            helper.setBlock(cell, BuildingBlocks.HEAT_GLASS_PIPE.get());
        }
        for (Direction side : Direction.Plane.HORIZONTAL) {
            helper.setBlock(top.relative(side), Blocks.STONE);
        }
        Chicken inside = helper.spawnWithNoFreeWill(EntityType.CHICKEN, foot);
        helper.startSequence().thenExecuteAfter(20, () -> {
            helper.assertTrue(!inside.isOnFire() && inside.getHealth() == inside.getMaxHealth(), "an empty pipe is harmless");
            helper.setBlock(top, source());
        }).thenExecuteAfter(40, () -> {
            helper.assertTrue(helper.getBlockState(foot).getValue(HeatGlassPipeBlock.FILLED), "the pipe should be full");
            helper.assertTrue(inside.isOnFire() || inside.isDeadOrDying(), "who is in it should burn; health " + inside.getHealth());
            inside.discard();
        }).thenSucceed();
    }

    /** Crafting its bucket makes no bucket out of nothing: as many go in as come out, the one that the game gives back included. */
    @GameTest(template = "empty")
    public static void craftingItsBucketKeepsTheCount(GameTestHelper helper) {
        CraftingInput input = CraftingInput.of(3, 1, List.of(new ItemStack(Items.LAVA_BUCKET), new ItemStack(Items.BUCKET), new ItemStack(Items.MAGMA_BLOCK)));
        CraftingRecipe recipe = helper.getLevel().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, helper.getLevel()).orElseThrow().value();
        ItemStack made = recipe.assemble(input, helper.getLevel().registryAccess());
        long back = recipe.getRemainingItems(input).stream().filter(left -> left.is(Items.BUCKET)).count();
        helper.assertTrue(made.is(NeutronItems.DEEP_LAVA_BUCKET.get()) && made.getCount() + back == 2, "of two buckets come " + made + " and " + back);
        CraftingInput without = CraftingInput.of(2, 1, List.of(new ItemStack(Items.LAVA_BUCKET), new ItemStack(Items.MAGMA_BLOCK)));
        helper.assertTrue(helper.getLevel().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, without, helper.getLevel()).isEmpty(), "it should ask for a bucket");
        helper.succeed();
    }

    /** A bucket pours it and takes it up, Create's tank holds it, what asks for lava finds it, and water turns it to stone. */
    @GameTest(template = "empty", batch = "deep_lava_handled", timeoutTicks = 200)
    public static void bucketsTanksAndWaterTakeItAsLava(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos floor = new BlockPos(2, 30, 2), at = floor.above(), tank = floor.east(6);
        clearAfter(helper, floor.offset(-9, -9, -9), floor.offset(10, 2, 9));   // the water runs
        helper.setBlock(floor, Blocks.STONE);
        Player player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "[lava]"));
        Vec3 feet = helper.absoluteVec(Vec3.atBottomCenterOf(at.above()));
        player.moveTo(feet.x, feet.y, feet.z, 0, 90);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(NeutronItems.DEEP_LAVA_BUCKET.get()));
        ItemStack left = player.getMainHandItem().use(level, player, InteractionHand.MAIN_HAND).getObject();
        helper.assertTrue(left.is(Items.BUCKET) && helper.getBlockState(at) == source(), "the bucket is " + left + " and there stands " + helper.getBlockState(at));
        helper.assertTrue(helper.getBlockState(at).getFluidState().is(FluidTags.LAVA) && NeutronBlocks.RUNNING_DEEP_LAVA_FLUID.get().is(FluidTags.LAVA), "it should count as lava");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
        ItemStack full = player.getMainHandItem().use(level, player, InteractionHand.MAIN_HAND).getObject();
        helper.assertTrue(full.is(NeutronItems.DEEP_LAVA_BUCKET.get()) && helper.getBlockState(at).isAir(), "the bucket should hold it, not " + full);
        helper.setBlock(tank, AllBlocks.FLUID_TANK.get());
        helper.setBlock(at, source());
        helper.setBlock(at.east(), Blocks.WATER);
        helper.startSequence().thenExecuteAfter(5, () -> {
            helper.assertTrue(helper.getBlockState(at).is(Blocks.OBSIDIAN), "water should turn it to obsidian, not " + helper.getBlockState(at));
            IFluidHandler holds = level.getCapability(Capabilities.FluidHandler.BLOCK, helper.absolutePos(tank), null);
            helper.assertTrue(holds != null && holds.fill(new FluidStack(NeutronBlocks.DEEP_LAVA_FLUID.get(), 1000), IFluidHandler.FluidAction.EXECUTE) == 1000, "a tank should take a bucket of it");
        }).thenSucceed();
    }

    /** A ship takes a running gutter along: every block stays as it was, and nothing ticks there. Without its source it drains aboard too. */
    @GameTest(template = "empty", batch = "deep_lava_ship", timeoutTicks = 800)
    public static void aGutterRunsOnAboardAShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<BlockPos> cells = way(new BlockPos(2, 40, 2), "eeededsss");
        cut(helper, cells);
        Map<BlockPos, BlockState> ship = new HashMap<>();
        BlockPos dock = helper.absolutePos(cells.getFirst());
        ServerSubLevel[] body = new ServerSubLevel[1];
        helper.startSequence().thenWaitUntil(() -> lava(helper, cells.getLast())).thenExecuteAfter(REST, () -> {
            BlockPos low = dock, high = dock;
            for (BlockPos cell : cells) {
                for (BlockPos at : BlockPos.betweenClosed(cell.offset(-1, -1, -1), cell.offset(1, 1, 1))) {
                    BlockPos there = helper.absolutePos(at);
                    ship.put(there.subtract(dock), level.getBlockState(there));
                    low = BlockPos.min(low, there);
                    high = BlockPos.max(high, there);
                }
            }
            body[0] = SubLevelAssemblyHelper.assembleBlocks(level, dock, ship.keySet().stream().map(dock::offset).toList(), new BoundingBox3i(low.getX(), low.getY(), low.getZ(), high.getX(), high.getY(), high.getZ()));
        }).thenExecuteAfter(2 * REST, () -> {
            BlockPos home = body[0].getPlot().getCenterBlock();
            ship.forEach((at, state) -> {
                BlockPos there = home.offset(at);
                helper.assertTrue(level.getBlockState(there) == state, "aboard at " + at + " stands " + level.getBlockState(there) + ", not " + state);
                helper.assertFalse(level.getFluidTicks().hasScheduledTick(there, state.getFluidState().getType()), "it should rest aboard at " + at);
            });
            level.setBlock(home, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        }).thenWaitUntil(() -> {
            BlockPos home = body[0].getPlot().getCenterBlock();
            ship.forEach((at, state) -> helper.assertTrue(at.equals(BlockPos.ZERO) || level.getBlockState(home.offset(at)).getFluidState().isEmpty(), "aboard it should drain, also at " + at));
        }).thenSucceed();
    }

    /** The glass of a hall: a pipe of three blocks, a gutter under lids and one step with its riser. It holds the lava, one may stand on it, and without lava only the glass is left. */
    @GameTest(template = "empty", batch = "deep_lava_glass", timeoutTicks = 1200)
    public static void lidRiserAndPipeHoldTheLava(GameTestHelper helper) {
        BlockPos top = new BlockPos(2, 36, 2), foot = top.below(4), brink = foot.south(3), landing = brink.below();
        List<BlockPos> pipes = List.of(top.below(), top.below(2), top.below(3)), run = new ArrayList<>(List.of(foot, foot.south(), foot.south(2), brink, landing, landing.south(), landing.south(2)));
        clearAfter(helper, top.offset(-2, -7, -2), top.offset(2, 2, 9));
        List<BlockPos> all = new ArrayList<>(run);
        all.addAll(pipes);
        all.add(top);
        BlockState lid = BuildingBlocks.HEAT_GLASS_LID.get().defaultBlockState();
        run.forEach(cell -> {
            for (BlockPos wall : List.of(cell.below(), cell.east(), cell.west(), cell.north(), cell.south())) {
                if (!all.contains(wall) && !wall.equals(brink.south())) {
                    helper.setBlock(wall, Blocks.STONE);
                }
            }
        });
        for (BlockPos cell : List.of(foot.south(), foot.south(2), brink, landing.south(2))) {
            helper.setBlock(cell.above(), lid);
        }
        helper.setBlock(brink.south(), lid.setValue(HeatGlassLidBlock.RISER, HeatGlassLidBlock.Riser.NORTH));
        pipes.forEach(cell -> helper.setBlock(cell, BuildingBlocks.HEAT_GLASS_PIPE.get()));
        for (BlockPos wall : List.of(top.east(), top.west(), top.north(), top.south())) {
            helper.setBlock(wall, Blocks.STONE);
        }
        helper.setBlock(top, source());
        Pig[] pig = new Pig[1];
        helper.startSequence().thenWaitUntil(() -> lava(helper, landing.south(2))).thenExecuteAfter(REST, () -> {
            for (BlockPos at : BlockPos.betweenClosed(top.offset(-2, -7, -2), top.offset(2, 1, 9))) {
                helper.assertTrue(helper.getBlockState(at).getFluidState().isEmpty() != all.contains(at), "at " + at + " stands " + helper.getBlockState(at));
            }
            helper.assertTrue(run(helper, brink) == 3 && run(helper, landing.south(2)) == 2, "it should count from the pipe's foot and again from the step's");
            rests(helper, all);
            BlockState middle = helper.getBlockState(pipes.get(1));
            helper.assertTrue(middle.getValue(HeatGlassPipeBlock.UP) && middle.getValue(HeatGlassPipeBlock.DOWN), "a pipe should go on in " + middle);
            pig[0] = helper.spawnWithNoFreeWill(EntityType.PIG, foot.south().above(2));
        }).thenExecuteAfter(REST, () -> {
            helper.assertTrue(!pig[0].isOnFire() && pig[0].getHealth() == pig[0].getMaxHealth() && pig[0].getY() > helper.absolutePos(foot).getY() + 1.1, "one stands on a lid unharmed");
            pig[0].discard();
            helper.setBlock(top, Blocks.AIR);
        }).thenWaitUntil(() -> all.forEach(cell -> helper.assertTrue(helper.getBlockState(cell).getFluidState().isEmpty(), "it should drain, also at " + cell)))
            .thenExecute(() -> pipes.forEach(cell -> helper.assertTrue(helper.getBlockState(cell).is(BuildingBlocks.HEAT_GLASS_PIPE), "the pipe should stay when it is empty"))).thenSucceed();
    }

    /** Create's pump leads it from one tank through its pipes into another, and none is lost. A pump pushes one way only, so one stands each way. */
    @GameTest(template = "empty", batch = "deep_lava_pump", timeoutTicks = 600)
    public static void aPumpMovesItThroughPipes(GameTestHelper helper) {
        List<BlockPos> rows = List.of(new BlockPos(1, 30, 2), new BlockPos(1, 34, 2));
        clearAfter(helper, rows.getFirst(), rows.getLast().offset(4, 0, 1));
        for (BlockPos from : rows) {
            Direction way = from == rows.getFirst() ? Direction.EAST : Direction.WEST;
            BlockState pipe = AllBlocks.GLASS_FLUID_PIPE.get().defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.X);
            helper.setBlock(from, AllBlocks.FLUID_TANK.get());
            helper.setBlock(from.east(4), AllBlocks.FLUID_TANK.get());
            helper.setBlock(from.east(1), pipe);
            helper.setBlock(from.east(3), pipe);
            helper.setBlock(from.east(2), AllBlocks.MECHANICAL_PUMP.get().defaultBlockState().setValue(BlockStateProperties.FACING, way));
            helper.setBlock(from.offset(2, 0, 1), AllBlocks.COGWHEEL.get().defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.X));
            helper.setBlock(from.offset(1, 0, 1), AllBlocks.CREATIVE_MOTOR.get().defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST));
            tank(helper, from).fill(new FluidStack(NeutronBlocks.DEEP_LAVA_FLUID.get(), 4000), IFluidHandler.FluidAction.EXECUTE);
        }
        helper.succeedWhen(() -> {
            int moved = 0;
            for (BlockPos from : rows) {
                FluidStack left = tank(helper, from).getFluidInTank(0), there = tank(helper, from.east(4)).getFluidInTank(0);
                helper.assertTrue(left.getAmount() + there.getAmount() == 4000, "of 4000 there are " + left.getAmount() + " and " + there.getAmount());
                moved += there.is(NeutronBlocks.DEEP_LAVA_FLUID.get()) && left.isEmpty() ? 1 : 0;
            }
            helper.assertTrue(moved == 1, moved + " of the two pumps moved it all");
        });
    }

    private static IFluidHandler tank(GameTestHelper helper, BlockPos at) {
        return helper.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, helper.absolutePos(at), null);
    }
}
