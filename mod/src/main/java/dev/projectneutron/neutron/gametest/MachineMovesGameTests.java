package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.whenOver;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.module.Machine;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.MachineGuns;
import dev.projectneutron.neutron.module.Machines;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Matrix4f;

/** A machine on the ground runs a sequence, as the server ticks it. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MachineMovesGameTests {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "gametest_moves");
    private static final String MACHINE = """
        {"foot": [0, 0, 0], "parts": [
          {"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
          {"name": "lift", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [0, 1, 0], "slide": [0, 3]},
          {"name": "ram", "parent": "lift", "mesh": "base", "hinge": [0, 0, 0], "axis": [1, 0, 0], "slide": [0, 5]},
          {"name": "wheel", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [0, 1, 0], "turn": [-180, 180]}]}""";
    /** Up in 20 ticks, a wait for steam, then forward in 10 with a mark that changes the game. */
    private static final String MOVES = """
        {"format": 1, "machine": "gametest_moves", "rest": {"lift": 1, "ram": 0}, "sequences": {"load": {"length": 30, "steps": [
          {"name": "up", "start": 0, "length": 20, "moves": [{"joint": "lift", "from": 1, "to": 3, "start": 0, "length": 20, "curve": "ease"}]},
          {"name": "ram", "start": 20, "length": 10, "wait": "steam", "moves": [{"joint": "ram", "from": 0, "to": 5, "start": 0, "length": 10, "curve": "power 2"}],
           "marks": [{"name": "loaded", "at": 10, "node": "ram", "server": true}]}]}}}""";

    private MachineMovesGameTests() {}

    private static BlockPos place(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        whenOver(helper, () -> helper.getLevel().setBlockAndUpdate(at, Blocks.AIR.defaultBlockState()));
        Machines.learn(ID, MACHINE, MOVES);
        return at;
    }

    /** A new foot there, with what the change makes of its saved state. */
    private static MachineFootEntity foot(ServerLevel level, BlockPos at, Consumer<CompoundTag> change) {
        level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(at, NeutronBlocks.MACHINE_FOOT.get().defaultBlockState());
        MachineFootEntity foot = (MachineFootEntity) level.getBlockEntity(at);
        CompoundTag tag = foot.saveWithoutMetadata(level.registryAccess());
        tag.putString("machine", ID.toString());
        change.accept(tag);
        foot.loadCustomOnly(tag, level.registryAccess());
        return foot;
    }

    private static Machine machine(ServerLevel level) {
        return Machines.get(level, ID);
    }

    /** How high the lift stands and how far the ram, as everybody sees them. */
    private static void stands(GameTestHelper helper, MachineFootEntity foot, double lift, double ram, String when) {
        Machine machine = machine(helper.getLevel());
        Matrix4f[] places = foot.placesAt(machine, helper.getLevel().getGameTime());
        Matrix4f there = places[machine.part("ram")], base = places[machine.part("base")];
        double up = there.m31() - base.m31(), out = Math.hypot(there.m30() - base.m30(), there.m32() - base.m32());
        helper.assertTrue(Math.abs(up - lift) < 1e-3 && Math.abs(out - ram) < 1e-3, when + ": the ram is " + up + " up and " + out + " out, not " + lift + " and " + ram);
    }

    @GameTest(template = "empty", batch = "machine_moves", timeoutTicks = 200)
    public static void itRunsWaitsAndGivesItsJointsBack(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MachineFootEntity foot = foot(level, place(helper), tag -> {});
        helper.startSequence().thenExecuteAfter(2, () -> {
            stands(helper, foot, 1, 0, "before");
            helper.assertTrue(foot.start("load"), "it must start");
            stands(helper, foot, 1, 0, "at the start");
            helper.assertFalse(foot.start("load"), "it runs already");
            helper.assertFalse(foot.send(machine(level), "lift", 0, 1), "the sequence has the lift");
            helper.assertTrue(foot.send(machine(level), "wheel", 90, 9), "the wheel is free");
            helper.assertFalse(foot.release("steam"), "it does not wait yet");
        }).thenExecuteAfter(10, () -> stands(helper, foot, 2, 0, "halfway up")).thenExecuteAfter(30, () -> {
            stands(helper, foot, 3, 0, "at the wait");
            helper.assertTrue(foot.clock().fired() == 0 && foot.release("steam"), "it waits for steam");
        }).thenExecuteAfter(5, () -> stands(helper, foot, 3, 1.25, "ramming")).thenExecuteAfter(8, () -> {
            helper.assertTrue(foot.clock().idle(), "it is over");
            stands(helper, foot, 3, 5, "at the end");
            helper.assertTrue(foot.send(machine(level), "lift", 1, 1) && foot.send(machine(level), "ram", 0, 1), "its joints are free again");
        }).thenExecuteAfter(8, () -> {
            stands(helper, foot, 1, 0, "brought home");
            helper.assertTrue(foot.start("load") && foot.clock().run() == 2, "and it may begin anew");
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "machine_moves_saved", timeoutTicks = 200)
    public static void savedInTheMiddleItGoesOnFromThere(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        MachineFootEntity[] foot = {foot(level, at, tag -> {})};
        CompoundTag[] saved = new CompoundTag[1];
        helper.startSequence().thenExecuteAfter(2, () -> helper.assertTrue(foot[0].start("load"), "it must start")).thenExecuteAfter(10, () -> {
            stands(helper, foot[0], 2, 0, "halfway up");
            saved[0] = foot[0].saveWithoutMetadata(level.registryAccess());
            level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        }).thenExecuteAfter(40, () -> {
            foot[0] = foot(level, at, tag -> tag.merge(saved[0]));
            stands(helper, foot[0], 2, 0, "back again");
        }).thenExecuteAfter(12, () -> {
            stands(helper, foot[0], 3, 0, "at the wait");
            helper.assertTrue(foot[0].release("steam"), "it waits for steam");
            saved[0] = foot[0].saveWithoutMetadata(level.registryAccess());
            foot[0] = foot(level, at, tag -> tag.merge(saved[0]));
        }).thenExecuteAfter(13, () -> {
            helper.assertTrue(foot[0].clock().idle(), "it is over");
            stands(helper, foot[0], 3, 5, "at the end");
        }).thenSucceed();
    }

    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "gametest_gun");
    /** One gun that points to the east. */
    private static final String GUN_MACHINE = """
        {"foot": [0, 0, 0], "parts": [
          {"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
          {"name": "barrel", "parent": "base", "mesh": "base", "hinge": [0, 0.5, 0], "axis": [1, 0, 0], "slide": [-2, 0]}],
         "points": [{"name": "breech", "part": "barrel", "at": [0, 0.5, 0]}, {"name": "muzzle", "part": "barrel", "at": [3, 0.5, 0]}]}""";
    private static final String GUN_MOVES = """
        {"format": 1, "machine": "gametest_gun", "rest": {"barrel": 0}, "sequences": {
          "load": {"length": 6, "steps": [{"name": "in", "start": 0, "length": 6, "marks": [{"name": "shell in", "at": 5, "node": "barrel", "server": true}]}]},
          "fire": {"length": 12, "steps": [{"name": "off", "start": 0, "length": 12, "marks": [{"name": "shot", "at": 2, "node": "barrel", "server": true}],
            "moves": [{"joint": "barrel", "from": 0, "to": -2, "start": 2, "length": 2, "curve": "brake 2"}, {"joint": "barrel", "from": -2, "to": 0, "start": 4, "length": 8, "curve": "ease"}]}]}}}""";
    private static final String GUN_MARKS = """
        {"only": {"make": 1, "shell": 1, "breech": "breech", "muzzle": "muzzle", "loaded": "shell in", "fired": "shot"}}""";

    /** A mark loads the gun, the world keeps that, another mark fires a real round, and then the gun is empty. */
    @GameTest(template = "empty", batch = "machine_gun", timeoutTicks = 1200)
    public static void aMachineLoadsAndFiresItsGun(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(0, 60, 0));
        List<BlockPos> wall = List.of(at.east(12), at.east(13), at.east(14));
        whenOver(helper, () -> {
            wall.forEach(glass -> level.setBlockAndUpdate(glass, Blocks.AIR.defaultBlockState()));
            level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        });
        Machines.learn(GUN, GUN_MACHINE, GUN_MOVES);
        MachineGuns.learn(GUN, GUN_MARKS);
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> {
            wall.forEach(glass -> level.setBlockAndUpdate(glass, Blocks.GLASS.defaultBlockState()));
            foot[0] = foot(level, at, tag -> tag.putString("machine", GUN.toString()));
        }).thenExecuteAfter(2, () -> {
            helper.assertFalse(foot[0].start("fire"), "an empty gun must not fire");
            helper.assertTrue(foot[0].start("load"), "it must load: " + foot[0].hinders("load"));
        }).thenExecuteAfter(10, () -> {
            helper.assertTrue(foot[0].clock().idle() && foot[0].loaded().equals(Set.of("only")), "it must be loaded: " + foot[0].loaded());
            helper.assertFalse(foot[0].start("load"), "it is loaded already");
            CompoundTag saved = foot[0].saveWithoutMetadata(level.registryAccess());
            foot[0] = foot(level, at, tag -> tag.merge(saved));
            helper.assertTrue(foot[0].loaded().equals(Set.of("only")), "the world must keep the shell");
        }).thenExecuteAfter(2, () -> helper.assertTrue(foot[0].start("fire", ModuleGameTests.stand(helper, Vec3.atCenterOf(at.above(3)))), "it must fire: " + foot[0].hinders("fire"))).thenWaitUntil(() -> {
            helper.assertTrue(foot[0].loaded().isEmpty(), "the shell must fly");
            helper.assertTrue(level.getBlockState(wall.get(0)).isAir() && level.getBlockState(wall.get(1)).isAir(), "it must break two blocks of glass");
        }).thenExecuteAfter(15, () -> {
            helper.assertTrue(level.getBlockState(wall.get(2)).is(Blocks.GLASS), "the third must stop it");
            helper.assertTrue(foot[0].clock().idle() && !foot[0].start("fire") && foot[0].start("load"), "it is empty and can be loaded again");
        }).thenSucceed();
    }

    /** The gun is loaded and told to fire, and then something comes between that and the shot. The shell stays in the gun, and nothing in the world breaks. */
    private static void keepsItsShell(GameTestHelper helper, BiConsumer<MachineFootEntity, BlockPos> between, Function<BlockPos, MachineFootEntity> later) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(0, 60, 0)), glass = at.east(12);
        whenOver(helper, () -> List.of(at, glass).forEach(block -> level.setBlockAndUpdate(block, Blocks.AIR.defaultBlockState())));
        Machines.learn(GUN, GUN_MACHINE, GUN_MOVES);
        MachineGuns.learn(GUN, GUN_MARKS);
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> {
            level.setBlockAndUpdate(glass, Blocks.GLASS.defaultBlockState());
            foot[0] = foot(level, at, tag -> tag.putString("machine", GUN.toString()));
        }).thenExecuteAfter(2, () -> helper.assertTrue(foot[0].start("load"), "it must load: " + foot[0].hinders("load"))).thenExecuteAfter(10, () -> {
            between.accept(foot[0], at);
            foot[0] = later.apply(at);
            helper.assertTrue(foot[0].clock().sequence().equals("fire"), "it must be about to fire");
        }).thenExecuteAfter(25, () -> {
            helper.assertTrue(foot[0].clock().idle() && foot[0].loaded().equals(Set.of("only")), "the sequence is over and the shell still there: " + foot[0].loaded());
            boolean aground = foot[0] == level.getBlockEntity(at);
            helper.assertTrue(aground ? foot[0].hinders("fire") == null : "guns do not fire aboard a flying ship yet".equals(foot[0].hinders("fire")), "now only the ground counts: " + foot[0].hinders("fire"));
            helper.assertTrue(level.getBlockState(glass).is(Blocks.GLASS) && NeutronSimManager.getInstance().roundsInTheAir() == 0, "nothing may have flown");
        }).thenSucceed();
    }

    /** Aboard a ship the blocks lie millions of blocks from where one sees them. A round would start there. */
    @GameTest(template = "empty", batch = "machine_gun_aboard", timeoutTicks = 1200)
    public static void aGunThatComesAboardBeforeItsShotDoesNotFire(GameTestHelper helper) {
        ServerSubLevel[] ship = new ServerSubLevel[1];
        keepsItsShell(helper, (foot, at) -> {
            helper.assertTrue(foot.start("fire"), "on the ground it may");
            ship[0] = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(helper.getLevel(), at, List.of(at), new BoundingBox3i(at.getX(), at.getY(), at.getZ(), at.getX(), at.getY(), at.getZ())));
        }, at -> {
            MachineFootEntity aboard = (MachineFootEntity) helper.getLevel().getBlockEntity(ship[0].getPlot().getCenterBlock());
            return aboard;
        });
    }

    /** What a round may break is asked in the gunner's name, so without the gunner none flies. */
    @GameTest(template = "empty", batch = "machine_gun_left", timeoutTicks = 1200)
    public static void aShotWhoseGunnerHasGoneIsNotFired(GameTestHelper helper) {
        keepsItsShell(helper, (foot, at) -> {
            ArmorStand gunner = ModuleGameTests.stand(helper, Vec3.atCenterOf(at.above(3)));
            helper.assertTrue(foot.start("fire", gunner), "the gunner is here");
            gunner.discard();
        }, at -> (MachineFootEntity) helper.getLevel().getBlockEntity(at));
    }

    private static final ResourceLocation CRANE = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "gametest_crane");
}
