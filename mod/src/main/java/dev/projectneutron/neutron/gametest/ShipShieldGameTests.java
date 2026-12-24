package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.at;
import static dev.projectneutron.neutron.gametest.ModuleGameTests.launch;
import static dev.projectneutron.neutron.gametest.ModuleGameTests.power;
import static dev.projectneutron.neutron.gametest.ModuleGameTests.side;
import static dev.projectneutron.neutron.gametest.ModuleGameTests.wing;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlock;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.CombatBlocks;
import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.block.ShieldProjectorBlockEntity;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.sim.Launch;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sim.ShieldBody;
import dev.projectneutron.neutron.sim.ShieldSheets;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** The shield round a whole ship: its shape, and when that changes. What it does with a hit is tested in Rust, how it is fitted in {@code ShieldFitTest}. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipShieldGameTests {
    /** Until a change of the ship was seen twice. */
    private static final int SEEN = 45;

    private ShipShieldGameTests() {}

    /** A floor along x with a projector on its middle, which becomes a ship. */
    private static ServerSubLevel ship(GameTestHelper helper, BlockPos at, int half) {
        ServerLevel level = helper.getLevel();
        for (int x = -half; x <= half; x++) {
            level.setBlockAndUpdate(at.offset(x, 0, 0), Blocks.STONE.defaultBlockState());
        }
        ShieldGameTests.powered(level, at.above(2), NativeSimBridge.SHIELD_TYPE_BALANCED_HEX, 0.9f, 1);
        return launch(helper, at);
    }

    /** The one shield round the ship, or null if there is none or it is a ball. Its middle is seen from the projector that {@link #ship} made. */
    private static ShieldBody body(ServerLevel level, ServerSubLevel ship) {
        Vec3 there = SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(ship.getPlot().getCenterBlock().above(3)));
        ShieldBody[] found = new ShieldBody[1];
        NeutronSimManager.getInstance().shieldsNear(level, there, there, (id, body, seen) -> found[0] = body.isBall() ? found[0] : new ShieldBody(body.middle().subtract(seen[0]), body.half()));
        return found[0];
    }

    /** Whether a whole block of the ship is inside, seen from the projector. */
    private static boolean holds(ShieldBody body, BlockPos block, BlockPos projector) {
        for (int corner = 0; corner < 8; corner++) {
            Vec3 place = Vec3.atLowerCornerOf(block.subtract(projector)).add((corner & 1) - 0.5, (corner >> 1 & 1) - 0.5, (corner >> 2) - 0.5);
            if (!body.holds(place)) {
                return false;
            }
        }
        return true;
    }

    /** All columns of the ship: from where to where. */
    private static Map<Long, Set<Integer>> columns(ServerLevel level, ServerSubLevel ship) {
        Map<Long, Set<Integer>> columns = new HashMap<>();
        long id = SubLevelAdapter.anchorOf(level, ship.getPlot().getCenterBlock()).subLevelId();
        Ships.get().byId(level, id).eachColumn((x, z, low, high) -> {
            for (int y = low; y < high; y++) {
                columns.computeIfAbsent(BlockPos.asLong(x, 0, z), c -> new HashSet<>()).add(y);
            }
        });
        return columns;
    }

    @GameTest(template = "empty", batch = "ship_shield_body", timeoutTicks = 400)
    public static void aShieldGoesRoundAllOfAShipAndGrowsWithHer(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerSubLevel[] ship = new ServerSubLevel[1];
        ShieldBody[] before = new ShieldBody[1];
        helper.startSequence().thenExecute(() -> ship[0] = ship(helper, side(helper), 9)).thenExecuteAfter(3, () -> {
            BlockPos middle = ship[0].getPlot().getCenterBlock();
            before[0] = body(level, ship[0]);
            helper.assertTrue(before[0] != null, "it must be no ball, but there is " + before[0]);
            for (int x = -9; x <= 9; x++) {
                helper.assertTrue(holds(before[0], middle.offset(x, 0, 0), middle.above(3)), "the floor must be inside at " + x);
            }
            helper.assertTrue(Math.abs(before[0].middle().x) < 1.0e-6, "its middle must be hers, not at " + before[0].middle());
            for (int x = 10; x <= 14; x++) {
                level.setBlockAndUpdate(middle.offset(x, 0, 0), Blocks.STONE.defaultBlockState());
            }
        }).thenExecuteAfter(SEEN, () -> {
            BlockPos middle = ship[0].getPlot().getCenterBlock();
            ShieldBody longer = body(level, ship[0]);
            helper.assertTrue(holds(longer, middle.offset(14, 0, 0), middle.above(3)) && longer.half().x > before[0].half().x, "it must grow with her: " + before[0] + ", then " + longer);
            helper.assertTrue(Math.abs(longer.middle().x - 2.5) < 1.0e-6, "its middle must be hers again, not at " + longer.middle());
        }).thenSucceed();
    }

    /** Here one block moves to the bow within one section of 16 blocks, so their number stays the same. */
    @GameTest(template = "empty", batch = "ship_shield_moved_block", timeoutTicks = 400)
    public static void aBlockThatOnlyMovesCountsToo(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerSubLevel[] ship = new ServerSubLevel[1];
        ShieldBody[] before = new ShieldBody[1];
        BlockPos[] moved = new BlockPos[2];
        helper.startSequence().thenExecute(() -> ship[0] = ship(helper, side(helper), 3)).thenExecuteAfter(3, () -> {
            BlockPos middle = ship[0].getPlot().getCenterBlock();
            int way = SectionPos.sectionRelative(middle.getX()) < 8 ? 1 : -1; // away from the edge of the section
            moved[0] = middle.offset(way, 0, 0).above();
            moved[1] = middle.offset(7 * way, 0, 0);
            level.setBlockAndUpdate(moved[0], Blocks.STONE.defaultBlockState());
            for (int x = 4; x < 7; x++) {
                level.setBlockAndUpdate(middle.offset(x * way, 0, 0), Blocks.STONE.defaultBlockState());
            }
        }).thenExecuteAfter(SEEN, () -> {
            helper.assertTrue(SectionPos.asLong(moved[0]) == SectionPos.asLong(moved[1]), "both must be in one section");
            before[0] = body(level, ship[0]);
            level.setBlockAndUpdate(moved[0], Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(moved[1], Blocks.STONE.defaultBlockState());
        }).thenExecuteAfter(SEEN, () -> {
            ShieldBody after = body(level, ship[0]);
            helper.assertTrue(after.half().x > before[0].half().x + 0.3 && holds(after, moved[1], ship[0].getPlot().getCenterBlock().above(3)), "it must grow: " + before[0] + ", then " + after);
        }).thenSucceed();
    }

    /** A second projector that gets its crystal later goes round the whole ship at once, and who builds on and on does not wait for ever. */
    @GameTest(template = "empty", batch = "ship_shield_second", timeoutTicks = 600)
    public static void whatComesLaterGoesRoundTheShipToo(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerSubLevel[] ship = new ServerSubLevel[1];
        ShieldBody[] before = new ShieldBody[1];
        GameTestSequence steps = helper.startSequence().thenExecute(() -> {
            BlockPos at = side(helper);
            level.setBlockAndUpdate(at.offset(9, 1, 0), CombatBlocks.SHIELD_PROJECTOR.get().defaultBlockState());
            ship[0] = ship(helper, at, 9);
        }).thenExecuteAfter(SEEN, () -> {
            BlockPos middle = ship[0].getPlot().getCenterBlock();
            ShieldProjectorBlockEntity second = (ShieldProjectorBlockEntity) level.getBlockEntity(middle.offset(9, 1, 0));
            before[0] = body(level, ship[0]);
            CompoundTag charged = new CompoundTag(); // an empty one would be no shield
            charged.putFloat("shield_strength", 0.9f);
            second.loadCustomOnly(charged, level.registryAccess());
            second.setShieldType(NativeSimBridge.SHIELD_TYPE_BALANCED_HEX);
            level.removeBlock(middle.above(3), false); // the first is gone
        }).thenExecuteAfter(2, () -> {
            ShieldBody after = body(level, ship[0]);
            helper.assertTrue(after != null && after.half().distanceTo(before[0].half()) < 1.0 && after.middle().distanceTo(before[0].middle()) < 1.0, "the second must go round her: " + before[0] + ", then " + after);
        });
        for (int i = 0; i < 26; i++) { // something else at every look
            Vec3i next = i < 5 ? new Vec3i(10 + i, 0, 0) : new Vec3i(i - 14, 0, 1);
            steps.thenExecuteAfter(10, () -> level.setBlockAndUpdate(ship[0].getPlot().getCenterBlock().offset(next), Blocks.STONE.defaultBlockState()));
        }
        steps.thenExecute(() -> {
            ShieldBody longer = body(level, ship[0]);
            helper.assertTrue(longer.half().x > before[0].half().x + 2.0, "it must grow while she is built on: " + before[0] + ", then " + longer);
        }).thenSucceed();
    }

    /** What is left of her has a shield of its own size, not of the whole. */
    @GameTest(template = "empty", batch = "ship_shield_bow", timeoutTicks = 400)
    public static void aShipThatLosesHerBowHasASmallerShield(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerSubLevel[] ship = new ServerSubLevel[1];
        ShieldBody[] before = new ShieldBody[1];
        BlockPos[] middle = new BlockPos[1];
        helper.startSequence().thenExecute(() -> ship[0] = ship(helper, side(helper), 9)).thenExecuteAfter(SEEN, () -> {
            middle[0] = ship[0].getPlot().getCenterBlock();
            before[0] = body(level, ship[0]);
            for (int x = 9; x >= 4; x--) {
                level.removeBlock(middle[0].offset(x, 0, 0), false);
            }
        }).thenExecuteAfter(SEEN, () -> {
            ShieldBody after = body(level, ship[0]);
            for (int x = -9; x <= 3; x++) {
                helper.assertTrue(holds(after, middle[0].offset(x, 0, 0), middle[0].above(3)), "what is left must be inside, also at " + x);
            }
            // Her floor now ends at 3, but the hull beside it goes on to 4: from -9 to 4 the middle is at -2.5.
            helper.assertTrue(Math.abs(after.middle().x + 2.5) < 1.0e-6 && after.half().x < before[0].half().x, "it must fit what is left: " + before[0] + ", then " + after);
        }).thenSucceed();
    }

    /** Two projectors make one body, so an explosion costs only one of them. When that one is broken the other holds. */
    @GameTest(template = "empty", batch = "ship_shield_blast", timeoutTicks = 200)
    public static void anExplosionIsPaidOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerSubLevel[] ship = new ServerSubLevel[1];
        helper.startSequence().thenExecute(() -> {
            BlockPos at = side(helper);
            ShieldGameTests.powered(level, at.offset(4, 1, 0), NativeSimBridge.SHIELD_TYPE_BALANCED_HEX, 0.9f, 1);
            ship[0] = ship(helper, at, 9);
        }).thenExecuteAfter(4, () -> {
            BlockPos middle = ship[0].getPlot().getCenterBlock();
            ShieldProjectorBlockEntity[] both = {(ShieldProjectorBlockEntity) level.getBlockEntity(middle.above(3)), (ShieldProjectorBlockEntity) level.getBlockEntity(middle.offset(4, 2, 0))};
            ShieldBody body = body(level, ship[0]);
            Vec3 blast = SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(middle.above(3)).add(body.middle()).add(0.0, 0.0, body.half().z + 1.0));
            float[] before = {both[0].strength(), both[1].strength()};
            helper.assertTrue(bodies(level, ship[0]).size() == 1 && before[0] > 0.8f && before[1] > 0.8f, "both must stand and be one body: " + before[0] + " and " + before[1]);
            level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
            float first = before[0] - both[0].strength(), second = before[1] - both[1].strength();
            helper.assertTrue(Math.max(first, second) > 0.05f && Math.min(first, second) == 0.0f, "one must pay and the other not: " + first + " and " + second);
            int payer = first > second ? 0 : 1;
            float left = both[payer].strength();
            both[payer].setShieldType(NativeSimBridge.SHIELD_TYPE_BALANCED_HEX); // something about it still waits to be told
            level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
            helper.assertTrue(both[payer].strength() < left && both[1 - payer].strength() == before[1 - payer], "the same must pay again, and alone");
            for (int i = 0; i < 20 && !both[payer].isBroken(); i++) {
                level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
            }
            helper.assertTrue(both[payer].isBroken() && both[1 - payer].strength() == before[1 - payer], "the other must be untouched until the first is broken");
            level.explode(null, blast.x, blast.y, blast.z, 4.0f, Level.ExplosionInteraction.TNT);
            helper.assertTrue(both[1 - payer].strength() < before[1 - payer], "then it must hold");
        }).thenSucceed();
    }

    /** What a shot is told of near the ship. */
    private static List<ShieldBody> bodies(ServerLevel level, ServerSubLevel ship) {
        Vec3 there = SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(ship.getPlot().getCenterBlock().above(3)));
        List<ShieldBody> found = new ArrayList<>();
        NeutronSimManager.getInstance().shieldsNear(level, there, there, (id, body, seen) -> found.add(body));
        return found;
    }

    /** A wing may reach out through the shield when it opens. The shield stays as it is. */
    @GameTest(template = "empty", batch = "ship_shield_wing", timeoutTicks = 900)
    public static void theShieldOfAShipDoesNotMoveWithHerWings(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = side(helper);
        ModuleFootEntity docked = wing(helper, at, 8);
        ModuleFootEntity[] foot = new ModuleFootEntity[1];
        ServerSubLevel[] ship = new ServerSubLevel[1];
        ShieldBody[] shut = new ShieldBody[1];
        helper.startSequence().thenWaitUntil(() -> at(helper, docked, 0, "grown")).thenExecute(() -> {
            level.setBlockAndUpdate(at.offset(3, 0, 1), Blocks.STONE.defaultBlockState()); // where the redstone will be
            level.setBlockAndUpdate(at.offset(0, 0, -4), Blocks.STONE.defaultBlockState());
            ShieldGameTests.powered(level, at.offset(0, 0, -3), NativeSimBridge.SHIELD_TYPE_BALANCED_HEX, 0.9f, 1);
            ship[0] = launch(helper, at);
            foot[0] = (ModuleFootEntity) level.getBlockEntity(ship[0].getPlot().getCenterBlock());
        }).thenExecuteAfter(SEEN, () -> {
            shut[0] = body(level, ship[0]);
            BlockPos there = foot[0].getBlockPos();
            helper.assertTrue(shut[0] != null, "there must be a shield");
            BlockPos.betweenClosed(there.offset(-12, -12, -12), there.offset(12, 12, 12)).forEach(block -> {
                if (!level.getBlockState(block).isAir()) {
                    helper.assertTrue(holds(shut[0], block, there.above(3)), "shut, all of her must be inside, also " + block.subtract(there) + ": " + shut[0]);
                }
            });
            power(level, there, true);
        }).thenWaitUntil(() -> at(helper, foot[0], 1, "open")).thenExecuteAfter(SEEN, () -> {
            ShieldBody open = body(level, ship[0]);
            // She falls, and in the world her places lose their last digits.
            helper.assertTrue(shut[0].middle().distanceTo(open.middle()) + shut[0].half().distanceTo(open.half()) < 1.0e-6, "open it must be the same: " + shut[0] + ", not " + open);
        }).thenSucceed();
    }

    /** What a bearing turns is no block of the level any more. It counts where it stood. */
    @GameTest(template = "empty", batch = "ship_shield_machine", timeoutTicks = 200)
    public static void whatAMachineMovesCountsWhereItRests(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerSubLevel[] ship = new ServerSubLevel[1];
        helper.startSequence().thenExecute(() -> {
            BlockPos at = side(helper);
            level.setBlockAndUpdate(at.offset(5, 0, 0), AllBlocks.MECHANICAL_BEARING.getDefaultState().setValue(MechanicalBearingBlock.FACING, Direction.EAST));
            level.setBlockAndUpdate(at.offset(6, 0, 0), Blocks.OAK_PLANKS.defaultBlockState());
            ship[0] = ship(helper, at, 4);
        }).thenExecuteAfter(3, () -> {
            BlockPos middle = ship[0].getPlot().getCenterBlock();
            Map<Long, Set<Integer>> before = columns(level, ship[0]);
            helper.assertTrue(before.containsKey(BlockPos.asLong(middle.getX() + 6, 0, middle.getZ())), "the plank must be aboard");
            MechanicalBearingBlockEntity bearing = (MechanicalBearingBlockEntity) level.getBlockEntity(middle.offset(5, 0, 0));
            bearing.assemble();
            helper.assertTrue(level.getBlockState(middle.offset(6, 0, 0)).isAir(), "the bearing must take it");
            helper.assertTrue(before.equals(columns(level, ship[0])), "her size must stay the same");
            bearing.disassemble();
        }).thenSucceed();
    }

    /** A ship 91 blocks long. */
    @GameTest(template = "empty", batch = "ship_shield_sheets", timeoutTicks = 400)
    public static void aLongDwarvenShipIsGuardedBySheetsWithGaps(GameTestHelper helper) {
        List<BlockPos> floor = new ArrayList<>();
        for (int x = -45; x <= 45; x++) {
            floor.add(new BlockPos(x, 0, 0));
        }
        guarded(helper, floor);
    }

    /** What a player may build first: a raft of nine by five with a wall and a mast on one side only. */
    @GameTest(template = "empty", batch = "ship_shield_sheets_small", timeoutTicks = 400)
    public static void aSmallCrookedShipIsGuardedByTheSameBody(GameTestHelper helper) {
        List<BlockPos> raft = new ArrayList<>();
        BlockPos.betweenClosed(-4, 0, -2, 4, 0, 2).forEach(at -> raft.add(at.immutable()));
        BlockPos.betweenClosed(-4, 1, -2, -4, 2, 1).forEach(at -> raft.add(at.immutable()));
        BlockPos.betweenClosed(3, 1, -2, 3, 6, -2).forEach(at -> raft.add(at.immutable()));
        guarded(helper, raft);
    }

    /**
     * Puts a dwarven projector on a ship of these blocks. Sheets of light stand round all of her with gaps between them, but the gaps are
     * only for the eye: an arrow and a round of the 100 mm gun that come right at one are stopped as anywhere else.
     */
    private static void guarded(GameTestHelper helper, List<BlockPos> blocks) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 60, 0));
        ServerSubLevel[] ship = new ServerSubLevel[1];
        float[] before = new float[1];
        Vec3[] gap = new Vec3[1];
        ShieldBody[] body = new ShieldBody[1];
        int[] shown = new int[1];
        double[] near = new double[1];
        List<Entity> arrows = new ArrayList<>();
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(level);
        player.setNoGravity(true);
        player.setPos(Vec3.atCenterOf(dock.above(20)));
        SubLevelGameTests.ClientReplay client = new SubLevelGameTests.ClientReplay(helper, player);
        Consumer<String> atTheGap = what -> {
            client.replay();
            List<NeutronShieldsPayload.Hit> hits = client.hits.stream().filter(hit -> hit.id() == shown[0]).toList();
            helper.assertTrue(hits.size() == 1, "players must be told of one hit of " + what + ", not of " + hits);
            Vec3 at = body[0].towards(new Vec3(hits.getFirst().x(), hits.getFirst().y(), hits.getFirst().z()));
            helper.assertTrue(Math.abs(at.x - firstGap(body[0])) < 1.0 && at.z > 0.0, what + " must be stopped right at the gap, " + firstGap(body[0]) + " along her side, not at " + at);
            client.hits.clear();
        };
        ShieldGameTests.ticking(helper, dock, 64).thenExecute(() -> {
            Set<BlockPos> all = new LinkedHashSet<>(List.of(dock, dock.above(), dock.above(2)));
            for (BlockPos block : blocks) {
                level.setBlock(dock.offset(block), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
                all.add(dock.offset(block));
            }
            ShieldGameTests.powered(level, dock.above(), NativeSimBridge.SHIELD_TYPE_BALANCED_HEX, 0.9f, 1);
            CompoundTag dwarven = new CompoundTag();
            dwarven.putInt("shield_type", NativeSimBridge.SHIELD_TYPE_BALANCED_HEX);
            dwarven.putFloat("shield_strength", 0.9f);
            dwarven.putString("shield_people", ShieldPeople.DWARF.getSerializedName());
            ShieldGameTests.projector(level, dock.above(2), dwarven);
            BoundingBox3i box = new BoundingBox3i(dock.getX() - 45, dock.getY(), dock.getZ() - 2, dock.getX() + 45, dock.getY() + 6, dock.getZ() + 2);
            ship[0] = SubLevelAssemblyHelper.assembleBlocks(level, dock, all, box);
        }).thenExecuteAfter(8, () -> {
            client.replay();
            NeutronShieldsPayload.Dome dome = client.domes.stream().filter(d -> d.subLevelId() == SubLevelAdapter.anchorOf(level, ship[0].getPlot().getCenterBlock()).subLevelId()).findFirst().orElseThrow(() -> new GameTestAssertException("players must see the dwarven shield"));
            body[0] = dome.body();
            shown[0] = dome.id();
            helper.assertTrue(dome.people() == ShieldPeople.DWARF, "her maker must be told");
            helper.assertTrue(body[0].sheets() != null && body[0].sheets().all().size() == ShieldSheets.COUNT, "players must be told of sheets, not of " + body[0]);
            Vec3 toMiddle = body[0].middle().add(0.0, 2.0, 0.0); // from the block at the dock
            for (BlockPos block : blocks) {
                helper.assertTrue(body[0].holds(body[0].middle().add(Vec3.atLowerCornerOf(block).subtract(toMiddle))), "all of her must be inside, also " + block + ": " + body[0]);
            }
            gap[0] = toMiddle.add(firstGap(body[0]), 0.0, 0.0);
            near[0] = body[0].half().z + 4.0;
            before[0] = strength(level, ship[0]);
            arrows.add(shootAt(level, ship[0], gap[0], near[0]));
        }).thenWaitUntil(() -> helper.assertTrue(!arrows.isEmpty() && arrows.getFirst().isRemoved() && strength(level, ship[0]) < before[0] - 0.02f, "the arrow must be stopped at the gap that one sees")).thenExecuteAfter(2, () -> {
            atTheGap.accept("the arrow");
            before[0] = strength(level, ship[0]);
            // She falls, so it aims at where she will be: both fall the same way from now on. 100 mm fly 6.8 blocks in a tick, from the next one on.
            Vec3 place = Vec3.atCenterOf(BlockPos.ZERO).add(gap[0]);
            SubLevelAdapter.Motion motion = SubLevelAdapter.motionOf(level, SubLevelAdapter.anchorOf(level, ship[0].getPlot().getCenterBlock()).subLevelId());
            Vec3 inATick = motion.worldAt(place, 1.0).subtract(motion.worldAt(place, 0.0));
            Vec3 muzzle = SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(ship[0].getPlot().getCenterBlock()).add(gap[0])).add(inATick.scale(1.0 + 75.0 / 6.8)).add(0.0, 0.0, 75.0);
            manager.launch(new Launch(level, muzzle, new Vec3(0.0, 0.0, -1.0), 1, 1, at -> false, null, () -> true, result -> {}));
        }).thenWaitUntil(() -> helper.assertTrue(manager.roundsInTheAir() == 0 && strength(level, ship[0]) < before[0] - 0.05f, "the round must be stopped at the gap that one sees, but there is " + strength(level, ship[0]) + " left of " + before[0])).thenExecuteAfter(2, () -> {
            atTheGap.accept("the round");
            level.getServer().getPlayerList().remove(player);
            arrows.forEach(Entity::discard);
            SubLevelContainer.getContainer(level).removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "ship_shield_blast_dwarf", timeoutTicks = 800)
    public static void nothingReachesBehindADwarvenShield(GameTestHelper helper) {
        nothingReachesBehind(helper, ShieldPeople.DWARF);
    }

    @GameTest(template = "empty", batch = "ship_shield_blast_human", timeoutTicks = 800)
    public static void nothingReachesBehindAHumanShield(GameTestHelper helper) {
        nothingReachesBehind(helper, ShieldPeople.HUMAN);
    }

    @GameTest(template = "empty", batch = "ship_shield_blast_fae", timeoutTicks = 800)
    public static void nothingReachesBehindAFaeShield(GameTestHelper helper) {
        nothingReachesBehind(helper, ShieldPeople.FAE);
    }

    /**
     * Great shells burst on bedrock right outside the shield of a ship that lies on a platform. Glass stands round each, outside and inside.
     * Whoever made the shield, only the glass outside breaks, from near and far, also where a dwarven one shows a gap.
     */
    private static void nothingReachesBehind(GameTestHelper helper, ShieldPeople people) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> platform = BlockPos.betweenClosedStream(dock.offset(-46, -1, -1), dock.offset(46, -1, 1)).map(BlockPos::immutable).toList();
        ServerSubLevel[] ship = new ServerSubLevel[1];
        GameTestSequence steps = ShieldGameTests.ticking(helper, dock, 64).thenExecute(() -> {
            platform.forEach(at -> level.setBlock(at, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS));
            Set<BlockPos> all = new LinkedHashSet<>(List.of(dock.above(), dock.above(2)));
            for (int x = -45; x <= 45; x++) {
                level.setBlock(dock.east(x), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
                all.add(dock.east(x));
            }
            ShieldGameTests.powered(level, dock.above(), NativeSimBridge.SHIELD_TYPE_BALANCED_HEX, 0.9f, 1);
            CompoundTag projector = new CompoundTag();
            projector.putInt("shield_type", NativeSimBridge.SHIELD_TYPE_BALANCED_HEX);
            projector.putFloat("shield_strength", 0.9f);
            projector.putString("shield_people", people.getSerializedName());
            ShieldGameTests.projector(level, dock.above(2), projector);
            ship[0] = SubLevelAssemblyHelper.assembleBlocks(level, dock, all, new BoundingBox3i(dock.getX() - 45, dock.getY(), dock.getZ() - 2, dock.getX() + 45, dock.getY() + 6, dock.getZ() + 2));
        }).thenIdle(30);
        record Blow(String what, double beside, double from) {}
        for (Blow blow : List.of(new Blow("before a gap", 0.0, 6.0), new Blow("before a sheet", -6.0, 6.0), new Blow("before a gap, from far", 0.0, 45.0))) {
            List<BlockPos> glass = new ArrayList<>();
            BlockPos[] bedrock = new BlockPos[1];
            Vec3[] middle = new Vec3[1];
            ShieldBody[] body = new ShieldBody[1];
            float[] before = new float[1];
            steps.thenExecute(() -> {
                long id = SubLevelAdapter.anchorOf(level, ship[0].getPlot().getCenterBlock()).subLevelId();
                body[0] = manager.shieldDomes(level.dimension(), other -> other == id).getFirst().body();
                // She lies along the axes of the world, so places are only moved.
                middle[0] = SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(ship[0].getPlot().getCenterBlock().above(2)).add(body[0].middle()));
                helper.assertTrue((body[0].sheets() != null) == (people == ShieldPeople.DWARF), "it must be the body of its people, not " + body[0]);
                double x = (body[0].sheets() == null ? 10.0 : firstGap(body[0])) + blow.beside;
                Vec3 at = middle[0].add(x, 0.0, 0.0);
                double side = 0.0;
                while (body[0].holds(body[0].middle().add(x, 0.0, side))) {
                    side += 0.05;
                }
                bedrock[0] = BlockPos.containing(at.x, at.y, Math.ceil(middle[0].z + side + 0.1) + 0.5);
                BlockPos.betweenClosedStream(bedrock[0].offset(-4, -4, -4), bedrock[0].offset(4, 4, 0)).map(BlockPos::immutable).filter(b -> !b.equals(bedrock[0])).forEach(glass::add);
                glass.forEach(b -> level.setBlock(b, Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS));
                level.setBlock(bedrock[0], Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                before[0] = strength(level, ship[0]);
                manager.launch(new Launch(level, new Vec3(at.x, at.y, bedrock[0].getZ() + 1.0 + blow.from), new Vec3(0.0, 0.0, -1.0), 2, 1, b -> false, null, () -> true, result -> {}));
            }).thenExecuteAfter(1, () -> helper.assertTrue(manager.roundsInTheAir() == 1, "it must fly")).thenWaitUntil(() -> {
                helper.assertTrue(manager.roundsInTheAir() == 0 && !manager.isBreakingBlocks(), "it must have burst");
            }).thenExecuteAfter(1, () -> {
                List<BlockPos> gone = glass.stream().filter(b -> level.getBlockState(b).isAir()).toList();
                List<BlockPos> inside = gone.stream().filter(b -> body[0].holds(body[0].middle().add(Vec3.atCenterOf(b)).subtract(middle[0]))).toList();
                Neutron.LOGGER.info("a great shell {} of a {} shield: {} blocks gone, {} of them inside, the shield has {} of {}", blow.what, people, gone.size(), inside.size(), strength(level, ship[0]), before[0]);
                glass.forEach(b -> level.setBlock(b, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
                level.setBlock(bedrock[0], Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                helper.assertTrue(gone.size() > inside.size() + 5, blow.what + ": outside there must be a hole, but only " + gone + " went");
                helper.assertTrue(inside.isEmpty(), blow.what + ": inside went " + inside);
                helper.assertTrue(glass.stream().anyMatch(b -> body[0].holds(body[0].middle().add(Vec3.atCenterOf(b)).subtract(middle[0]))), "there must be glass inside");
                helper.assertTrue(strength(level, ship[0]) > before[0] - 0.02f, blow.what + ": that is no hit on the shield, but it has " + strength(level, ship[0]) + " of " + before[0]);
                // And one of Minecraft's own at the same place, which costs the shield something. It is small, as three of them must not break it.
                glass.forEach(b -> level.setBlock(b, Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS));
                Vec3 at = Vec3.atCenterOf(bedrock[0]).add(0.0, 0.0, 0.6);
                level.explode(null, at.x, at.y, at.z, 3.0f, Level.ExplosionInteraction.BLOCK);
                List<BlockPos> open = glass.stream().filter(b -> level.getBlockState(b).isAir()).toList();
                glass.forEach(b -> level.setBlock(b, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
                helper.assertTrue(open.size() > 5 && open.stream().noneMatch(b -> body[0].holds(body[0].middle().add(Vec3.atCenterOf(b)).subtract(middle[0]))), blow.what + ": an explosion must break the glass outside only, but took " + open);
                helper.assertTrue(strength(level, ship[0]) < before[0] - 0.005f, blow.what + ": the shield must pay for an explosion, but has " + strength(level, ship[0]) + " of " + before[0]);
            });
        }
        steps.thenExecute(() -> {
            platform.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            SubLevelContainer.getContainer(level).removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
        }).thenSucceed();
    }

    /** How far along the ship from the middle of the shield one looks from her side right into the middle of the first gap between two sheets. */
    private static double firstGap(ShieldBody body) {
        ShieldSheets sheets = body.sheets();
        double from = -1.0;
        for (double x = 0.0; x < body.half().x; x += 0.02) {
            Vec3 place = body.towards(new Vec3(x, 0.0, body.half().z));
            ShieldSheets.Sheet sheet = sheets.all().get(sheets.facing(place));
            Vec3 on = place.subtract(sheet.middle());
            boolean open = Arrays.stream(sheet.edges()).anyMatch(edge -> on.dot(sheet.right()) * edge[0] + on.dot(sheet.up()) * edge[1] > edge[2]);
            if (open && from < 0.0) {
                from = place.x;
            } else if (!open && from >= 0.0) {
                return (from + place.x) / 2.0;
            }
        }
        throw new GameTestAssertException("there must be a gap along her side");
    }

    private static float strength(ServerLevel level, ServerSubLevel ship) {
        return ((ShieldProjectorBlockEntity) level.getBlockEntity(ship.getPlot().getCenterBlock().above(2))).strength();
    }

    /** Flies straight at the side of the ship, at this place from the middle of the block at the dock. She falls, so it falls with her, and it starts close by. */
    private static Entity shootAt(ServerLevel level, ServerSubLevel ship, Vec3 place, double near) {
        Vec3 at = SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(ship.getPlot().getCenterBlock()).add(place)).add(0.0, 0.0, near);
        Vec3 local = Vec3.atCenterOf(BlockPos.ZERO).add(place);
        SubLevelAdapter.Motion motion = SubLevelAdapter.motionOf(level, SubLevelAdapter.anchorOf(level, ship.getPlot().getCenterBlock()).subLevelId());
        Vec3 with = motion.worldAt(local, 1.0).subtract(motion.worldAt(local, 0.0));
        Arrow arrow = new Arrow(level, at.x, at.y, at.z, new ItemStack(Items.ARROW), null);
        arrow.setNoGravity(true);
        arrow.setDeltaMovement(with.add(0.0, 0.0, -2.5));
        level.addFreshEntity(arrow);
        return arrow;
    }
}
