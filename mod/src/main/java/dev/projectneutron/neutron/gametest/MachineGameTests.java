package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.module.Machine;
import dev.projectneutron.neutron.module.MachineFeet;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.MachineRiders;
import dev.projectneutron.neutron.module.Machines;
import dev.projectneutron.neutron.net.Delay;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3f;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.whenOver;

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
        Awake.land(helper, at, 16);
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

    /** Another machine that is a single box; it can go along x from `least` to `most`. */
    private static ResourceLocation block(String name, String from, String to, int least, int most) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "gametest_" + name);
        Machines.learn(id, """
            {"foot": [0, 0, 0], "parts": [{"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
              {"name": "block", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [1, 0, 0], "slide": [%s, %s]}],
             "boxes": [{"part": "block", "from": %s, "to": %s}]}""".formatted(least, most, from, to), "");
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

    /** Where a slide really is now; while the machine waits its joint alone would say that it goes on. */
    private static double under(MachineFootEntity foot, String joint) {
        Machine machine = Machines.get(foot.getLevel(), foot.machine());
        Matrix4f[] places = foot.placesAt(machine, foot.getLevel().getGameTime());
        int part = machine.part(joint);
        Vector3f way = places[part].getTranslation(new Vector3f()).sub(places[0].getTranslation(new Vector3f()));
        Machine.Part slide = machine.parts().get(part);
        return slide.axis().dot(way) - slide.axis().dot(slide.hinge());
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
        ResourceLocation ram = block("ram", "[0.5, 0, -1]", "[1, 3, 1]", 0, 4), wall = block("wall", "[-1, 0, -1]", "[-0.5, 3, 1]", 0, 0);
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

    /** Only a deep shaft is near. A place without ground under it is no place, so the press waits on until there is a room. */
    @GameTest(template = "empty", batch = "machine_shaft", timeoutTicks = 400)
    public static void nobodyIsPutIntoAShaft(GameTestHelper helper) {
        waitsForARoom(helper, true);
    }

    /** Two people stand on a narrow perch from which a ram pushes them both at once, and there is no other ground. They hold it for a second, not for ever, and another machine still finds a place for whoever is in its way. */
    @GameTest(template = "empty", batch = "machine_perch", timeoutTicks = 300)
    public static void twoOnAPerchDoNotHoldAMachineForEver(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        ResourceLocation push = block("perch", "[5, 10, 3]", "[8.75, 13, 9]", 0, 1), ram = block("ram", "[0.5, 0, -1]", "[1, 3, 1]", 0, 4), wall = block("wall", "[-1, 0, -1]", "[-0.5, 3, 1]", 0, 0);
        write(foot, tag -> tag.putString("machine", push.toString()));
        BlockPos at = foot.getBlockPos();
        BlockPos.betweenClosed(at.offset(9, 9, 5), at.offset(9, 9, 7)).forEach(p -> level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState()));
        MachineFootEntity moves = foot(level, at.offset(-9, 0, -9), ram);
        foot(level, at.offset(-6, 0, -9), wall);
        someone(helper, foot, new Vec3(9, 10, 5.6));
        someone(helper, foot, new Vec3(9, 10, 6.4));
        someone(helper, foot, new Vec3(-7.5, 0, -9));
        helper.startSequence().thenExecuteAfter(5, () -> {
            helper.assertTrue(foot.send(Machines.get(level, push), "block", 1, 1) && moves.send(Machines.get(level, ram), "block", 4, 0.05), "both must slide");
        }).thenExecuteAfter(10, () -> helper.assertTrue(foot.waiting() && under(foot, "block") < 0.01, "it must wait for them first")).thenExecuteAfter(120, () -> {
            helper.assertTrue(under(foot, "block") > 0.99, "it must go on after a while, not stand at " + under(foot, "block"));
            helper.assertTrue(under(moves, "block") > 3.99, "the other machine must go on too, not stand at " + under(moves, "block"));
        }).thenSucceed();
    }

    /** Somebody stands on a perch, and high above somebody in the air holds the same ram. When they leave, somebody has also built ground beside the perch. That there was none before must not count any more. */
    @GameTest(template = "empty", batch = "machine_perch_ground", timeoutTicks = 300)
    public static void newGroundCountsAtTheMomentOfThePush(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        ResourceLocation push = block("tall", "[5, 10, 3]", "[8.75, 23, 9]", 0, 1), high = block("high", "[9.26, 18, 9]", "[9.8, 23, 15]", 0, 0);
        write(foot, tag -> tag.putString("machine", push.toString()));
        BlockPos at = foot.getBlockPos();
        foot(level, at.offset(0, 0, -6), high);
        BlockPos.betweenClosed(at.offset(9, 9, 5), at.offset(9, 9, 7)).forEach(p -> level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState()));
        ArmorStand one = someone(helper, foot, new Vec3(9, 10, 6)), above = someone(helper, foot, new Vec3(9, 19.6, 6));
        above.setNoGravity(true);
        helper.startSequence().thenExecuteAfter(5, () -> helper.assertTrue(foot.send(Machines.get(level, push), "block", 1, 1), "it must slide")).thenExecuteAfter(60, () -> {
            helper.assertTrue(foot.waiting() && under(foot, "block") < 0.01, "it must wait for the one in the air, not stand at " + under(foot, "block"));
            near(helper, place(foot, one), new Vec3(9, 10, 6), "on the perch");
            above.discard();
            BlockPos.betweenClosed(at.offset(8, 9, 1), at.offset(11, 9, 2)).forEach(p -> level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState()));
        }).thenExecuteAfter(40, () -> {
            helper.assertTrue(under(foot, "block") > 0.99, "it must go on, not stand at " + under(foot, "block"));
            helper.assertTrue(Math.abs(place(foot, one).y - 10) < 0.05, "they must be on the new ground, not at " + place(foot, one));
        }).thenSucceed();
    }

    /** A player jumps from a sled at rest. Then it goes and takes them along under a hammer that comes down. The server has to know that they jumped from it, or it would find nobody in the way. */
    @GameTest(template = "empty", batch = "machine_player_jump", timeoutTicks = 100)
    public static void theServerKnowsFromWhatAPlayerHasJumped(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "gametest_hammer");
        Machines.learn(id, """
            {"foot": [0, 0, 0], "parts": [{"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
              {"name": "head", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [0, 1, 0], "slide": [-3, 0]}],
             "boxes": [{"part": "head", "from": [3.4, 4, -2], "to": [8, 5, 2]}]}""", "");
        MachineFootEntity hammer = foot(level, foot.getBlockPos().offset(-9, 0, 6), id);   // it starts 0.4 before the middle of where the sled goes
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(level);
        whenOver(helper, () -> level.getServer().getPlayerList().remove(player));
        Consumer<Double> stand = up -> {
            player.setPos(Vec3.atBottomCenterOf(foot.getBlockPos()).add(-6, 1 + up, 6));
            player.setOnGround(up == 0);
        };
        stand.accept(0.0);
        helper.startSequence().thenExecuteFor(5, () -> stand.accept(0.0)).thenExecuteFor(2, () -> stand.accept(0.4)).thenExecute(() -> {
            helper.assertTrue(!foot.waiting() && !hammer.waiting(), "nothing moves yet");
            send(helper, foot, "sled", 1, 1);
            helper.assertTrue(hammer.send(Machines.get(level, id), "head", -2.9, 2.9), "it must come down");
        }).thenExecuteAfter(2, () -> helper.assertTrue(hammer.waiting() && foot.waiting(), "both must wait for who is taken under the hammer")).thenSucceed();
    }

    /** What others are told is a place on the part. So it must fit in every tick, also between two messages, and end with the ride. */
    @GameTest(template = "empty", batch = "machine_told", timeoutTicks = 200)
    public static void othersAreToldWhereOnThePartSomebodyIs(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        ServerPlayer near = onlooker(helper, foot);
        ArmorStand one = someone(helper, foot, new Vec3(2.5, 3, 0)), beside = someone(helper, foot, new Vec3(-6, 0, 5));
        MachineRiders.Place[] told = new MachineRiders.Place[1];
        int[] messages = new int[1];
        Runnable read = () -> ridersTold(near).forEach(news -> {
            helper.assertTrue(news.who() != beside.getId(), "who is beside it rides on nothing");
            if (news.who() == one.getId()) {
                told[0] = news.place();
                messages[0]++;
            }
        });
        helper.startSequence().thenExecuteAfter(20, () -> comeCloser(near)).thenExecuteAfter(10, () -> {
            read.run();
            helper.assertTrue(told[0] != null, "whoever sees them must hear of them");
            messages[0] = 0;
            send(helper, foot, "bar", 90, 3);
        }).thenExecuteFor(25, () -> {
            Vec3 there = told[0] == null ? null : MachineRiders.world(level, told[0]);
            helper.assertTrue(there != null && there.distanceTo(one.position()) < 0.01, "told to be at " + there + " and not at " + one.position());
        }).thenExecute(() -> {
            read.run();
            helper.assertTrue(messages[0] == 0, "who stands still on a part that moves is told once, not " + messages[0] + " times more");
            one.setPos(one.position().add(0, 0, -6));
        }).thenExecuteAfter(3, () -> {
            read.run();
            helper.assertTrue(messages[0] == 1 && told[0] == null, "they have left it");
        }).thenSucceed();
    }

    /** Nobody hears more in a tick than there is room for, nobody is forgotten, and whoever comes near later hears of all. */
    @GameTest(template = "empty", batch = "machine_told_many", timeoutTicks = 200)
    public static void manyRidersAreToldOneAfterTheOther(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        Set<Integer> riders = new HashSet<>();
        for (int i = 0; i < 40; i++) {
            riders.add(someone(helper, foot, new Vec3(1.5 + i * 0.04, 3, 0)).getId());
        }
        ServerPlayer[] late = new ServerPlayer[1];
        List<Integer> heard = new ArrayList<>();
        helper.startSequence().thenExecuteAfter(20, () -> {
            late[0] = onlooker(helper, foot);
        }).thenExecuteAfter(20, () -> comeCloser(late[0])).thenExecuteFor(20, () -> {
            List<MachineRiders.One> news = ridersTold(late[0]);
            helper.assertTrue(news.stream().mapToInt(MachineRiders.One::bytes).sum() <= MachineRiders.SHARE, news.size() + " at once are too many");
            news.stream().map(MachineRiders.One::who).filter(riders::contains).forEach(heard::add);
        }).thenExecute(() -> {
            long ride = level.getEntitiesOfClass(ArmorStand.class, late[0].getBoundingBox().inflate(40), one -> riders.contains(one.getId()) && MachineRiders.now(one) != null).size();
            helper.assertTrue(ride == riders.size(), "only " + ride + " ride");
            helper.assertTrue(new HashSet<>(heard).equals(riders), "chunk still to be sent: " + late[0].connection.chunkSender.isPending(new ChunkPos(foot.getBlockPos()).toLong()) + "; of " + riders.size() + " only " + new HashSet<>(heard).size() + " were told");
            helper.assertTrue(heard.size() == riders.size(), "each once, not " + heard.size() + " in all");
        }).thenSucceed();
    }

    /** Whoever is drawn beside their place is found just as if they were there: the game itself is the measure, with the same people really there. */
    @GameTest(template = "empty", batch = "machine_aim")
    public static void theCrosshairFindsPeopleWhereTheyAreDrawn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Vec3 middle = Vec3.atCenterOf(SectionPos.of(helper.absolutePos(BlockPos.ZERO).above(24)).center());   // all in one section, as the game asks one after the other
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(level);
        whenOver(helper, () -> level.getServer().getPlayerList().remove(player));
        player.setPos(middle);
        ServerPlayer walker = SubLevelGameTests.joinWithRecordedPackets(level);
        whenOver(helper, () -> level.getServer().getPlayerList().remove(walker));
        Pig mount = new Pig(EntityType.PIG, level);
        mount.setPos(middle.add(0, -1, 0));
        List<LivingEntity> people = new ArrayList<>(List.of(mount));
        for (int i = 0; i < 5; i++) {
            people.add(new ArmorStand(EntityType.ARMOR_STAND, level));
        }
        people.forEach(one -> {
            one.setPos(middle);
            level.addFreshEntity(one);
            whenOver(helper, one::discard);
        });
        RandomSource random = RandomSource.create(7);
        Supplier<Vec3> near = () -> new Vec3(random.nextDouble() * 4 - 2, random.nextDouble() * 2 - 1, random.nextDouble() * 4 - 2);
        int hits = 0, inside = 0, own = 0;
        for (int round = 0; round < 3000; round++) {
            if (round == 1500) {
                helper.assertTrue(player.startRiding(mount, true), "the player must sit on it");
            }
            Map<Entity, Vec3> shifts = new IdentityHashMap<>();
            for (LivingEntity one : people) {
                one.setPos(middle.add(near.get()));
                if (random.nextInt(3) > 0) {
                    shifts.put(one, near.get());
                }
            }
            Vec3 from = random.nextInt(3) == 0 ? people.get(random.nextInt(6)).getEyePosition().add(0, -0.2, 0) : middle.add(near.get()), to = from.add(near.get().normalize().scale(4));
            double most = random.nextInt(4) == 0 ? 0 : 16;
            if (round >= 1500 && round % 3 == 0) {   // at the mount itself, from outside
                to = mount.getBoundingBox().getCenter().add(shifts.getOrDefault(mount, Vec3.ZERO));
                from = to.add(near.get().normalize().scale(3));
                most = 16;
            }
            Vec3 start = from, end = to;
            double range = most;
            BiFunction<Entity, Double, EntityHitResult> game = (looks, further) -> ProjectileUtil.getEntityHitResult(looks, start, end, new AABB(start, end).inflate(1 + further), one -> people.contains(one), range);
            List<AABB> boxes = people.stream().map(Entity::getBoundingBox).toList();
            EntityHitResult drawn = MachineRiders.aimed(shifts, further -> game.apply(player, further));
            helper.assertTrue(boxes.equals(people.stream().map(Entity::getBoundingBox).toList()), "their own boxes must be as they were");
            shifts.forEach((one, shift) -> one.setPos(one.position().add(shift)));
            EntityHitResult there = game.apply(player, 3.0);
            helper.assertTrue(drawn == null ? there == null : there != null && drawn.getEntity() == there.getEntity() && drawn.getLocation().closerThan(there.getLocation(), 1e-6), "in round " + round + " it finds " + drawn + " and the game " + there);
            if (drawn != null) {
                Vec3 on = MachineRiders.onThem(drawn).getLocation().add(shifts.getOrDefault(drawn.getEntity(), Vec3.ZERO)).subtract(drawn.getLocation());
                helper.assertTrue(on.length() < 1e-6, "the place on them is off by " + on);
                hits++;
                inside += drawn.getLocation().equals(from) ? 1 : 0;
            }
            EntityHitResult onFoot = game.apply(walker, 3.0);   // whoever sits on it looks past it, and whoever walks does not
            own += onFoot != null && onFoot.getEntity() == mount && (drawn == null || drawn.getEntity() != mount) ? 1 : 0;
        }
        helper.assertTrue(hits > 500 && inside > 50 && own > 100, "too few tries say something: " + hits + ", from inside " + inside + ", past the own mount " + own);
        player.stopRiding();
        helper.succeed();
    }

    /** A click on the chest of an armour stand takes the breastplate, wherever it is drawn. */
    @GameTest(template = "empty", batch = "machine_aim")
    public static void aClickTakesWhatItPointsAt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Vec3 at = Vec3.atBottomCenterOf(helper.absolutePos(BlockPos.ZERO).above(20));
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(level);
        whenOver(helper, () -> level.getServer().getPlayerList().remove(player));
        for (double up : new double[] {0.5, -0.5, 0}) {
            ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
            stand.setPos(at);
            stand.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            stand.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            level.addFreshEntity(stand);
            whenOver(helper, stand::discard);
            Vec3 from = at.add(0, 1.2 + up, 2), to = from.add(0, 0, -4);
            EntityHitResult hit = MachineRiders.onThem(MachineRiders.aimed(Map.of(stand, new Vec3(0, up, 0)), further -> ProjectileUtil.getEntityHitResult(player, from, to, new AABB(from, to).inflate(1 + further), one -> one == stand, 16)));
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            stand.interactAt(player, hit.getLocation().subtract(stand.position()), InteractionHand.MAIN_HAND);
            helper.assertTrue(player.getMainHandItem().is(Items.IRON_CHESTPLATE), "drawn " + up + " higher it gave " + player.getMainHandItem());
        }
        // Whoever is drawn here and is far from where one looks.
        Awake.land(helper, BlockPos.containing(at.add(0, 0, 40)), 2);   // in land that does not run nobody is found
        ArmorStand far = new ArmorStand(EntityType.ARMOR_STAND, level);
        far.setPos(at.add(0, 0, 40));
        level.addFreshEntity(far);
        whenOver(helper, far::discard);
        Vec3 from = at.add(0, 1, 2), to = from.add(0, 0, -4);
        EntityHitResult hit = MachineRiders.aimed(Map.of(far, new Vec3(0, 0, -40)), further -> ProjectileUtil.getEntityHitResult(player, from, to, new AABB(from, to).inflate(1 + further), one -> one == far, 16));
        helper.assertTrue(hit != null && hit.getEntity() == far, "who is drawn far from their place must be found as well");
        helper.succeed();
    }

    /** Somebody who sees the machine from far above, 20 ticks from now on and once they {@link #comeCloser}. */
    private static ServerPlayer onlooker(GameTestHelper helper, MachineFootEntity foot) {
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(helper.getLevel());
        whenOver(helper, () -> helper.getLevel().getServer().getPlayerList().remove(player));
        player.setNoGravity(true);
        player.setPos(Vec3.atCenterOf(foot.getBlockPos()).add(0, 28, 0));
        helper.onEachTick(() -> player.connection.chunkSender.onChunkBatchReceivedByClient(64));   // else the game sends them no more than the first few chunks
        return player;
    }

    /** The game shows people to a player only when one of them gets into another section after the chunk was sent. */
    private static void comeCloser(ServerPlayer player) {
        player.setPos(player.position().add(0, -16, 0));
    }

    /** All that this player was sent of riders since the last time. */
    private static List<MachineRiders.One> ridersTold(ServerPlayer player) {
        EmbeddedChannel channel = (EmbeddedChannel) player.connection.getConnection().channel();
        channel.flushOutbound();   // Minecraft writes at once, but flushes at the end of the tick
        List<MachineRiders.One> all = new ArrayList<>();
        for (Object message = channel.readOutbound(); message != null; message = channel.readOutbound()) {
            if (message instanceof ClientboundCustomPayloadPacket packet && packet.payload() instanceof MachineRiders.Payload riders) {
                all.addAll(riders.all());
            }
        }
        return all;
    }

    /** A raw barrel that is there from heat 1 to 2, and a finished one of the same size from 2 on. */
    private static final String HEAT = """
        {"foot": [0, 0, 0], "parts": [
          {"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
          {"name": "heat", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [0, 1, 0], "slide": [0, 2]},
          {"name": "raw", "parent": "base", "mesh": "base", "hinge": [4, 0, 0]},
          {"name": "gun", "parent": "base", "mesh": "base", "hinge": [4, 0, 0]},
          {"name": "ring", "parent": "gun", "mesh": "base", "hinge": [4, 0, 0]}],
         "boxes": [{"part": "raw", "from": [3, 0, -1], "to": [6, 3, 1]}, {"part": "gun", "from": [3, 0, -1], "to": [6, 3, 1]}, {"part": "ring", "from": [6, 0, -1], "to": [7, 4, 1]}],
         "shown": {"raw": ["heat", 1, 2], "gun": ["heat", 2]}}""";

    /** A part that only a joint far away calls up comes when nobody is in its place, carries as any other, and is no more in the way when it is gone. */
    @GameTest(template = "empty", batch = "machine_shown", timeoutTicks = 300)
    public static void aPartIsThereOnlyWhileItsJointSaysSo(GameTestHelper helper) {
        MachineFootEntity ground = machine(helper);
        ResourceLocation id = ID.withSuffix("_shown");
        Machines.learn(id, HEAT, "");
        MachineFootEntity foot = foot(helper.getLevel(), ground.getBlockPos().offset(0, 0, 5), id);
        Machine of = Machines.get(helper.getLevel(), id);
        ArmorStand inside = someone(helper, foot, new Vec3(4.5, 0, 0)), ahead = someone(helper, foot, new Vec3(8, 0, 0));
        ArmorStand[] later = new ArmorStand[1];
        helper.startSequence().thenExecuteAfter(5, () -> {
            near(helper, place(foot, inside), new Vec3(4.5, 0, 0), "nothing is there yet");
            helper.assertTrue(foot.send(of, "heat", 1, 1), "it must know its heat");
        }).thenExecuteAfter(12, () -> {
            helper.assertTrue(foot.waiting() && !foot.shows(of, of.part("raw")), "it waits for who is there, though nothing but the heat moves");
            near(helper, place(foot, inside), new Vec3(4.5, 0, 0), "and pushes nobody");
        }).thenExecuteAfter(25, () -> {
            helper.assertTrue(foot.shows(of, of.part("raw")) && !foot.shows(of, of.part("gun")) && !foot.shows(of, of.part("ring")), "after its second it is there, and only that one");
            Vec3 at = place(foot, inside);
            helper.assertTrue(at.x < 2.8 || at.x > 6.2 || Math.abs(at.z) > 1.2 || at.y > 2.9, "they are out of it: " + at);
            inside.discard();
            later[0] = someone(helper, foot, new Vec3(4.5, 5, 0));
        }).thenExecuteAfter(30, () -> {
            near(helper, place(foot, later[0]), new Vec3(4.5, 3, 0), "one stands on it");
            foot.send(of, "heat", 2, 1);
        }).thenExecuteAfter(10, () -> {
            helper.assertTrue(!foot.shows(of, of.part("raw")) && foot.shows(of, of.part("gun")) && foot.shows(of, of.part("ring")), "now the finished one with all that it carries");
            near(helper, place(foot, later[0]), new Vec3(4.5, 3, 0), "who stood on the raw one stands on it");
            near(helper, place(foot, ahead), new Vec3(8, 0, 0), "who is beside it stays");
            write(foot, tag -> { });
            helper.assertTrue(foot.shows(of, of.part("gun")), "read from the world it is still there");
            foot.send(of, "heat", 0, 2);
        }).thenExecuteAfter(30, () -> {
            helper.assertTrue(!foot.shows(of, of.part("raw")) && !foot.shows(of, of.part("gun")) && !foot.shows(of, of.part("ring")), "all are gone");
            near(helper, place(foot, later[0]), new Vec3(4.5, 0, 0), "and nothing holds them up any more");
        }).thenSucceed();
    }

    /** One answer that took 200 ms: we know it at once, and the game's own number is what it would be without us. */
    @GameTest(template = "empty", batch = "machine_delay")
    public static void howFarAwayAPlayerIsIsKnownFromTheFirstAnswer(GameTestHelper helper) throws ReflectiveOperationException {
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(helper.getLevel());
        whenOver(helper, () -> helper.getLevel().getServer().getPlayerList().remove(player));
        helper.assertTrue(Delay.of(player.connection).equals(Delay.UNKNOWN) && player.connection.latency() == 0, "nothing is known yet");
        long asked = Util.getMillis() - 200;
        for (Map.Entry<String, Object> is : Map.<String, Object>of("keepAlivePending", true, "keepAliveChallenge", 7L, "keepAliveTime", asked).entrySet()) {
            Field field = ServerCommonPacketListenerImpl.class.getDeclaredField(is.getKey());   // else it takes the game 15 seconds to ask
            field.setAccessible(true);
            field.set(player.connection, is.getValue());
        }
        player.connection.handleKeepAlive(new ServerboundKeepAlivePacket(7));
        long most = Util.getMillis() - asked;
        Delay ours = Delay.of(player.connection);
        helper.assertTrue(ours.answers() == 1 && ours.ms() >= 200 && ours.ms() <= most, "ours is " + ours);
        helper.assertTrue(player.connection.latency() >= 50 && player.connection.latency() <= most / 4, "the game's is " + player.connection.latency());
        helper.succeed();
    }

    /** A table that turns, and before it in the list a block that is there from heat 1 on. The table goes at heat 2. */
    private static final String TABLE = """
        {"foot": [0, 0, 0], "parts": [
          {"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
          {"name": "heat", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [0, 1, 0], "slide": [0, 2]},
          {"name": "block", "parent": "base", "mesh": "base", "hinge": [8, 0, 0]},
          {"name": "table", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [0, 1, 0], "turn": [-180, 180]}],
         "boxes": [{"part": "block", "from": [8, 0, -1], "to": [9, 1, 1]}, {"part": "table", "from": [-4, 0, -4], "to": [4, 1, 4]}],
         "shown": {"block": ["heat", 1], "table": ["heat", 0, 2]}}""";

    /** Others hear of the right part also while one before it in the list is not there, and when that one comes. */
    @GameTest(template = "empty", batch = "machine_told_shown", timeoutTicks = 200)
    public static void whoRidesIsToldOnTheirPartWhileAnotherIsHidden(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MachineFootEntity ground = machine(helper);
        ResourceLocation id = ID.withSuffix("_table");
        Machines.learn(id, TABLE, "");
        MachineFootEntity foot = foot(level, ground.getBlockPos().offset(0, 0, 14), id);
        Machine of = Machines.get(level, id);
        ArmorStand one = someone(helper, foot, new Vec3(2.5, 2, 0));
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(level);
        whenOver(helper, () -> level.getServer().getPlayerList().remove(player));
        player.setNoGravity(true);
        Runnable along = () -> {
            player.setPos(one.position());
            player.setOnGround(true);
        };
        Runnable told = () -> {
            along.run();
            for (LivingEntity who : List.of(one, player)) {
                MachineRiders.Place place = MachineRiders.now(who);
                Vec3 there = place == null ? null : MachineRiders.world(level, place);
                helper.assertTrue(there != null && place.part() == 1 && there.distanceTo(who.position()) < 0.2, who + " is told at " + place + ", which is " + there);
            }
        };
        helper.startSequence().thenExecuteAfter(15, () -> foot.send(of, "table", 90, 1)).thenExecuteFor(5, along).thenExecuteFor(20, told).thenExecute(() -> foot.send(of, "heat", 1, 1)).thenExecuteFor(20, told).thenExecute(() -> {
            helper.assertTrue(foot.shows(of, of.part("block")), "the block must be there by now");
            foot.send(of, "heat", 2, 1);
        }).thenExecuteFor(6, along).thenExecute(() -> helper.assertTrue(!foot.shows(of, of.part("table")) && MachineRiders.now(one) == null && MachineRiders.now(player) == null, "with the table their ride is over")).thenSucceed();
    }

    /** A machine that is just there in the next tick waits its second like any other before anybody is put aside. */
    @GameTest(template = "empty", batch = "machine_leap", timeoutTicks = 100)
    public static void aLeapWaitsItsSecondToo(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        ResourceLocation leap = block("leap", "[5, 0, -1]", "[7, 2, 1]", -10, 0);
        MachineFootEntity far = foot(level, foot.getBlockPos().offset(0, 0, 9), leap);
        ArmorStand one = someone(helper, foot, new Vec3(-4, 0, 9));
        helper.startSequence().thenExecuteAfter(5, () -> helper.assertTrue(far.send(Machines.get(level, leap), "block", -10, 10), "it must leap")).thenExecuteAfter(15, () -> {
            helper.assertTrue(far.waiting() && under(far, "block") > -0.01, "it must wait, not stand at " + under(far, "block"));
            near(helper, place(foot, one), new Vec3(-4, 0, 9), "nobody is put aside before their second is over");
        }).thenExecuteAfter(20, () -> {
            helper.assertTrue(under(far, "block") < -9.99, "then it must be there, not at " + under(far, "block"));
            helper.assertTrue(place(foot, one).distanceTo(new Vec3(-4, 0, 9)) > 0.5 && Math.abs(place(foot, one).y) < 0.05, "they must be beside it, not at " + place(foot, one));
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
        foot(level, foot.getBlockPos().offset(-4, 0, 10), block("roof", "[9, 12, -11]", "[11, 14, -9]", 0, 0));
        ArmorStand one = someone(helper, foot, new Vec3(6, 0, 0));
        helper.startSequence().thenExecuteAfter(5, () -> send(helper, foot, "press", -2.9, 0.1)).thenExecuteAfter(100, () -> {
            helper.assertTrue(Math.abs(foot.joints().at("press", level.getGameTime()) + 2.9) < 1e-6, "it must come down in the end");
            near(helper, place(foot, one), new Vec3(6, 14, 0), "on the machine on top of the stone");
        }).thenSucceed();
    }

    /** There is no place anywhere: the press waits on and presses nobody. Then a room opens near by, and it goes on. */
    @GameTest(template = "empty", batch = "machine_sealed", timeoutTicks = 400)
    public static void withoutAnyPlaceItWaitsUntilThereIsOne(GameTestHelper helper) {
        waitsForARoom(helper, false);
    }

    private static void waitsForARoom(GameTestHelper helper, boolean shaft) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        shutIn(level, foot, -8, 13);
        BlockPos under = foot.getBlockPos().offset(6, 0, 0);
        whenOver(helper, () -> BlockPos.betweenClosed(under.above(14), under.above(72)).forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)));
        BlockPos.betweenClosed(under.above(14), under.above(72)).forEach(p -> level.setBlock(p, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS));
        if (shaft) {   // open to the air far below
            BlockPos.betweenClosed(under.offset(3, -8, -1), under.offset(5, 6, 1)).forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
        }
        ArmorStand one = someone(helper, foot, new Vec3(6, 0, 0));
        helper.startSequence().thenExecuteAfter(5, () -> send(helper, foot, "press", -2.9, 0.1)).thenExecuteAfter(120, () -> {
            helper.assertTrue(foot.waiting() && under(foot, "press") > -2.2, "it must still wait");
            near(helper, place(foot, one), new Vec3(6, 0, 0), "nobody may move them");
            BlockPos.betweenClosed(under.offset(-1, 0, 3), under.offset(1, 2, 5)).forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
        }).thenExecuteAfter(70, () -> {
            helper.assertTrue(Math.abs(foot.joints().at("press", level.getGameTime()) + 2.9) < 1e-6, "now it must come down");
            Vec3 at = place(foot, one);
            helper.assertTrue(at.z > 2.5 && Math.abs(at.y) < 0.05 && one.isAlive() && one.getHealth() == one.getMaxHealth(), "they must be in the room, not at " + at);
        }).thenSucceed();
    }

    /** Whether somebody is in a box, given by its middle, half its sizes and its height, all from the middle of the first foot. */
    private static void notIn(GameTestHelper helper, Vec3 is, double least, double most, double z, double half, double top, String what) {
        boolean in = is.x + 0.25 > least + 0.03 && is.x - 0.25 < most - 0.03 && Math.abs(is.z - z) < half + 0.22 && is.y < top - 0.03 && is.y > -1;
        helper.assertTrue(!in, "in " + what + " from " + least + " to " + most + ", at " + is);
    }

    /** Two rams go the same way. One person is between them, the other between the second and a wall. If only that ram stopped, the first one would run into the first person. */
    private static void together(GameTestHelper helper, boolean firstOneFirst) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        BlockPos at = foot.getBlockPos().offset(0, 0, -8);
        ResourceLocation first = block("first", "[-3, 0, -1.5]", "[0, 3, 1.5]", 0, 2), second = block("second", "[0.5, 0, -1.5]", "[6, 3, 1.5]", 0, 2);
        MachineFootEntity[] rams = new MachineFootEntity[2];
        for (int k : firstOneFirst ? new int[] {0, 1} : new int[] {1, 0}) {
            rams[k] = foot(level, at.offset(0, 0, k), k == 0 ? first : second);
            float back = -k;
            write(rams[k], tag -> tag.putFloat("shift_z", back));   // two feet, but the same line
        }
        BlockPos.betweenClosed(at.offset(7, 0, -1), at.offset(7, 3, 1)).forEach(p -> level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState()));
        ArmorStand between = someone(helper, foot, new Vec3(0.25, 0, -8)), last = someone(helper, foot, new Vec3(6.25, 0, -8));
        helper.startSequence().thenExecuteAfter(5, () -> {
            for (int k = 0; k < 2; k++) {
                helper.assertTrue(rams[k].send(Machines.get(level, k == 0 ? first : second), "block", 2, 0.2), "it must slide");
            }
        }).thenExecuteFor(120, () -> {
            double a = under(rams[0], "block"), b = under(rams[1], "block");
            for (ArmorStand one : new ArmorStand[] {between, last}) {
                notIn(helper, place(foot, one), -3 + a, a, -8, 1.5, 3, "the first ram");
                notIn(helper, place(foot, one), 0.5 + b, 6 + b, -8, 1.5, 3, "the second ram");
            }
        }).thenExecute(() -> {
            helper.assertTrue(under(rams[0], "block") > 1.999 && under(rams[1], "block") > 1.999, "both must arrive, not stand at " + under(rams[0], "block") + " and " + under(rams[1], "block"));
            helper.assertTrue(between.isAlive() && last.isAlive() && between.getHealth() == between.getMaxHealth() && last.getHealth() == last.getMaxHealth(), "hurt");
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "machine_together", timeoutTicks = 300)
    public static void twoMachinesAtTheSamePeopleGoTogetherOrNotAtAll(GameTestHelper helper) {
        together(helper, true);
    }

    @GameTest(template = "empty", batch = "machine_together_2", timeoutTicks = 300)
    public static void alsoIfTheOtherOneWasThereFirst(GameTestHelper helper) {
        together(helper, false);
    }

    /** One machine would leap into a hole that is shut on all sides. It must not keep others from finding a place for whoever is in their way. */
    @GameTest(template = "empty", batch = "machine_fair", timeoutTicks = 400)
    public static void whoFindsNoPlaceLeavesTheSearchToOthers(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        shutIn(level, foot, -8, 13);
        BlockPos under = foot.getBlockPos().offset(6, 0, 0);
        whenOver(helper, () -> BlockPos.betweenClosed(under.above(14), under.above(72)).forEach(p -> level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)));
        BlockPos.betweenClosed(under.above(14), under.above(72)).forEach(p -> level.setBlock(p, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS));
        ResourceLocation leap = block("leap", "[5, 0, -1]", "[7, 2, 1]", 0, 10), ram = block("ram", "[0.5, 0, -1]", "[1, 3, 1]", 0, 4), wall = block("wall", "[-1, 0, -1]", "[-0.5, 3, 1]", 0, 0);
        write(foot, tag -> tag.putString("machine", leap.toString()));
        foot.send(Machines.get(level, leap), "block", 10, 1000);
        MachineFootEntity moves = foot(level, foot.getBlockPos().offset(-9, 0, -9), ram);
        foot(level, foot.getBlockPos().offset(-6, 0, -9), wall);
        ArmorStand sealed = someone(helper, foot, new Vec3(6, 0, 0)), free = someone(helper, foot, new Vec3(-7.5, 0, -9));
        // In the first ticks it is out of the hole; from there it leaps back.
        helper.startSequence().thenExecuteAfter(5, () -> {
            helper.assertTrue(foot.send(Machines.get(level, leap), "block", 0, 10), "it must leap");
            helper.assertTrue(moves.send(Machines.get(level, ram), "block", 4, 0.05), "it must slide");
        }).thenExecuteAfter(130, () -> {
            near(helper, place(foot, sealed), new Vec3(6, 0, 0), "nobody may move them");
            helper.assertTrue(foot.waiting() && under(foot, "block") > 9.99, "it must wait outside, not at " + under(foot, "block"));
            helper.assertTrue(under(moves, "block") > 3.99, "the other machine must find a place for who is in its way, but it stands at " + under(moves, "block"));
            helper.assertTrue(free.isAlive() && free.getHealth() == free.getMaxHealth(), "hurt");
        }).thenSucceed();
    }

    /** They jump from a sled that then slides two blocks in one tick. They go along in the air, but not through a wall that is a machine. */
    @GameTest(template = "empty", batch = "machine_jump_wall", timeoutTicks = 200)
    public static void whoJumpsIsNotTakenThroughAnotherMachine(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        foot(level, foot.getBlockPos().offset(-8, 0, 6), block("jump_wall", "[2.8, 1.2, -1.5]", "[3.2, 5, 1.5]", 0, 0));   // from -5.2 to -4.8
        ArmorStand one = someone(helper, foot, new Vec3(-6, 1.05, 6));
        helper.startSequence().thenExecuteAfter(10, () -> {
            near(helper, place(foot, one), new Vec3(-6, 1, 6), "on the sled");
            one.setDeltaMovement(0, 0.42, 0);
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(place(foot, one).y > 1.4 && !one.onGround(), "they must be in the air, at " + place(foot, one));
            send(helper, foot, "sled", 2, 2);
        }).thenExecuteFor(30, () -> {
            Vec3 is = place(foot, one);
            helper.assertTrue(is.x < -5.2 - 0.22 || is.y < 0.1, "through or in the wall, at " + is);
        }).thenSucceed();
    }

    /** A ship flies at 19 blocks a second, and a ram pushes somebody along its deck the way it flies. They stay right before the ram, as on a ship at rest. */
    @GameTest(template = "empty", batch = "machine_fast_ship", timeoutTicks = 200)
    public static void aFastShipDoesNotAddToAPush(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ServerLevel level = helper.getLevel();
        ResourceLocation ram = block("ram", "[0.5, 0, -1]", "[1, 3, 1]", 0, 4);
        write(foot, tag -> tag.putString("machine", ram.toString()));
        ServerSubLevel ship = ModuleGameTests.launch(helper, foot.getBlockPos());
        MachineFootEntity aboard = (MachineFootEntity) level.getBlockEntity(ship.getPlot().getCenterBlock());
        long id = SubLevelAdapter.anchorOf(level, aboard.getBlockPos()).subLevelId();
        ArmorStand one = someone(helper, foot, new Vec3(1.5, 0.05, 0));
        double[] most = new double[1];
        helper.startSequence().thenExecute(() -> {
            double mass = ship.getMassTracker().getMass();
            helper.assertTrue(SubLevelAdapter.applyImpulse(level, id, Vec3.ZERO, new Vec3(19 * mass, 5 * mass, 0)), "it must fly");
        }).thenExecuteAfter(4, () -> {
            one.setPos(world(aboard, new Vec3(1.5, 0.05, 0)));
            helper.assertTrue(aboard.send(Machines.get(level, ram), "block", 1.5, 0.1), "it must slide");
        }).thenExecuteFor(18, () -> {
            double gap = aboardAt(aboard, one).x - 0.25 - 1 - under(aboard, "block");
            helper.assertTrue(gap > -0.12, "in the ram by " + -gap);
            if (under(aboard, "block") > 0.4) {   // from here on it touches them
                most[0] = Math.max(most[0], gap);
            }
        }).thenExecute(() -> {
            helper.assertTrue(under(aboard, "block") > 1.4, "it must have pushed, not stand at " + under(aboard, "block"));
            helper.assertTrue(most[0] < 0.2, "pushed " + most[0] + " too far, at " + aboardAt(aboard, one));
        }).thenSucceed();
    }

    /** From the middle of a foot aboard, as its ship lies. */
    private static Vec3 aboardAt(MachineFootEntity foot, ArmorStand one) {
        SubLevelAdapter.Frame ship = SubLevelAdapter.frameOf(foot.getLevel(), foot.getBlockPos(), false);
        Vector3d at = ship.turn().conjugate(new Quaterniond()).transform(new Vector3d(one.getX() - ship.corner().x, one.getY() - ship.corner().y, one.getZ() - ship.corner().z));
        return new Vec3(at.x - 0.5, at.y, at.z - 0.5);
    }

    static Vec3 world(MachineFootEntity foot, Vec3 at) {
        SubLevelAdapter.Frame ship = SubLevelAdapter.frameOf(foot.getLevel(), foot.getBlockPos(), false);
        Vector3d v = ship.turn().transform(new Vector3d(at.x + 0.5, at.y, at.z + 0.5));
        return ship.corner().add(v.x, v.y, v.z);
    }

    /** A gun asks before the shot whether its kick has room for everybody about it. */
    @GameTest(template = "empty", batch = "machine_kick", timeoutTicks = 100)
    public static void aGunHearsBeforeTheShotThatSomebodyIsInTheWay(GameTestHelper helper) {
        MachineFootEntity foot = machine(helper);
        ArmorStand one = someone(helper, foot, new Vec3(6, 0, 0));
        helper.startSequence().thenExecuteAfter(5, () -> {
            helper.assertTrue(!foot.mayKick("press", -2.9), "it would press them");
            helper.assertTrue(foot.mayKick("press", -1), "so far it does not touch them");
            helper.assertTrue(Math.abs(under(foot, "press")) < 1e-6 && !foot.waiting(), "to ask must move nothing");
            one.setPos(one.position().add(0, 0, 4));
            helper.assertTrue(foot.mayKick("press", -2.9), "now there is room");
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
