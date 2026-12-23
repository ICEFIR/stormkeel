package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.whenOver;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.module.Machine;
import dev.projectneutron.neutron.module.MachineFeet;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.Machines;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** People at a machine on the ground, as the server moves them. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MachineGameTests {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "gametest");
    /** A bar of 6 x 1 x 2 that turns a block above the floor, and beside it a press that comes down from 4 blocks to 1. */
    private static final String JSON = """
        {"foot": [0, 0, 0], "parts": [
          {"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
          {"name": "bar", "parent": "base", "mesh": "base", "hinge": [0, 1, 0], "axis": [0, 1, 0], "turn": [-180, 180]},
          {"name": "press", "parent": "base", "mesh": "base", "hinge": [6, 4, 0], "axis": [0, 1, 0], "slide": [-3, 0]},
          {"name": "sled", "parent": "base", "mesh": "base", "hinge": [-6, 0, 6], "axis": [1, 0, 0], "slide": [0, 40]}],
         "boxes": [{"part": "bar", "from": [-3, 1, -1], "to": [3, 2, 1]}, {"part": "press", "from": [5, 4, -1], "to": [7, 5, 1]},
                   {"part": "sled", "from": [-6.5, 0, 5.5], "to": [-5.5, 1, 6.5]}]}""";

    private MachineGameTests() {}

    /** The machine on a floor of its own, high above the other tests. */
    private static MachineFootEntity machine(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(2, 40, 2));
        for (int x = -16; x <= 16; x += 16) {
            for (int z = -16; z <= 16; z += 16) {
                level.setChunkForced(at.getX() + x >> 4, at.getZ() + z >> 4, true);
            }
        }
        whenOver(helper, () -> BlockPos.betweenClosed(at.offset(-14, -8, -14), at.offset(14, 20, 14)).forEach(p -> level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState())));
        BlockPos.betweenClosed(at.offset(-10, -1, -10), at.offset(10, -1, 10)).forEach(p -> level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState()));
        Machines.learn(ID, JSON, "");
        return foot(level, at, ID);
    }

    private static MachineFootEntity foot(ServerLevel level, BlockPos at, ResourceLocation machine) {
        level.setBlockAndUpdate(at, NeutronBlocks.MACHINE_FOOT.get().defaultBlockState());
        MachineFootEntity foot = (MachineFootEntity) level.getBlockEntity(at);
        write(foot, tag -> tag.putString("machine", machine.toString()));
        return foot;
    }

    private static void write(MachineFootEntity foot, Consumer<CompoundTag> change) {
        CompoundTag tag = foot.saveWithoutMetadata(foot.getLevel().registryAccess());
        change.accept(tag);
        foot.loadCustomOnly(tag, foot.getLevel().registryAccess());
    }

    /** Another machine that is a single box; `slide` lets it go along x. */
    private static ResourceLocation block(String name, String from, String to, boolean slide) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "gametest_" + name);
        Machines.learn(id, """
            {"foot": [0, 0, 0], "parts": [{"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
              {"name": "block", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [1, 0, 0], "slide": [0, %s]}],
             "boxes": [{"part": "block", "from": %s, "to": %s}]}""".formatted(slide ? "4" : "0", from, to), "");
        return id;
    }

    private static void send(GameTestHelper helper, MachineFootEntity foot, String joint, double goal, double pace) {
        Machine machine = Machines.get(foot.getLevel(), ID);
        helper.assertTrue(machine != null && foot.send(machine, joint, goal, pace), "the machine must know its " + joint);
    }

    private static ArmorStand someone(GameTestHelper helper, MachineFootEntity foot, Vec3 at) {
        ArmorStand one = new ArmorStand(EntityType.ARMOR_STAND, helper.getLevel());
        one.setPos(Vec3.atBottomCenterOf(foot.getBlockPos()).add(at));
        one.setYRot(0);
        helper.getLevel().addFreshEntity(one);
        whenOver(helper, one::discard);
        return one;
    }

    /** From the middle of the foot. */
    private static Vec3 place(MachineFootEntity foot, ArmorStand one) {
        return one.position().subtract(Vec3.atBottomCenterOf(foot.getBlockPos()));
    }

    private static void near(GameTestHelper helper, Vec3 is, Vec3 must, String what) {
        helper.assertTrue(is.distanceTo(must) < 0.05, what + ": at " + is + " and not at " + must);
    }

    @GameTest(template = "empty", batch = "machine_ride", timeoutTicks = 200)
    public static void whoFallsOnAPartStandsOnItAndTurnsWithIt(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ArmorStand one = someone(helper, foot, new Vec3(2.5, 4, 0)), beside = someone(helper, foot, new Vec3(-6, 0, 5)), middle = someone(helper, foot, new Vec3(0, 4, 0));
        helper.startSequence().thenExecuteAfter(30, () -> {
            near(helper, place(foot, one), new Vec3(2.5, 2, 0), "fallen on the bar");
            helper.assertTrue(one.onGround() && one.getDeltaMovement().y > -0.1, "it is their ground, but they fall by " + one.getDeltaMovement().y);
            send(helper, foot, "bar", 90, 3);
        }).thenExecuteAfter(15, () -> helper.assertTrue(foot.joints().at("bar", helper.getLevel().getGameTime()) > 30, "it must turn")).thenExecuteAfter(25, () -> {
            near(helper, place(foot, one), new Vec3(0, 2, -2.5), "after a quarter turn");
            helper.assertTrue(Math.abs(Mth.wrapDegrees(one.getYRot() + 90)) < 0.5, "they look along with it, not to " + one.getYRot());
            near(helper, place(foot, middle), new Vec3(0, 2, 0), "in the very middle");
            helper.assertTrue(Math.abs(Mth.wrapDegrees(middle.getYRot() + 90)) < 0.5, "there they turn too, not look to " + middle.getYRot());
            near(helper, place(foot, beside), new Vec3(-6, 0, 5), "who is not near it");
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "machine_push", timeoutTicks = 200)
    public static void whoIsInTheWayIsPushedAndNeverInside(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ArmorStand one = someone(helper, foot, new Vec3(1.2, 0, 1.6));
        double[] farthest = new double[1];
        Vec3[] last = {place(foot, one)};
        helper.startSequence().thenExecuteAfter(5, () -> send(helper, foot, "bar", -170, 3)).thenExecuteFor(65, () -> {
            Vec3 at = place(foot, one);
            Vec3 seen = at.yRot((float) -Math.toRadians(foot.joints().at("bar", helper.getLevel().getGameTime())));   // as the bar has it
            helper.assertTrue(Math.abs(seen.x) > 3.2 || Math.abs(seen.z) > 1.2, "inside the bar, at " + seen);
            helper.assertTrue(Math.abs(at.y) < 1e-3, "off the floor: " + at);
            farthest[0] = Math.max(farthest[0], at.distanceTo(last[0]));
            last[0] = at;
        }).thenExecute(() -> {
            helper.assertTrue(last[0].length() > 3.2, "the bar must have pushed them out of its circle, they are at " + last[0]);
            helper.assertTrue(farthest[0] < 0.6, "not gently: " + farthest[0] + " blocks in a tick");
            helper.assertTrue(one.isAlive() && one.getHealth() == one.getMaxHealth(), "hurt");
        }).thenSucceed();
    }

    /** Walls on all sides: the press waits a second, then they stand outside unharmed and it comes down. */
    @GameTest(template = "empty", batch = "machine_waits", timeoutTicks = 200)
    public static void withoutRoomItWaitsASecondAndThenPutsThemAside(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        BlockPos under = foot.getBlockPos().offset(6, 0, 0);
        BlockPos.betweenClosed(under.offset(-1, 0, -1), under.offset(1, 0, 1)).forEach(p -> {
            if (!p.equals(under)) {
                level.setBlockAndUpdate(p, Blocks.GLASS.defaultBlockState());
            }
        });
        ArmorStand one = someone(helper, foot, new Vec3(6, 0, 0));
        int[] waited = new int[1];
        helper.startSequence().thenExecuteAfter(5, () -> send(helper, foot, "press", -2.9, 0.1)).thenExecuteFor(80, () -> {
            waited[0] += foot.waiting() ? 1 : 0;
            if (foot.waiting()) {
                near(helper, place(foot, one), new Vec3(6, 0, 0), "while it waits nobody is moved");
            }
        }).thenExecute(() -> {
            helper.assertTrue(waited[0] >= 18 && waited[0] <= 21, "it waited " + waited[0] + " ticks and not a second");
            helper.assertTrue(Math.abs(foot.joints().at("press", level.getGameTime()) + 2.9) < 1e-6, "it must come down in the end");
            Vec3 at = place(foot, one);
            helper.assertTrue(at.y > 1.9 || Math.abs(at.x - 6) > 1.2 || Math.abs(at.z) > 1.2, "still under the press, at " + at);
            helper.assertTrue(at.distanceTo(new Vec3(6, 0, 0)) < 6 && one.isAlive() && one.getHealth() == one.getMaxHealth(), "hurt or far away, at " + at);
        }).thenSucceed();
    }

    /** A platform one block wide that goes eight in a single tick: neither its old nor its new place alone would find who stood on it. */
    @GameTest(template = "empty", batch = "machine_quick", timeoutTicks = 100)
    public static void aQuickPlatformTakesItsRiderAlong(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ArmorStand one = someone(helper, foot, new Vec3(-6, 1, 6));
        helper.startSequence().thenExecuteAfter(10, () -> send(helper, foot, "sled", 8, 8)).thenExecuteAfter(3, () -> near(helper, place(foot, one), new Vec3(2, 1, 6), "on the platform"))
            .thenExecute(() -> send(helper, foot, "sled", 40, 1000)).thenExecuteAfter(3, () -> {
                helper.assertTrue(foot.joints().at("sled", helper.getLevel().getGameTime()) == 40, "it must be there at once");
                helper.assertTrue(Math.abs(place(foot, one).x - 2) < 0.05, "what is too quick takes nobody along, they are at " + place(foot, one));
            }).thenSucceed();
    }

    /** Stone on all sides, farther than the search for a free place goes. They end on top of it, not in the press. */
    @GameTest(template = "empty", batch = "machine_shut_in", timeoutTicks = 200)
    public static void whoIsShutInByStoneIsPutOnTop(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        BlockPos under = foot.getBlockPos().offset(6, 0, 0);
        BlockPos.betweenClosed(under.offset(-7, 0, -7), under.offset(7, 8, 7)).forEach(p -> {
            if (!p.equals(foot.getBlockPos()) && !p.equals(under) && !p.equals(under.above())) {
                level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
            }
        });
        ArmorStand one = someone(helper, foot, new Vec3(6, 0, 0));
        helper.startSequence().thenExecuteAfter(5, () -> send(helper, foot, "press", -2.9, 0.1)).thenExecuteAfter(80, () -> {
            helper.assertTrue(Math.abs(foot.joints().at("press", level.getGameTime()) + 2.9) < 1e-6, "it must come down in the end");
            near(helper, place(foot, one), new Vec3(6, 9, 0), "on top of the stone, with its ground under them");
            helper.assertTrue(one.isAlive() && one.getHealth() == one.getMaxHealth(), "hurt");
        }).thenSucceed();
    }

    /** Damaged data puts a machine far out of the world. Nobody may look for people there, for that would never end; put right it is solid again. */
    @GameTest(template = "empty", batch = "machine_far", timeoutTicks = 100)
    public static void aMachineOutOfTheWorldIsLeftAlone(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ArmorStand[] one = new ArmorStand[1];
        var steps = helper.startSequence();
        for (float far : new float[] {1e11f, -1e11f, 1e30f, Float.MAX_VALUE}) {
            steps = steps.thenExecute(() -> write(foot, tag -> tag.putFloat("shift_x", far))).thenExecuteAfter(3, () -> {});
        }
        steps.thenExecute(() -> {
            write(foot, tag -> tag.putFloat("shift_x", 0));
            one[0] = someone(helper, foot, new Vec3(2.5, 3, 0));
        }).thenExecuteAfter(20, () -> near(helper, place(foot, one[0]), new Vec3(2.5, 2, 0), "on the bar")).thenSucceed();
    }

    /** After a reload the machine is another object with the same places. What stood still must stay solid, and other boxes must count at once. */
    @GameTest(template = "empty", batch = "machine_reload", timeoutTicks = 100)
    public static void aMachineStaysSolidAfterAReload(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ArmorStand one = someone(helper, foot, new Vec3(2.5, 3, 0));
        helper.startSequence().thenExecuteAfter(20, () -> {
            near(helper, place(foot, one), new Vec3(2.5, 2, 0), "on the bar");
            Machines.learn(ID, JSON, "");
        }).thenExecuteAfter(20, () -> {
            near(helper, place(foot, one), new Vec3(2.5, 2, 0), "still on the bar after a reload");
            Machines.learn(ID, JSON.replace("\"to\": [3, 2, 1]", "\"to\": [3, 1.5, 1]"), "");
        }).thenExecuteAfter(20, () -> near(helper, place(foot, one), new Vec3(2.5, 1.5, 0), "on the lower bar of the new file")).thenSucceed();
    }

    /** One machine pushes somebody toward another that stands still. Never into it; whichever foot was set first. */
    private static void between(GameTestHelper helper, boolean ramFirst) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        BlockPos at = foot.getBlockPos().offset(0, 0, -8), other = at.offset(3, 0, 0);
        ResourceLocation ram = block("ram", "[0.5, 0, -1]", "[1, 3, 1]", true), wall = block("wall", "[-1, 0, -1]", "[-0.5, 3, 1]", false);
        MachineFootEntity[] moves = new MachineFootEntity[1];
        for (boolean first : new boolean[] {ramFirst, !ramFirst}) {
            if (first) {
                moves[0] = foot(level, at, ram);
            } else {
                foot(level, other, wall);
            }
        }
        ArmorStand one = someone(helper, foot, new Vec3(1.5, 0, -8));
        int[] waited = new int[1];
        helper.startSequence().thenExecuteAfter(5, () -> helper.assertTrue(moves[0].send(Machines.get(level, ram), "block", 4, 0.05), "it must slide")).thenExecuteFor(130, () -> {
            waited[0] += moves[0].waiting() ? 1 : 0;
            Vec3 is = place(foot, one).add(0, 0, 8);
            double face = 1 + moves[0].joints().at("block", level.getGameTime());
            boolean beside = Math.abs(is.z) > 1.22 || is.y > 2.9;
            helper.assertTrue(beside || moves[0].waiting() || is.x > face + 0.22 || is.x < face - 0.72, "in the ram, whose face is at " + face + ", at " + is);
            helper.assertTrue(beside || is.x < 1.78 || is.x > 2.72, "in the wall, at " + is);
        }).thenExecute(() -> {
            helper.assertTrue(waited[0] >= 18, "it must wait for them, not only " + waited[0] + " ticks");
            helper.assertTrue(Math.abs(moves[0].joints().at("block", level.getGameTime()) - 4) < 1e-6, "it must get there in the end");
            helper.assertTrue(one.isAlive() && one.getHealth() == one.getMaxHealth(), "hurt");
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "machine_between", timeoutTicks = 300)
    public static void nobodyIsPushedIntoAnotherMachine(GameTestHelper helper) {
        between(helper, true);
    }

    @GameTest(template = "empty", batch = "machine_between_2", timeoutTicks = 300)
    public static void norIfThatOneWasThereFirst(GameTestHelper helper) {
        between(helper, false);
    }

    /** The way under the press is so low that one must crouch. Who lets go of the key there stays down, until the press is up again. */
    @GameTest(template = "empty", batch = "machine_crouch", timeoutTicks = 200)
    public static void nobodyStandsUpIntoAPart(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atBottomCenterOf(foot.getBlockPos()).add(6, 0, 0));
        Runnable tick = () -> {
            player.tick();
            player.tick();
        };
        player.setShiftKeyDown(true);
        tick.run();
        helper.assertTrue(player.getPose() == Pose.CROUCHING, "they must crouch, not " + player.getPose());
        helper.startSequence().thenExecuteAfter(5, () -> send(helper, foot, "press", -2.4, 0.2)).thenExecuteAfter(20, () -> {
            player.setShiftKeyDown(false);
            tick.run();
            helper.assertTrue(player.getPose() == Pose.CROUCHING, "under the press they must stay down, not go to " + player.getPose());
            send(helper, foot, "press", 0, 0.2);
        }).thenExecuteAfter(20, () -> {
            tick.run();
            helper.assertTrue(player.getPose() == Pose.STANDING, "now they must stand up, not stay in " + player.getPose());
        }).thenSucceed();
    }

    /** Solid stone about the press, from so far below its floor to so far above; only the place under the press is free. */
    private static void shutIn(ServerLevel level, MachineFootEntity foot, int low, int high) {
        BlockPos under = foot.getBlockPos().offset(6, 0, 0);
        BlockPos.betweenClosed(under.offset(-7, low, -7), under.offset(7, high, 7)).forEach(p -> {
            if (!p.equals(foot.getBlockPos()) && !p.equals(under) && !p.equals(under.above())) {
                level.setBlock(p, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        });
    }

    /** Right on top of the stone stands another machine, too far up to be near them. They are put on it, not in it. */
    @GameTest(template = "empty", batch = "machine_roof", timeoutTicks = 200)
    public static void whoIsPutOnTopIsNotPutIntoAnotherMachine(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        shutIn(level, foot, 0, 11);
        foot(level, foot.getBlockPos().offset(-4, 0, 10), block("roof", "[9, 12, -11]", "[11, 14, -9]", false));
        ArmorStand one = someone(helper, foot, new Vec3(6, 0, 0));
        helper.startSequence().thenExecuteAfter(5, () -> send(helper, foot, "press", -2.9, 0.1)).thenExecuteAfter(100, () -> {
            helper.assertTrue(Math.abs(foot.joints().at("press", level.getGameTime()) + 2.9) < 1e-6, "it must come down in the end");
            near(helper, place(foot, one), new Vec3(6, 14, 0), "on the machine on top of the stone");
        }).thenSucceed();
    }

    /** There is no place anywhere: the press waits on and presses nobody. Then a room opens near by, and it goes on. */
    @GameTest(template = "empty", batch = "machine_sealed", timeoutTicks = 400)
    public static void withoutAnyPlaceItWaitsUntilThereIsOne(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        shutIn(level, foot, -8, 13);
        BlockPos under = foot.getBlockPos().offset(6, 0, 0);
        whenOver(helper, () -> BlockPos.betweenClosed(under.above(14), under.above(72)).forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)));
        BlockPos.betweenClosed(under.above(14), under.above(72)).forEach(p -> level.setBlock(p, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS));
        ArmorStand one = someone(helper, foot, new Vec3(6, 0, 0));
        helper.startSequence().thenExecuteAfter(5, () -> send(helper, foot, "press", -2.9, 0.1)).thenExecuteAfter(120, () -> {
            helper.assertTrue(foot.waiting() && foot.joints().at("press", 0) > -2.2, "it must still wait");
            near(helper, place(foot, one), new Vec3(6, 0, 0), "nobody may move them");
            BlockPos.betweenClosed(under.offset(-1, 0, 3), under.offset(1, 2, 5)).forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
        }).thenExecuteAfter(70, () -> {
            helper.assertTrue(Math.abs(foot.joints().at("press", level.getGameTime()) + 2.9) < 1e-6, "now it must come down");
            Vec3 at = place(foot, one);
            helper.assertTrue(at.z > 2.5 && Math.abs(at.y) < 0.05 && one.isAlive() && one.getHealth() == one.getMaxHealth(), "they must be in the room, not at " + at);
        }).thenSucceed();
    }

    /** Behind them the floor ends, and it is a long way down. The bar waits a second, then they stand on the floor somewhere else. */
    @GameTest(template = "empty", batch = "machine_edge", timeoutTicks = 200)
    public static void nobodyIsPushedOverAnEdge(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        BlockPos.betweenClosed(foot.getBlockPos().offset(-14, -1, 3), foot.getBlockPos().offset(14, -1, 14)).forEach(p -> level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState()));
        ArmorStand one = someone(helper, foot, new Vec3(1.2, 0, 1.6));
        int[] waited = new int[1];
        helper.startSequence().thenExecuteAfter(5, () -> send(helper, foot, "bar", -170, 3)).thenExecuteFor(100, () -> {
            waited[0] += foot.waiting() ? 1 : 0;
            helper.assertTrue(place(foot, one).y > -1e-3 && place(foot, one).y < 0.6, "they fall, at " + place(foot, one));
        }).thenExecute(() -> {
            helper.assertTrue(waited[0] >= 18 && waited[0] <= 44, "it waited " + waited[0] + " ticks");
            helper.assertTrue(Math.abs(foot.joints().at("bar", level.getGameTime()) + 170) < 1e-6, "it must get there in the end");
            helper.assertTrue(one.isAlive() && one.getHealth() == one.getMaxHealth(), "hurt");
        }).thenSucceed();
    }

    /** The world wrote the chunk while the bar turned. When it goes, it must be written again, though nothing has changed it since. */
    @GameTest(template = "empty", batch = "machine_leaves", timeoutTicks = 100)
    public static void aRunningJointIsWrittenBeforeItsChunkGoes(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        LevelChunk chunk = helper.getLevel().getChunkAt(foot.getBlockPos());
        helper.startSequence().thenExecuteAfter(2, () -> send(helper, foot, "bar", 1e6, 1)).thenExecuteAfter(20, () -> {
            chunk.setUnsaved(false);
            MachineFeet.onChunkUnload(new ChunkEvent.Unload(chunk));
            helper.assertTrue(chunk.isUnsaved(), "its last place would be lost");
            double is = foot.joints().at("bar", helper.getLevel().getGameTime());
            double kept = foot.saveWithoutMetadata(helper.getLevel().registryAccess()).getList("joints", 10).getCompound(0).getDouble("value");
            helper.assertTrue(is > 10 && kept == is, "written at " + kept + ", but it stands at " + is);
        }).thenSucceed();
    }
}
