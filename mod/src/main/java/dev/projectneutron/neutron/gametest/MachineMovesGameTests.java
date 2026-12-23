package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.whenOver;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.module.Machine;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.Machines;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Matrix4f;

/** A machine on the ground runs a sequence, as the server ticks it. */
@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MachineMovesGameTests {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "gametest_moves");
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
}
