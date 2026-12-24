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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WeightedPressurePlateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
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

    /** A ram goes to and fro with the drive, and somebody is between it and a wall, high in the air, where there is no place for them. It waits, and neither a wait nor another pace meanwhile costs it its place. */
    @GameTest(template = "empty", batch = "drive_waits", timeoutTicks = 800)
    public static void aDrivenMachineWaitsForSomebodyAndKeepsItsPlace(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = deck(helper);
        Machines.learn(ID, """
            {"foot": [0, 0, 0], "parts": [{"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
              {"name": "large", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [1, 0, 0], "slide": [0, 1]}],
             "boxes": [{"part": "large", "from": [-1, 12, -2], "to": [0, 15, 2]}, {"part": "base", "from": [1.2, 12, -2], "to": [2, 15, 2]}]}""", """
            {"format": 1, "machine": "gametest_cogs", "rest": {"large": 0}, "sequences": {"turn": {"length": 80, "loop": true, "steps": [
              {"name": "turn", "start": 0, "length": 80, "moves": [{"joint": "large", "from": 0, "to": 1, "start": 0, "length": 40, "curve": "even"},
                {"joint": "large", "from": 1, "to": 0, "start": 40, "length": 40, "curve": "even"}]}]}}}""");
        MachineDrive.learn(ID, "{\"loop\": \"turn\"}");
        BlockPos[] deck = new BlockPos[1];
        ArmorStand one = new ArmorStand(EntityType.ARMOR_STAND, level);
        double[] at = new double[2];
        MachineFootEntity[] foot = new MachineFootEntity[1];
        // The ship falls to the ground meanwhile, and nobody takes along who hangs in the air. So they are kept where they are aboard, before the ram.
        Runnable aboard = () -> one.setPos(MachineGameTests.world(foot[0], new Vec3(Math.max(0.6, slid(level, deck[0]) + 0.25), 12.5, 0)));
        BlockPos low = dock.offset(-5, 0, -5), high = dock.offset(9, 0, 9);     // a wide deck about the foot, or it would tip over when it lands
        whenOver(helper, () -> BlockPos.betweenClosed(low, high).forEach(p -> level.setBlockAndUpdate(p, NONE)));
        BlockPos.betweenClosed(low, high).forEach(p -> level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState()));
        helper.startSequence().thenExecuteAfter(2, () -> {
            deck[0] = ModuleGameTests.launch(helper, dock).getPlot().getCenterBlock();
        }).thenExecuteAfter(20, () -> {
            one.setNoGravity(true);
            one.setPos(MachineGameTests.world(foot(level, deck[0]), new Vec3(0.6, 12.5, 0)));
            level.addFreshEntity(one);
            foot[0] = foot(level, deck[0]);
            whenOver(helper, one::discard);
            level.setBlockAndUpdate(deck[0].offset(SIGNAL), FULL);
        }).thenExecuteFor(160, aboard).thenExecute(() -> {
            at[0] = slid(level, deck[0]);
            Vec3 up = MachineGameTests.world(foot[0], new Vec3(0, 1, 0)).subtract(MachineGameTests.world(foot[0], Vec3.ZERO));
            helper.assertTrue(up.y > 0.97, "the ship itself must lie upright, not with its deck facing " + up);
            helper.assertTrue(foot(level, deck[0]).waiting() && at[0] > 0.6 && at[0] < 0.8, "it must wait before them, not be at " + at[0] + "; they are at " + one.position() + ", the foot is at " + MachineGameTests.world(foot[0], Vec3.ZERO) + ", waits " + foot[0].waiting());
            turns(helper, deck[0], 1, "while it waits");
            level.setBlockAndUpdate(deck[0].offset(SIGNAL), HALF);
        }).thenExecuteFor(60, aboard).thenExecute(() -> {
            turns(helper, deck[0], 0.5, "while it waits, with half of the drive");
            helper.assertTrue(Math.abs(slid(level, deck[0]) - at[0]) < 1e-3, "it must stay at " + at[0] + ", not go to " + slid(level, deck[0]));
            one.discard();
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(!foot(level, deck[0]).waiting() && Math.abs(slid(level, deck[0]) - at[0]) < 0.05, "it goes on from " + at[0] + " and does not jump to " + slid(level, deck[0]));
        }).thenExecuteFor(200, () -> at[1] = Math.max(at[1], slid(level, deck[0]))).thenExecute(() -> {
            turns(helper, deck[0], 0.5, "afterwards");
            helper.assertTrue(at[1] > 0.95, "it must go all the way again, not only to " + at[1]);
        }).thenSucceed();
    }

    private static double slid(ServerLevel level, BlockPos deck) {
        Machine machine = Machines.get(level, ID);
        Matrix4f[] places = foot(level, deck).placesAt(machine, level.getGameTime());
        return places[machine.part("large")].m30() - places[0].m30();
    }

    @GameTest(template = "empty", batch = "drive_land", timeoutTicks = 400)
    public static void onLandNothingIsDriven(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos deck = deck(helper);
        level.setBlockAndUpdate(deck.offset(SIGNAL), FULL);
        helper.startSequence().thenExecuteAfter(80, () -> helper.assertTrue(foot(level, deck).clock().idle(), "there is no ship here")).thenSucceed();
    }
}
