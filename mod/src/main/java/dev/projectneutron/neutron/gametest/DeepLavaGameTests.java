package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.whenOver;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.DeepLava;
import dev.projectneutron.neutron.block.ForgeLavaBlock;
import dev.projectneutron.neutron.block.HeatGlassLidBlock;
import dev.projectneutron.neutron.block.HeatGlassPipeBlock;
import dev.projectneutron.neutron.block.LavaFields;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.item.NeutronItems;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Chicken;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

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

    /** Cuts the cells out of solid stone and pours lava into the first, on land that runs. */
    private static void cut(GameTestHelper helper, List<BlockPos> cells) {
        List<BlockPos> places = cells.stream().map(helper::absolutePos).toList();
        Awake.land(helper, places.stream().reduce(BlockPos::min).orElseThrow(), places.stream().reduce(BlockPos::max).orElseThrow());
        hew(helper, cells);
    }

    /** The same on land that somebody else holds. */
    private static void hew(GameTestHelper helper, List<BlockPos> cells) {
        clearAfter(helper, cells.stream().reduce(BlockPos::min).orElseThrow().offset(-2, -2, -2), cells.stream().reduce(BlockPos::max).orElseThrow().offset(2, 2, 2));
        for (BlockPos cell : cells) {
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

    /** Looks at every block on every tick, and counts how often each changes until all is calm. */
    private static final class Watch {
        private final GameTestHelper helper;
        private final List<BlockPos> cells;
        private final Map<BlockPos, BlockState> seen = new HashMap<>();
        private final Map<BlockPos, Integer> changes = new HashMap<>();
        private int tick, last;
        private boolean mayGo;

        Watch(GameTestHelper helper, List<BlockPos> cells) {
            this.helper = helper;
            this.cells = cells;
            cells.forEach(cell -> seen.put(cell, helper.getBlockState(cell)));
            helper.onEachTick(this::look);
        }

        private void look() {
            tick++;
            for (BlockPos cell : cells) {
                BlockState now = helper.getBlockState(cell);
                helper.assertTrue(mayGo || !now.getFluidState().isEmpty(), "it blinks at " + cell);
                if (seen.put(cell, now) != now) {
                    changes.merge(cell, 1, Integer::sum);
                    last = tick;
                }
            }
        }

        /** Something changed, no block more than once, and for a while nothing has, nor waits to. */
        void calm(String when) {
            changes.forEach((cell, times) -> helper.assertTrue(times == 1, when + " " + cell + " changed " + times + " times"));
            helper.assertTrue(!changes.isEmpty() && tick - last > REST, when + " it should be calm after " + changes.size() + " changes, but the last was " + (tick - last) + " ticks ago");
            for (BlockPos cell : cells) {
                BlockPos at = helper.absolutePos(cell);
                helper.assertFalse(helper.getLevel().getFluidTicks().hasScheduledTick(at, NeutronBlocks.RUNNING_DEEP_LAVA_FLUID.get()), when + " the lava at " + cell + " should rest");
            }
            changes.clear();
        }

        /** From now on the lava may go, and in the end all of it has. */
        void letGo() {
            mayGo = true;
        }

        void empty(String when) {
            calm(when);
            cells.forEach(cell -> helper.assertTrue(helper.getBlockState(cell).getFluidState().isEmpty(), when + " nothing should be left at " + cell));
        }
    }

    /** Fed by two springs, it stays full everywhere when the nearer one is closed and when it is opened again; with both closed it drains. */
    @GameTest(template = "empty", batch = "deep_lava_springs", timeoutTicks = 2400)
    public static void oneOfTwoSpringsIsClosedWithoutABlink(GameTestHelper helper) {
        List<BlockPos> near = way(new BlockPos(1, 30, 8), "eee"), far = way(near.getLast().north(6), "ssssss"), on = way(near.getLast(), "e".repeat(12));
        Set<BlockPos> all = new LinkedHashSet<>(near);
        all.addAll(far);
        all.addAll(on);
        cut(helper, List.copyOf(all));   // the near spring first
        helper.setBlock(far.getFirst(), source());
        all.removeAll(List.of(near.getFirst(), far.getFirst()));
        Watch[] watch = new Watch[1];
        helper.startSequence().thenWaitUntil(() -> lava(helper, on.getLast())).thenExecuteAfter(REST, () -> {
            helper.assertTrue(run(helper, near.getLast()) == 3 && run(helper, on.getLast()) == 15, "both count from the near spring");
            watch[0] = new Watch(helper, List.copyOf(all));
            helper.setBlock(near.getFirst(), Blocks.STONE);
        }).thenExecuteAfter(400, () -> {
            watch[0].calm("with the near spring closed");
            helper.assertTrue(run(helper, near.getLast()) == 6 && run(helper, on.getLast()) == 18 && run(helper, near.get(1)) == 8, "all count from the far spring, not " + helper.getBlockState(on.getLast()));
            helper.setBlock(near.getFirst(), source());
        }).thenExecuteAfter(700, () -> {   // lava that rises takes its time, as in the game
            watch[0].calm("with the near spring open again");
            helper.assertTrue(run(helper, near.getLast()) == 3 && run(helper, on.getLast()) == 15, "and again from the near one");
            watch[0].letGo();
            helper.setBlock(near.getFirst(), Blocks.STONE);
            helper.setBlock(far.getFirst(), Blocks.STONE);
        }).thenExecuteAfter(500, () -> watch[0].empty("with both springs closed")).thenSucceed();
    }

    /** A gutter that runs in a ring does not feed itself. */
    @GameTest(template = "empty", batch = "deep_lava_ring", timeoutTicks = 1200)
    public static void aRingDrains(GameTestHelper helper) {
        List<BlockPos> feed = way(new BlockPos(1, 30, 4), "ee"), ring = way(feed.getLast().east(), "nneeeesssswwwwn");
        List<BlockPos> cells = new ArrayList<>(feed);
        cells.addAll(ring);
        cut(helper, cells);
        List<BlockPos> lava = List.copyOf(cells.subList(1, cells.size()));
        Watch[] watch = new Watch[1];
        helper.startSequence().thenWaitUntil(() -> lava.forEach(cell -> lava(helper, cell))).thenExecuteAfter(4 * REST, () -> {
            helper.assertTrue(run(helper, ring.get(8)) == 11, "the far side of the ring lies eleven blocks from the spring, not " + helper.getBlockState(ring.get(8)));
            rests(helper, cells);
            watch[0] = new Watch(helper, lava);
            watch[0].letGo();
            helper.setBlock(cells.getFirst(), Blocks.STONE);
        }).thenExecuteAfter(400, () -> watch[0].empty("without its spring the ring")).thenSucceed();
    }

    /** A hall as it is built: two springs over two pipes, their gutters meet, go down eight steps and along an aisle. One spring closed changes nothing to see, both closed drain it. */
    @GameTest(template = "empty", batch = "deep_lava_throne", timeoutTicks = 3600)
    public static void aThroneHallRunsAndDrains(GameTestHelper helper) {
        BlockPos one = new BlockPos(1, 45, 1), other = one.east(6);
        List<BlockPos> left = way(one, "dddddd" + "eee"), right = way(other, "dddddd" + "ww"), on = way(left.getLast(), "s" + "ds".repeat(8) + "s".repeat(19));
        Set<BlockPos> all = new LinkedHashSet<>(left);
        all.addAll(right);
        all.addAll(on);
        cut(helper, List.copyOf(all));
        for (int i = 1; i <= 5; i++) {
            helper.setBlock(one.below(i), BuildingBlocks.HEAT_GLASS_PIPE.get());
            helper.setBlock(other.below(i), BuildingBlocks.HEAT_GLASS_PIPE.get());
        }
        helper.setBlock(other, source());
        all.removeAll(List.of(one, other));
        List<BlockPos> pipe = left.subList(1, 6), rest = all.stream().filter(cell -> !pipe.contains(cell)).toList();
        Watch[] watch = new Watch[1];
        helper.startSequence().thenWaitUntil(() -> lava(helper, on.getLast())).thenExecuteAfter(4 * REST, () -> {
            helper.assertTrue(run(helper, left.getLast()) == 3 && run(helper, on.getLast()) == 20, "it should count anew from the last step, not " + helper.getBlockState(on.getLast()));
            rests(helper, List.copyOf(all));
            watch[0] = new Watch(helper, rest);
            helper.setBlock(one, Blocks.STONE);
        }).thenExecuteAfter(400, () -> {
            watch[0].calm("with one spring closed");
            pipe.forEach(cell -> helper.assertTrue(helper.getBlockState(cell).getFluidState().isEmpty(), "its pipe should be empty"));
            helper.assertTrue(run(helper, left.get(6)) == 6 && run(helper, on.getLast()) == 20, "the other one feeds it up to the foot of the empty pipe");
            watch[0].letGo();
            helper.setBlock(other, Blocks.STONE);
        }).thenExecuteAfter(1000, () -> watch[0].empty("with both springs closed")).thenSucceed();
    }

    /** As the game does it on a right click: on the block behind the lava first, if one is `near` enough, and if nothing came of that without a block. */
    private static InteractionResult clickLid(Player player, Vec3 eye, Vec3 at, boolean near) {
        player.setPos(eye.subtract(0, player.getEyeHeight(), 0));
        player.lookAt(EntityAnchorArgument.Anchor.EYES, at);
        ItemStack lids = player.getMainHandItem();
        BlockHitResult behind = SubLevelAdapter.look(player, eye, eye.add(player.getLookAngle().scale(player.blockInteractionRange())));
        InteractionResult laid = near && behind.getType() == HitResult.Type.BLOCK ? lids.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, behind)) : InteractionResult.PASS;
        return laid == InteractionResult.PASS ? lids.use(player.level(), player, InteractionHand.MAIN_HAND).getResult() : laid;
    }

    /** Makes a ship of all that stands between two places, two blocks over a floor of iron, and it goes with the test. The ground of the test's own world does not hold it. */
    private static ServerSubLevel ship(GameTestHelper helper, BlockPos dock, BlockPos low, BlockPos high) {
        ServerLevel level = helper.getLevel();
        List<BlockPos> floor = BlockPos.betweenClosedStream(low.offset(-8, -2, -8), new BlockPos(high.getX() + 8, low.getY() - 2, high.getZ() + 8)).map(BlockPos::immutable).toList();
        ChunkPos.rangeClosed(new ChunkPos(floor.getFirst()), new ChunkPos(floor.getLast())).forEach(at -> level.setChunkForced(at.x, at.z, true));   // nobody moves in a chunk beside the test's own, and nobody burns there
        floor.forEach(at -> level.setBlock(at, Blocks.IRON_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS));
        whenOver(helper, () -> floor.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)));
        List<BlockPos> all = BlockPos.betweenClosedStream(low, high).map(BlockPos::immutable).filter(at -> !level.getBlockState(at).isAir()).toList();
        return ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, all, new BoundingBox3i(low.getX(), low.getY(), low.getZ(), high.getX(), high.getY(), high.getZ())));
    }

    private static void liesStill(GameTestHelper helper, ServerSubLevel ship, BlockPos dock) {
        double down = dock.getY() - ship.logicalPose().transformPosition(Vec3.atLowerCornerOf(ship.getPlot().getCenterBlock())).y;
        helper.assertTrue(down > 0.5 && down < 2 && RigidBodyHandle.of(ship).getLinearVelocity(new Vector3d()).length() < 0.05, "the ship should lie on the floor, but is " + down + " down");
    }

    /** What a player looks at, for a test that fails. */
    private static String seen(Player player) {
        Vec3 eye = player.getEyePosition();
        BlockHitResult hit = player.level().clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(player.blockInteractionRange())), ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, player));
        return hit.getType() + " " + player.level().getBlockState(hit.getBlockPos()) + " at " + hit.getBlockPos() + ", with the eyes at " + eye;
    }

    /** On the ground and aboard: one walks along an open gutter, looks at the lava ahead and lays a lid over it; the lava runs on under them to the end. */
    private static void closesLidByLid(GameTestHelper helper, boolean aboard) {
        ServerLevel level = helper.getLevel();
        List<BlockPos> cells = way(new BlockPos(2, 40, 2), "eeeeeeee");
        cut(helper, cells);
        cells.forEach(cell -> helper.setBlock(cell.above(), Blocks.AIR));
        BlockState lid = BuildingBlocks.HEAT_GLASS_LID.get().defaultBlockState();
        helper.setBlock(cells.getFirst().above(), lid);
        BlockPos dock = helper.absolutePos(cells.getFirst());
        ServerSubLevel[] body = new ServerSubLevel[1];
        Player player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "[lids]"));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(lid.getBlock(), 20));
        Supplier<BlockPos> home = () -> aboard ? body[0].getPlot().getCenterBlock() : dock;
        UnaryOperator<Vec3> world = at -> aboard ? body[0].logicalPose().transformPosition(at) : at;
        var steps = helper.startSequence().thenExecuteAfter(REST, () -> {
            if (aboard) {
                BlockPos low = dock.offset(-1, -1, -1), high = dock.offset(cells.size(), 1, 1);
                body[0] = ship(helper, dock, low, high);
            }
        }).thenExecuteAfter(REST, () -> {}).thenWaitUntil(() -> {
            if (aboard) {
                liesStill(helper, body[0], dock);
            }
        });
        for (int i = 1; i < cells.size(); i++) {
            int step = i;
            steps.thenWaitUntil(() -> {
                FluidState there = level.getFluidState(home.get().east(step));
                helper.assertTrue(there.getType() instanceof DeepLava, "the lava should have run on to block " + step);
            }).thenExecute(() -> {
                BlockPos lava = home.get().east(step);
                Vec3 at = Vec3.atBottomCenterOf(lava).add(0, 0.1, 0);
                InteractionResult laid = clickLid(player, world.apply(at.add(-1, 2.3, 0)), world.apply(at), step % 2 == 0);
                helper.assertTrue(laid.consumesAction() && level.getBlockState(lava.above()).is(lid.getBlock()), "over block " + step + " stands " + level.getBlockState(lava.above()) + ", the click gave " + laid + "; one looks at " + seen(player) + "; the lava is at " + lava + ", which is " + world.apply(at) + " in the world");
                helper.assertTrue(level.getFluidState(lava).getType() instanceof DeepLava && player.getMainHandItem().getCount() == 20 - step, "one lid, and none into the lava itself");
            });
        }
        steps.thenExecuteAfter(4 * REST, () -> {
            FluidState last = level.getFluidState(home.get().east(cells.size() - 1));
            helper.assertTrue(last.getType() instanceof DeepLava && last.getValue(DeepLava.RUN) == cells.size() - 1, "closed, it is one gutter to its end, not " + last);
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "deep_lava_lids", timeoutTicks = 1600)
    public static void oneClosesAFullGutterLidByLid(GameTestHelper helper) {
        closesLidByLid(helper, false);
    }

    @GameTest(template = "empty", batch = "deep_lava_lids_ship", timeoutTicks = 1600)
    public static void oneClosesAFullGutterLidByLidAboardAShip(GameTestHelper helper) {
        closesLidByLid(helper, true);
    }

    /** No lid goes over lava that something else covers, nor into a fall, its spring or the lava itself, and a floor beside it is still a floor. */
    @GameTest(template = "empty", batch = "deep_lava_lids_else", timeoutTicks = 200)
    public static void aLidGoesOnlyWhereThereIsRoom(GameTestHelper helper) {
        BlockPos pool = new BlockPos(2, 20, 2), floor = pool.east(3);
        clearAfter(helper, pool.offset(-2, -1, -2), floor.offset(2, 8, 2));
        BlockPos.betweenClosed(pool.offset(-1, -1, -1), pool.offset(1, 0, 1)).forEach(at -> helper.setBlock(at, Blocks.STONE));
        helper.setBlock(pool, source());
        helper.setBlock(floor, Blocks.STONE);
        Player player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "[lid]"));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(BuildingBlocks.HEAT_GLASS_LID.get(), 20));
        for (BlockPos on : List.of(floor, pool)) {
            Vec3 at = helper.absoluteVec(Vec3.atCenterOf(on));
            InteractionResult laid = clickLid(player, at.add(0.1, 3, 0), at, true);
            helper.assertTrue(laid.consumesAction() && helper.getBlockState(on.above()).is(BuildingBlocks.HEAT_GLASS_LID.get()), "over " + on + " stands " + helper.getBlockState(on.above()));
        }
        helper.setBlock(pool.above(), Blocks.STONE_PRESSURE_PLATE);
        helper.setBlock(pool.west(), Blocks.AIR);   // from the side one sees the lava under the plate
        Vec3 at = helper.absoluteVec(Vec3.atCenterOf(pool));
        InteractionResult laid = clickLid(player, at.add(-2, 0, 0), at, true);
        helper.assertTrue(!laid.consumesAction() && helper.getBlockState(pool.above()).is(Blocks.STONE_PRESSURE_PLATE) && helper.getBlockState(pool.above(2)).isAir() && helper.getBlockState(pool).getFluidState().isSource(), "nothing should be laid, but " + laid);
        BlockPos spring = pool.above(6), fall = spring.below();
        helper.setBlock(spring, source());
        helper.setBlock(fall, source().setValue(LiquidBlock.LEVEL, 8));
        at = helper.absoluteVec(Vec3.atCenterOf(fall));
        laid = clickLid(player, at.add(-2, 0, 0), at, true);
        helper.assertTrue(!laid.consumesAction() && helper.getBlockState(spring).getFluidState().isSource() && helper.getBlockState(fall).getFluidState().getType() instanceof DeepLava, "a lid went into a fall: " + laid);
        // The server hears which block was clicked before it hears that the player has turned: here the player still looks elsewhere.
        BlockHitResult ground = new BlockHitResult(helper.absoluteVec(Vec3.atBottomCenterOf(pool)), Direction.UP, helper.absolutePos(pool.below()), false);
        laid = player.getMainHandItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, ground));
        helper.assertTrue(laid == InteractionResult.PASS && helper.getBlockState(pool).getFluidState().isSource() && player.getMainHandItem().getCount() == 18, "the ground under lava was clicked, and the lid went into the lava: " + laid);
        helper.succeed();
    }

    private static String took(List<Long> times) {
        List<Long> sorted = times.stream().sorted().toList();
        return sorted.isEmpty() ? "none at the limit" : String.format("%d ticks at the limit took %.1f ms in the middle and %.1f at most", sorted.size(), sorted.get(sorted.size() / 2) / 1e6, sorted.getLast() / 1e6);
    }

    /** A wide field of crossing gutters, closed at once, is far more than a tick may look at: it takes its time, keeps to the limit and still drains to the last block. */
    @GameTest(template = "empty", batch = "deep_lava_field", timeoutTicks = 12000)
    public static void aLargeFieldKeepsToTheLimitOfATick(GameTestHelper helper) {
        int half = 16;
        BlockPos middle = new BlockPos(8, 30, 8);
        Set<BlockPos> all = new LinkedHashSet<>(List.of(middle));
        for (BlockPos at : BlockPos.betweenClosed(middle.offset(-half, 0, -half), middle.offset(half, 0, half))) {
            if ((at.getX() - middle.getX()) % 2 == 0 || (at.getZ() - middle.getZ()) % 2 == 0) {
                all.add(at.immutable());
            }
        }
        cut(helper, List.copyOf(all));
        int turn = 5 * 4 * all.size();   // whoever reaches the limit ends its turn: it looks for itself and its four neighbours, at four sides of every block
        int[] most = new int[1];
        long[] last = {System.nanoTime()};
        List<Long> times = new ArrayList<>();   // of the ticks with all the search that one may hold
        helper.onEachTick(() -> {
            long now = System.nanoTime();
            most[0] = Math.max(most[0], DeepLava.looks(helper.getLevel()));
            if (DeepLava.looks(helper.getLevel()) >= DeepLava.LOOKS) {
                times.add(now - last[0]);
            }
            last[0] = now;
            helper.assertTrue(DeepLava.looks(helper.getLevel().getServer().getLevel(Level.NETHER)) == 0, "another dimension has its own limit");
        });
        helper.startSequence().thenWaitUntil(() -> all.forEach(cell -> lava(helper, cell))).thenExecute(() -> {
            Neutron.LOGGER.info("deep lava, a large field fills: at most {} blocks looked at in a tick, {}", most[0], took(times));
            helper.assertTrue(most[0] < DeepLava.LOOKS + turn, "while it fills a tick looked at " + most[0] + " blocks");
            most[0] = 0;
            times.clear();
            helper.setBlock(middle, Blocks.STONE);
        }).thenWaitUntil(() -> all.stream().filter(cell -> !cell.equals(middle)).forEach(cell -> helper.assertTrue(helper.getBlockState(cell).isAir(), "it should drain, also at " + cell))).thenExecute(() -> {
            Neutron.LOGGER.info("deep lava, a large field drains: at most {} blocks looked at in a tick, {}", most[0], took(times));
            helper.assertTrue(most[0] >= DeepLava.LOOKS, "the field should reach the limit, or it proves nothing: " + most[0]);
            helper.assertTrue(most[0] < DeepLava.LOOKS + turn, "a tick looked at " + most[0] + " blocks");
        }).thenSucceed();
    }

    /**
     * A gutter between two springs, the nearer one in ground that is let go. It loads nothing: it counts from the farther spring, and by itself from the nearer
     * one again once that is back. With the farther one closed meanwhile, whatever the nearer one may feed stays.
     */
    @GameTest(template = "empty", batch = "deep_lava_unloaded", timeoutTicks = 6000)
    public static void itLoadsNoGroundAndAsksAgain(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos here = helper.absolutePos(new BlockPos(2, 40, 2));
        BlockPos corner = new BlockPos((here.getX() >> 4 << 4) + 800, here.getY(), (here.getZ() >> 4 << 4) + 807).subtract(helper.absolutePos(BlockPos.ZERO));   // far from the chunks of all other tests; the game's own `relativePos` turns it round
        List<BlockPos> cells = way(corner.east(8), "e".repeat(42));   // chunk 0 stays; 1 ticks beside it, 2 is there, 3 with the near spring goes
        BlockPos far = cells.getFirst(), near = cells.getLast(), at = corner.east(30), dry = corner.east(12);
        int x = SectionPos.blockToSectionCoord(helper.absolutePos(corner).getX()), z = SectionPos.blockToSectionCoord(helper.absolutePos(corner).getZ());
        Runnable gone = () -> helper.assertTrue(level.getChunkSource().getChunkNow(x + 3, z) == null, "the ground of the near spring must be gone");
        helper.assertTrue((helper.absolutePos(corner).getX() & 15) == 0 && helper.absolutePos(at).getX() >> 4 == x + 1 && helper.absolutePos(near).getX() >> 4 == x + 3, "each must lie in its chunk");
        for (int i = 0; i <= 3; i++) {
            Awake.hold(level, x + i, z, true);   // the runner lets go of them after the batch
        }
        hew(helper, cells);
        helper.setBlock(near, source());
        Awake.hold(level, x + 1, z, false);
        Awake.hold(level, x + 2, z, false);
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(run(helper, at) == 20 && run(helper, dry) == 4, "each counts from the spring that is nearer")).thenExecuteAfter(4 * REST, () -> {
            rests(helper, cells);
            Awake.hold(level, x + 3, z, false);
        }).thenWaitUntil(gone).thenExecute(() -> level.scheduleTick(helper.absolutePos(at), NeutronBlocks.RUNNING_DEEP_LAVA_FLUID.get(), 1)).thenExecuteAfter(REST, () -> {
            gone.run();
            helper.assertTrue(run(helper, at) == 22, "it should count from the far spring, not " + helper.getBlockState(at));
            helper.assertTrue(SubLevelAdapter.getLoadedNeighborState(level, helper.absolutePos(near.west(3)), helper.absolutePos(near)) == null, "ground that is not loaded has nothing to show");
            gone.run();
            Awake.hold(level, x + 3, z, true);
        }).thenWaitUntil(() -> helper.assertTrue(run(helper, at) == 20, "nobody touched it, and it should count from the near spring again")).thenExecute(() -> Awake.hold(level, x + 3, z, false)).thenWaitUntil(gone)
            .thenExecute(() -> helper.setBlock(far, Blocks.STONE)).thenExecuteAfter(600, () -> {
                gone.run();
                helper.assertTrue(helper.getBlockState(dry).isAir(), "no spring can reach it here, there stands " + helper.getBlockState(dry));
                lava(helper, at);
                Awake.hold(level, x + 3, z, true);
            }).thenExecuteAfter(300, () -> {
                helper.assertTrue(run(helper, at) == 20, "the near spring feeds it, not " + helper.getBlockState(at));
                helper.setBlock(near, Blocks.STONE);
            }).thenWaitUntil(() -> cells.stream().filter(cell -> !cell.equals(far) && !cell.equals(near)).forEach(cell -> helper.assertTrue(helper.getBlockState(cell).isAir(), "it should drain, also at " + cell))).thenSucceed();
    }

    /** On an open floor it covers what the game's own lava covers. */
    @GameTest(template = "empty", batch = "deep_lava_open", timeoutTicks = 600)
    public static void inTheOpenItRunsAsFarAsLava(GameTestHelper helper) {
        BlockPos ours = new BlockPos(5, 30, 5), games = ours.above(8);
        clearAfter(helper, ours.offset(-5, -1, -5), games.offset(5, 0, 5));
        Awake.land(helper, helper.absolutePos(ours), 5);
        for (BlockPos middle : List.of(ours, games)) {
            for (BlockPos at : BlockPos.betweenClosed(middle.offset(-5, -1, -5), middle.offset(5, -1, 5))) {
                helper.setBlock(at, Blocks.STONE);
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

    private static boolean unharmed(LivingEntity who) {
        return !who.isOnFire() && who.getHealth() == who.getMaxHealth();
    }

    /** Pressed against the glass of a full pipe, or on its rim, nobody burns; who falls into its open end does. */
    @GameTest(template = "empty", batch = "deep_lava_pipe_glass", timeoutTicks = 200)
    public static void onlyWhoFallsIntoAPipeBurns(GameTestHelper helper) {
        BlockPos pipe = new BlockPos(3, 30, 3);
        clearAfter(helper, pipe.offset(-2, -1, -2), pipe.offset(2, 2, 2));
        BlockState full = BuildingBlocks.HEAT_GLASS_PIPE.get().defaultBlockState().setValue(HeatGlassPipeBlock.FILLED, true);
        BlockPos.betweenClosed(pipe.offset(-2, -1, -2), pipe.offset(2, -1, 2)).forEach(at -> helper.setBlock(at, Blocks.STONE));
        List<Pig> pressed = new ArrayList<>();
        for (Direction side : Direction.Plane.HORIZONTAL) {
            Pig pig = helper.spawnWithNoFreeWill(EntityType.PIG, pipe.relative(side));
            pig.setPos(helper.absoluteVec(Vec3.atBottomCenterOf(pipe).add(Vec3.atLowerCornerOf(side.getNormal()).scale(0.5 + pig.getBbWidth() / 2))));
            pressed.add(pig);
        }
        Pig rim = helper.spawnWithNoFreeWill(EntityType.PIG, pipe.above());
        pressed.add(rim);
        helper.onEachTick(() -> helper.getLevel().setBlock(helper.absolutePos(pipe), full, Block.UPDATE_CLIENTS));   // it would drain without a spring
        Chicken[] falls = new Chicken[1];
        helper.startSequence().thenExecuteAfter(REST, () -> {
            pressed.forEach(pig -> helper.assertTrue(unharmed(pig), "glass should hurt nobody, but it did at " + pig.position().subtract(helper.absoluteVec(Vec3.atBottomCenterOf(pipe)))));
            pressed.forEach(Pig::discard);
            falls[0] = helper.spawn(EntityType.CHICKEN, pipe.above());
        }).thenWaitUntil(() -> helper.assertTrue(falls[0].isOnFire() || falls[0].isDeadOrDying(), "who falls into the open end should burn, at " + falls[0].position()))
            .thenExecute(() -> falls[0].discard()).thenSucceed();
    }

    /** The same aboard a ship that lies askew: beside the pipe one is unharmed, in it one burns, and so one does in open lava. */
    @GameTest(template = "empty", batch = "deep_lava_pipe_ship", timeoutTicks = 400)
    public static void aboardOnlyWhoIsInThePipeBurns(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos near = new BlockPos(4, 40, 4), corner = near.east(15 - (helper.absolutePos(near).getX() & 15));   // at the end of a chunk, so that the pool always lies in the next one
        BlockPos dock = helper.absolutePos(corner), low = dock.offset(-2, -1, -2), high = dock.offset(4, 1, 2);
        BlockState full = BuildingBlocks.HEAT_GLASS_PIPE.get().defaultBlockState().setValue(HeatGlassPipeBlock.FILLED, true);
        clearAfter(helper, corner.offset(-2, -1, -2), corner.offset(4, 1, 2));
        BlockPos.betweenClosed(low, new BlockPos(high.getX(), low.getY(), high.getZ())).forEach(at -> level.setBlock(at, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS));
        level.setBlock(dock, full, Block.UPDATE_CLIENTS);
        BlockPos pool = new BlockPos(3, 0, 0);
        for (Direction side : Direction.Plane.HORIZONTAL) {
            level.setBlock(dock.offset(pool).relative(side), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        level.setBlock(dock.offset(pool), source(), Block.UPDATE_CLIENTS);
        ServerSubLevel ship = ship(helper, dock, low, high);
        BlockPos home = ship.getPlot().getCenterBlock();
        UnaryOperator<Vec3> world = at -> ship.logicalPose().transformPosition(Vec3.atBottomCenterOf(home).add(at));
        double[] turned = new double[1], glass = new double[1];   // how far the ship has turned, and how near one comes to the middle of the pipe before the glass stops one
        Map<String, Supplier<Vec3>> places = Map.of("beside", () -> new Vec3(0, 0, glass[0]), "on the other side", () -> new Vec3(-glass[0], 0, 0), "in the pipe", () -> Vec3.ZERO, "in the lava", () -> Vec3.atLowerCornerOf(pool));
        Map<String, Chicken> who = new HashMap<>();
        helper.startSequence().thenExecuteAfter(2, () -> {   // up a little and round, so that it lies askew to everybody
            Vector3d middle = new Vector3d(ship.getMassTracker().getCenterOfMass());
            Vec3 local = new Vec3(middle.x, middle.y, middle.z).subtract(Vec3.atLowerCornerOf(home));
            long id = SubLevelAdapter.anchorOf(level, home).subLevelId();
            double mass = ship.getMassTracker().getMass();
            SubLevelAdapter.applyImpulse(level, id, local, new Vec3(0, 5 * mass, 0));
            SubLevelAdapter.applyImpulse(level, id, local.add(2, 0, 0), new Vec3(0, 0, mass));
            SubLevelAdapter.applyImpulse(level, id, local.add(-2, 0, 0), new Vec3(0, 0, -mass));
        }).thenExecuteAfter(REST, () -> {}).thenWaitUntil(() -> liesStill(helper, ship, dock)).thenExecute(() -> {
            Vec3 along = world.apply(new Vec3(1, 0, 0)).subtract(world.apply(Vec3.ZERO));
            turned[0] = Math.toDegrees(Math.atan2(along.z, along.x));
            glass[0] = 0.5 + 0.2 * (Math.abs(along.x) + Math.abs(along.z)) + 0.002;
            helper.assertTrue(Math.abs(turned[0]) % 90 > 5 && Math.abs(turned[0]) % 90 < 85, "the ship should lie askew, but has turned by " + turned[0]);
            places.keySet().forEach(name -> {
                Chicken one = helper.spawnWithNoFreeWill(EntityType.CHICKEN, new BlockPos(4, 46, 4));
                whenOver(helper, one::discard);
                who.put(name, one);
            });
        }).thenExecuteFor(REST, () -> {
            level.setBlock(home, full, Block.UPDATE_CLIENTS);
            places.forEach((name, at) -> who.get(name).setPos(world.apply(at.get())));
        }).thenExecute(() -> {
            liesStill(helper, ship, dock);   // so that whatever fails now is the fault of the glass
            for (String name : List.of("beside", "on the other side")) {
                helper.assertTrue(unharmed(who.get(name)), "the glass should hurt nobody " + name + " on a ship turned by " + turned[0]);
            }
            for (String name : List.of("in the pipe", "in the lava")) {
                Chicken one = who.get(name);
                BlockPos filled = home.offset(name.equals("in the lava") ? pool : BlockPos.ZERO);
                helper.assertFalse(unharmed(one), "aboard one should burn " + name + ", standing at " + one.position() + ", " + (level.isPositionEntityTicking(one.blockPosition()) ? "" : "where nobody moves, ")
                    + "with " + level.getBlockState(filled) + " at " + ship.logicalPose().transformPosition(Vec3.atBottomCenterOf(filled)) + " on a ship turned by " + turned[0]);
            }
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
        LavaFields heard = new LavaFields();
        Supplier<Vec3> ear = () -> body[0] == null ? dock.above(4).getCenter() : SubLevelAdapter.outOfPlot(level, body[0].getPlot().getCenterBlock().above(4).getCenter());   // it falls
        List<LavaFields.Tone> dry = new ArrayList<>();
        Runnable left = () -> ship.keySet().forEach(at -> helper.assertTrue(level.getBlockState(dock.offset(at)).isAir(), "left behind at the dock, at " + at + ": " + level.getBlockState(dock.offset(at))));
        helper.startSequence().thenWaitUntil(() -> lava(helper, cells.getLast())).thenExecuteAfter(REST, () -> {
            heard.look(level, ear.get());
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
            left.run();   // at once, and on every tick from now on: it would burn whoever stands at the dock
            helper.assertTrue(heard.look(level, ear.get()) == null, "a ship that took its lava along ran nothing dry");
            helper.onEachTick(left);
        }).thenExecuteAfter(2 * REST, () -> {
            BlockPos home = body[0].getPlot().getCenterBlock();
            heard.look(level, ear.get());
            helper.assertTrue(heard.fields().size() == 1 && heard.fields().getFirst().size() == cells.size() && home.distManhattan(heard.fields().getFirst().at(level, ear.get()).block()) < 40, "aboard there should be one field of " + cells.size());
            helper.onEachTick(() -> Optional.ofNullable(heard.look(level, ear.get())).ifPresent(dry::add));
            ship.forEach((at, state) -> {
                BlockPos there = home.offset(at);
                helper.assertTrue(level.getBlockState(there) == state, "aboard at " + at + " stands " + level.getBlockState(there) + ", not " + state);
                helper.assertFalse(level.getFluidTicks().hasScheduledTick(there, state.getFluidState().getType()), "it should rest aboard at " + at);
            });
            level.setBlock(home, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        }).thenWaitUntil(() -> {
            BlockPos home = body[0].getPlot().getCenterBlock();
            ship.forEach((at, state) -> helper.assertTrue(at.equals(BlockPos.ZERO) || level.getBlockState(home.offset(at)).getFluidState().isEmpty(), "aboard it should drain, also at " + at));
        }).thenExecuteAfter(2, () -> helper.assertTrue(dry.size() == 1, "aboard it ran dry once and was told " + dry.size() + " times")).thenSucceed();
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

    /** Side by side one fall shows one picture, from the edge it pours over down to the pool; falls that stand apart each show another. */
    @GameTest(template = "empty")
    public static void aBroadFallIsOnePictureUpToItsEdge(GameTestHelper helper) {
        BlockState falling = source().setValue(LiquidBlock.LEVEL, 8);
        clearAfter(helper, new BlockPos(0, 0, 0), new BlockPos(7, 6, 4));
        for (int x : new int[] {1, 2, 5}) {
            helper.setBlock(new BlockPos(x, 5, 1), source());   // the edge
            helper.setBlock(new BlockPos(x, 4, 1), falling);
            helper.setBlock(new BlockPos(x, 3, 1), falling);
        }
        for (int x : new int[] {1, 2}) {   // an edge right above a pool
            helper.setBlock(new BlockPos(x, 2, 3), source());
            helper.setBlock(new BlockPos(x, 1, 3), source());
        }
        int[] left = places(helper, 1, 1, 5, 4, 3), right = places(helper, 2, 1, 5, 4, 3), apart = places(helper, 5, 1, 5, 4, 3);
        helper.assertTrue(Arrays.equals(left, right), "a broad fall shows " + Arrays.toString(left) + " beside " + Arrays.toString(right));
        for (int[] fall : List.of(left, apart)) {
            helper.assertTrue(fall[1] == (fall[0] + 1) % 8 && fall[2] == (fall[0] + 2) % 8, "a fall does not run through: " + Arrays.toString(fall));
        }
        BlockPos one = helper.absolutePos(new BlockPos(5, 5, 1));
        helper.assertTrue(apart[0] == Math.floorMod(-one.getY() + 3 * one.getX() + 5 * one.getZ(), 8), "a single fall has no place of its own");
        helper.assertTrue(Arrays.equals(places(helper, 1, 3, 2), places(helper, 2, 3, 2)), "an edge right above a pool is broken");
        helper.succeed();
    }

    private static int[] places(GameTestHelper helper, int x, int z, int... heights) {
        return Arrays.stream(heights).map(y -> Math.floorMod(DeepLava.fallPlace(helper.getLevel(), helper.absolutePos(new BlockPos(x, y, z))), 8)).toArray();
    }

    private static double loud(GameTestHelper helper, LavaFields.Field field, Vec3 ear) {
        return field.at(helper.getLevel(), helper.absoluteVec(ear)).loud();
    }

    /** Whatever hangs together, over a corner too, sounds as one; softer behind glass, less with the distance, and not from within a wall. */
    @GameTest(template = "empty", batch = "deep_lava_sound")
    public static void aFieldSoundsAsOne(GameTestHelper helper) {
        BlockPos pool = new BlockPos(1, 60, 1), pipe = new BlockPos(9, 60, 2), buried = new BlockPos(5, 56, 12);
        clearAfter(helper, new BlockPos(-1, 54, -1), new BlockPos(11, 64, 14));
        BlockPos.betweenClosed(pool.offset(-1, -1, -1), pool.offset(3, 0, 3)).forEach(at -> helper.setBlock(at, Blocks.STONE));
        BlockPos.betweenClosed(pool, pool.offset(2, 0, 2)).forEach(at -> helper.setBlock(at, source()));
        helper.setBlock(pool.offset(3, 1, 3), source());   // over a corner
        for (int y = 0; y < 3; y++) {
            helper.setBlock(pipe.above(y), BuildingBlocks.HEAT_GLASS_PIPE.get().defaultBlockState().setValue(HeatGlassPipeBlock.FILLED, true));
        }
        BlockPos.betweenClosed(buried.offset(-1, -1, -1), buried.offset(1, 1, 1)).forEach(at -> helper.setBlock(at, Blocks.STONE));
        helper.setBlock(buried, source());
        LavaFields fields = new LavaFields();
        Vec3 ear = pool.offset(1, 2, 1).getCenter();
        helper.assertTrue(fields.look(helper.getLevel(), helper.absoluteVec(ear)) == null, "nothing has run dry");
        Map<Integer, LavaFields.Field> bySize = bySize(fields);
        helper.assertTrue(bySize.keySet().equals(Set.of(10, 3, 1)) && fields.fields().size() == 3, "a pool with its corner, a pipe and one block should be three fields, not of " + bySize.keySet());
        LavaFields.Field open = bySize.get(10);
        helper.assertTrue(!open.isLake() && Math.abs(loud(helper, open, ear) - (1 - 2.0 / LavaFields.HEARD)) < 0.01, "two blocks above the pool it is " + loud(helper, open, ear));
        helper.assertTrue(open.at(helper.getLevel(), helper.absoluteVec(ear)).from().distanceTo(helper.absoluteVec(pool.offset(1, 0, 1).getCenter())) < 0.6, "over the middle of a pool it should come from below");
        Vec3 beside = pipe.offset(0, 1, 2).getCenter();
        fields.look(helper.getLevel(), helper.absoluteVec(beside));
        Map<Integer, LavaFields.Field> again = bySize(fields);
        bySize.forEach((size, field) -> helper.assertTrue(again.get(size).id() == field.id(), "the field of " + size + " should stay the same one"));
        LavaFields.Field glass = again.get(3);
        helper.assertTrue(Math.abs(loud(helper, glass, beside) - LavaFields.BEHIND_GLASS * (1 - 2.0 / LavaFields.HEARD)) < 0.01, "two blocks beside the pipe it is " + loud(helper, glass, beside));
        helper.assertTrue(loud(helper, glass, pipe.getCenter().add(0, 0, LavaFields.HEARD + 1)) == 0, "too far to be heard");
        helper.assertTrue(loud(helper, again.get(1), buried.above(2).getCenter()) == 0, "one hears no lava within a wall");
        helper.setBlock(pool.offset(3, 1, 3), Blocks.AIR);
        BlockPos.betweenClosed(pool.offset(1, 0, 0), pool.offset(1, 0, 2)).forEach(at -> helper.setBlock(at, Blocks.STONE));
        helper.setBlock(pool, Blocks.STONE);
        fields.look(helper.getLevel(), helper.absoluteVec(ear));
        helper.assertTrue(fields.fields().stream().anyMatch(field -> field.id() == open.id() && field.size() == 3) && fields.fields().stream().map(LavaFields.Field::id).distinct().count() == 4, "of a pool that falls in two the larger part goes on as the pool");
        helper.succeed();
    }

    /** The lava a forge ship is built of sounds by the same rule: only what lies open counts, a stream that reaches it belongs to it, and a lake is heard from farther away. */
    @GameTest(template = "empty", batch = "deep_lava_lake")
    public static void aLakeIsHeardFromFarther(GameTestHelper helper) {
        BlockPos low = new BlockPos(1, 60, 1), high = low.offset(15, 2, 15);
        clearAfter(helper, low.offset(-1, -1, -1), high.offset(2, 3, 9));
        BlockPos.betweenClosed(low.offset(-1, -1, -1), high.offset(1, 0, 1)).forEach(at -> helper.setBlock(at, Blocks.STONE));
        BlockState lake = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "forge_lava")).defaultBlockState();
        BlockPos.betweenClosed(low, high).forEach(at -> helper.setBlock(at, lake));
        BlockPos set = high.offset(0, 1, 6);
        helper.setBlock(set, lake.setValue(ForgeLavaBlock.CRUST, ForgeLavaBlock.Crust.SET));
        LavaFields fields = new LavaFields();
        Vec3 over = low.offset(8, 4, 8).getCenter();
        do {
            fields.look(helper.getLevel(), helper.absoluteVec(over));
        } while (fields.isLooking());
        LavaFields.Field field = fields.fields().getFirst();
        helper.assertTrue(field.isLake(), "so much lava is a lake");
        helper.assertTrue(fields.fields().size() == 1 && field.size() == 256, "of three layers the uppermost 256 should count, not " + field.size() + ", and a set crust not at all");
        double far = loud(helper, field, over.add(0, 20, 0));
        helper.assertTrue(Math.abs(far - (1 - 22.0 / LavaFields.LAKE_HEARD)) < 0.02, "22 blocks above the lake it is " + far);
        helper.setBlock(high.above(), source());   // a stream comes in at the corner
        do {
            fields.look(helper.getLevel(), helper.absoluteVec(over));
        } while (fields.isLooking());
        helper.assertTrue(fields.fields().size() == 1 && fields.fields().getFirst().id() == field.id(), "lake and stream are one field");
        helper.succeed();
    }

    private static Map<Integer, LavaFields.Field> bySize(LavaFields fields) {
        Map<Integer, LavaFields.Field> out = new HashMap<>();
        fields.fields().forEach(field -> out.put(field.size(), field));
        return out;
    }

    /** One closed spring is told of once, also if the ways it fed are not equally long. Neither walking away nor ladling out a pool is that. */
    @GameTest(template = "empty", batch = "deep_lava_dry", timeoutTicks = 1600)
    public static void aFieldThatRunsDryIsToldOnce(GameTestHelper helper) {
        BlockPos spring = new BlockPos(8, 30, 1);
        List<BlockPos> cells = new ArrayList<>(way(spring, "e".repeat(14)));
        cells.addAll(way(spring.west(), "w".repeat(5)));
        cut(helper, cells);
        BlockPos pool = new BlockPos(1, 40, 1);
        clearAfter(helper, pool.offset(-1, -1, -1), pool.offset(6, 1, 1));
        BlockPos.betweenClosed(pool.offset(-1, -1, -1), pool.offset(6, 0, 1)).forEach(at -> helper.setBlock(at, Blocks.STONE));
        BlockPos.betweenClosed(pool, pool.east(5)).forEach(at -> helper.setBlock(at, source()));
        LavaFields fields = new LavaFields();
        Vec3 ear = helper.absoluteVec(spring.above(5).getCenter());
        List<LavaFields.Tone> dry = new ArrayList<>();
        Runnable look = () -> Optional.ofNullable(fields.look(helper.getLevel(), ear)).ifPresent(dry::add);
        Runnable empty = () -> cells.stream().skip(1).forEach(cell -> helper.assertTrue(helper.getBlockState(cell).isAir(), "it should drain at " + cell));
        helper.startSequence().thenWaitUntil(() -> cells.forEach(cell -> lava(helper, cell))).thenExecuteAfter(REST, () -> {
            look.run();
            helper.assertTrue(fields.fields().size() == 2, "a gutter and a pool, not " + fields.fields().size());
            helper.assertTrue(fields.look(helper.getLevel(), ear.add(0, 200, 0)) == null && fields.fields().isEmpty(), "from so far there should be none");
            look.run();
            BlockPos.betweenClosed(pool, pool.east(5)).forEach(at -> helper.setBlock(at, Blocks.AIR));
            look.run();
            helper.assertTrue(dry.isEmpty() && fields.fields().size() == 1, "nothing ran dry yet");
            helper.onEachTick(look);
            helper.setBlock(spring, Blocks.STONE);
        }).thenWaitUntil(empty).thenExecuteAfter(2 * REST, () -> {
            helper.assertTrue(dry.size() == 1 && dry.getFirst().loud() > 0, "it ran dry once and was told " + dry.size() + " times");
            helper.setBlock(spring, source());
        }).thenWaitUntil(() -> cells.forEach(cell -> lava(helper, cell))).thenExecuteAfter(REST, () -> helper.setBlock(spring, Blocks.STONE)).thenWaitUntil(empty)
            .thenExecuteAfter(REST, () -> helper.assertTrue(dry.size() == 2, "filled again it runs dry again, told " + dry.size() + " times")).thenSucceed();
    }

    /** No tick has to go through all of it. */
    @GameTest(template = "empty", batch = "deep_lava_bits")
    public static void aVeryLargeFieldIsLookedAtBitByBit(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos low = helper.absolutePos(new BlockPos(0, 60, 0)), high = low.offset(39, 9, 39);
        BlockPos.betweenClosed(low, high).forEach(at -> level.setBlock(at, source(), Block.UPDATE_CLIENTS));
        LavaFields fields = new LavaFields();
        Vec3 ear = low.offset(20, 12, 20).getCenter();
        int ticks = 0;
        for (int looks = 0; looks < 5; looks++) {
            List<Long> times = new ArrayList<>();
            do {
                long begin = System.nanoTime();
                fields.look(level, ear);
                times.add(System.nanoTime() - begin);
            } while (fields.isLooking());
            ticks = times.size();
            Neutron.LOGGER.info("deep lava, a look at {} blocks: {}", fields.fields().getFirst().size(), times.stream().map(ns -> String.format("%.2f", ns / 1e6)).toList());
        }
        BlockPos.betweenClosed(low, high).forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
        helper.assertTrue(fields.fields().size() == 1 && fields.fields().getFirst().size() == 16000 && ticks >= 8, "it took " + ticks + " ticks for " + fields.fields().size() + " fields");
        helper.succeed();
    }

    private static IFluidHandler tank(GameTestHelper helper, BlockPos at) {
        return helper.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, helper.absolutePos(at), null);
    }
}
