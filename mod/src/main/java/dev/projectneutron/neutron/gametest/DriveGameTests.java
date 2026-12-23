package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.whenOver;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.module.Machine;
import dev.projectneutron.neutron.module.MachineDrive;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.Machines;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WeightedPressurePlateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Matrix4f;

/** Two cogs of 14 and 9 teeth turn with the drive of their ship. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DriveGameTests {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "gametest_cogs");
    private static final String MACHINE = """
        {"foot": [0, 0, 0], "parts": [{"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
          {"name": "large", "parent": "base", "mesh": "base", "hinge": [0, 2, 0], "axis": [1, 0, 0], "turn": [-180, 180]},
          {"name": "small", "parent": "base", "mesh": "base", "hinge": [0, 2, 3], "axis": [1, 0, 0], "turn": [-180, 180]}],
         "geared": {"small": ["large", -1.555555555556]}}""";
    private static final String MOVES = """
        {"format": 1, "machine": "gametest_cogs", "rest": {"large": 0}, "sequences": {"turn": {"length": 648, "loop": true, "steps": [
          {"name": "turn", "start": 0, "length": 648, "moves": [{"joint": "large", "from": 0, "to": 3240, "start": 0, "length": 648, "curve": "even"}]}]},
          "slow": {"length": 720, "loop": true, "steps": [{"name": "slow", "start": 0, "length": 720, "moves": [{"joint": "large", "from": 0, "to": 3240, "start": 0, "length": 720, "curve": "even"}]}]}}}""";
    /** Places on a deck of three by three blocks. */
    private static final BlockPos CONTROL = new BlockPos(0, 1, 0), SIGNAL = new BlockPos(1, 1, 0), OTHER = new BlockPos(0, 1, 2), OTHER_SIGNAL = new BlockPos(0, 2, 2), FOOT = new BlockPos(2, 1, 2);
    private static final BlockState FULL = Blocks.REDSTONE_BLOCK.defaultBlockState(), HALF = Blocks.LIGHT_WEIGHTED_PRESSURE_PLATE.defaultBlockState().setValue(WeightedPressurePlateBlock.POWER, 7), NONE = Blocks.AIR.defaultBlockState();

    private DriveGameTests() {}

    private static BlockPos deck(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(0, 40, 0));
        whenOver(helper, () -> BlockPos.betweenClosed(at, at.offset(2, 2, 2)).forEach(p -> level.setBlockAndUpdate(p, NONE)));
        Machines.learn(ID, MACHINE, MOVES);
        MachineDrive.learn(ID, "{\"loop\": \"turn\"}");
        BlockPos.betweenClosed(at, at.offset(2, 0, 2)).forEach(p -> level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState()));
        level.setBlockAndUpdate(at.offset(CONTROL), NeutronBlocks.DRIVE_CONTROL.get().defaultBlockState());
        level.setBlockAndUpdate(at.offset(FOOT), NeutronBlocks.MACHINE_FOOT.get().defaultBlockState());
        CompoundTag tag = foot(level, at).saveWithoutMetadata(level.registryAccess());
        tag.putString("machine", ID.toString());
        foot(level, at).loadCustomOnly(tag, level.registryAccess());
        return at;
    }

    private static MachineFootEntity foot(ServerLevel level, BlockPos deck) {
        return (MachineFootEntity) level.getBlockEntity(deck.offset(FOOT));
    }

    /** How a wheel is turned, as everybody sees it: the way of a spoke. */
    private static float[] spoke(ServerLevel level, BlockPos deck, String wheel) {
        Machine machine = Machines.get(level, ID);
        Matrix4f place = foot(level, deck).placesAt(machine, level.getGameTime())[machine.part(wheel)];
        return new float[] {place.m11(), place.m12()};
    }

    private static void turns(GameTestHelper helper, BlockPos deck, double pace, String when) {
        MachineFootEntity foot = foot(helper.getLevel(), deck);
        helper.assertTrue(foot.clock().sequence().equals("turn") && Math.abs(foot.clock().pace() - pace) < 1e-9, when + " the pace must be " + pace + ", is " + foot.clock());
    }

    private static boolean same(float[] a, float[] b) {
        return Math.abs(a[0] - b[0]) < 1e-3 && Math.abs(a[1] - b[1]) < 1e-3;
    }

    @GameTest(template = "empty", batch = "drive_ship", timeoutTicks = 1200)
    public static void cogsTurnWithTheDriveOfTheirShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = deck(helper);
        BlockPos[] deck = new BlockPos[1];
        float[][] stood = new float[1][];
        helper.startSequence().thenExecuteAfter(2, () -> {
            ServerSubLevel ship = ModuleGameTests.launch(helper, dock);
            deck[0] = ship.getPlot().getCenterBlock();
            helper.assertTrue(foot(level, deck[0]) != null, "the machine must be aboard");
        }).thenExecuteAfter(20, () -> {
            helper.assertTrue(foot(level, deck[0]).clock().idle(), "without redstone nothing turns");
            level.setBlockAndUpdate(deck[0].offset(SIGNAL), FULL);
        }).thenExecuteAfter(30, () -> {
            double pace = foot(level, deck[0]).clock().pace();
            helper.assertTrue(pace > 0.3 && pace < 0.7, "after half the time it must be about half as fast: " + pace);
        }).thenExecuteAfter(40, () -> {
            turns(helper, deck[0], 1, "with all of the drive");
            level.setBlockAndUpdate(deck[0].offset(SIGNAL), HALF);
        }).thenExecuteAfter(45, () -> {
            turns(helper, deck[0], 0.5, "with half of it");
            level.setBlockAndUpdate(deck[0].offset(OTHER), NeutronBlocks.DRIVE_CONTROL.get().defaultBlockState());
            level.setBlockAndUpdate(deck[0].offset(OTHER_SIGNAL), FULL);
        }).thenExecuteAfter(70, () -> {
            turns(helper, deck[0], 1, "with a stronger control beside the first");
            level.setBlockAndUpdate(deck[0].offset(OTHER), NONE);
        }).thenExecuteAfter(3, () -> {
            turns(helper, deck[0], 0.5, "without the stronger one");
            level.setBlockAndUpdate(deck[0].offset(SIGNAL), NONE);
        }).thenExecuteAfter(40, () -> {
            turns(helper, deck[0], 0, "without redstone");
            stood[0] = spoke(level, deck[0], "large");
        }).thenExecuteAfter(20, () -> {
            helper.assertTrue(same(stood[0], spoke(level, deck[0], "large")), "it must stand where it stopped");
            level.setBlockAndUpdate(deck[0].offset(SIGNAL), FULL);
        }).thenExecuteAfter(1, () -> {
            float[] now = spoke(level, deck[0], "large");
            helper.assertTrue(now[0] * stood[0][0] + now[1] * stood[0][1] > 0.99, "it goes on from there and does not jump");
        }).thenExecuteAfter(65, () -> turns(helper, deck[0], 1, "again")).thenSucceed();
    }

    /** The machine is saved in motion, and once more the file changes under it. It ends up turning either way. */
    @GameTest(template = "empty", batch = "drive_kept", timeoutTicks = 1200)
    public static void cogsGoOnAfterALoadAndAfterAnotherFile(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = deck(helper);
        BlockPos[] deck = new BlockPos[1];
        helper.startSequence().thenExecuteAfter(2, () -> {
            deck[0] = ModuleGameTests.launch(helper, dock).getPlot().getCenterBlock();
            level.setBlockAndUpdate(deck[0].offset(SIGNAL), FULL);
        }).thenExecuteAfter(75, () -> {
            turns(helper, deck[0], 1, "with all of the drive");
            float[] before = spoke(level, deck[0], "small");
            for (BlockPos part : new BlockPos[] {CONTROL, FOOT}) {      // as if the world were loaded: new block entities with what was saved
                BlockPos at = deck[0].offset(part);
                BlockState state = level.getBlockState(at);
                CompoundTag saved = level.getBlockEntity(at).saveWithoutMetadata(level.registryAccess());
                level.removeBlockEntity(at);
                level.getBlockEntity(at).loadCustomOnly(saved, level.registryAccess());
                level.sendBlockUpdated(at, state, state, 2);
            }
            helper.assertTrue(same(before, spoke(level, deck[0], "small")), "it must stand where it was saved");
        }).thenExecuteAfter(3, () -> {
            turns(helper, deck[0], 1, "after loading");
            Machines.learn(ID, MACHINE, MOVES.replace("648", "1296"));
            MachineDrive.learn(ID, "{\"loop\": \"turn\"}");
        }).thenExecuteAfter(3, () -> helper.assertTrue(foot(level, deck[0]).clock().idle(), "with another file it first goes home"))
            .thenWaitUntil(() -> turns(helper, deck[0], 1, "with the new file")).thenExecute(() -> MachineDrive.learn(ID, "{\"loop\": \"slow\"}"))
            .thenExecuteAfter(3, () -> helper.assertTrue(!foot(level, deck[0]).clock().sequence().equals("turn"), "the old loop must be left when only the drive's file changes"))
            .thenWaitUntil(() -> helper.assertTrue(foot(level, deck[0]).clock().sequence().equals("slow") && foot(level, deck[0]).clock().pace() == 1, "the other loop must take over")).thenSucceed();
    }

    @GameTest(template = "empty", batch = "drive_land", timeoutTicks = 400)
    public static void onLandNothingIsDriven(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos deck = deck(helper);
        level.setBlockAndUpdate(deck.offset(SIGNAL), FULL);
        helper.startSequence().thenExecuteAfter(80, () -> helper.assertTrue(foot(level, deck).clock().idle(), "there is no ship here")).thenSucceed();
    }
}
