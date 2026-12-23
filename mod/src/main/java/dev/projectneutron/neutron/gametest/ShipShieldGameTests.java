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
import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.block.ShieldProjectorBlockEntity;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sim.ShieldBody;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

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

    private static ShieldProjectorBlockEntity projector(ServerLevel level, ServerSubLevel ship) {
        return (ShieldProjectorBlockEntity) level.getBlockEntity(ship.getPlot().getCenterBlock().above(3));
    }

    /** The one shield near the projector that is no ball, or null. */
    private static ShieldBody body(ServerLevel level, ServerSubLevel ship) {
        Vec3 there = SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(ship.getPlot().getCenterBlock().above(3)));
        ShieldBody[] found = new ShieldBody[1];
        NeutronSimManager.getInstance().shieldsNear(level, there, there, (id, body, seen) -> found[0] = body.isBall() ? found[0] : body);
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
            helper.assertTrue(before[0] != null && !before[0].isStone(), "it must be an oval, not " + before[0]);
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
            projector(level, ship[0]).setPeople(ShieldPeople.DWARF);
        }).thenExecuteAfter(3, () -> {
            ShieldBody stone = body(level, ship[0]);
            helper.assertTrue(stone.isStone(), "a dwarven one must be a stone, not " + stone);
            helper.assertTrue(holds(stone, ship[0].getPlot().getCenterBlock().offset(14, 0, 0), ship[0].getPlot().getCenterBlock().above(3)), "it must hold her as well");
        }).thenSucceed();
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
                    helper.assertTrue(holds(shut[0], block, there.offset(0, 1, -3)), "shut, all of her must be inside, also " + block.subtract(there) + ": " + shut[0]);
                }
            });
            power(level, there, true);
        }).thenWaitUntil(() -> at(helper, foot[0], 1, "open")).thenExecuteAfter(SEEN, () -> {
            ShieldBody open = body(level, ship[0]);
            helper.assertTrue(shut[0].equals(open), "open it must be the same: " + shut[0] + ", not " + open);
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
}
