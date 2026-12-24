package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.whenOver;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.module.Machine;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.MachineGuns;
import dev.projectneutron.neutron.module.MachineOrders;
import dev.projectneutron.neutron.module.MachineRacks;
import dev.projectneutron.neutron.module.Machines;
import dev.projectneutron.neutron.net.NeutronMachinesPayload;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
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
    /** A hook on an arm takes a shell from a rack beside it or from a store below, or brings one from below to the rack. */
    private static final String CRANE_MACHINE = """
        {"foot": [0, 0, 0], "parts": [
          {"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
          {"name": "arm", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [1, 0, 0], "slide": [0, 4]},
          {"name": "hook", "parent": "arm", "mesh": "base", "hinge": [0, 0, 0], "axis": [0, 1, 0], "slide": [-3, 0]}],
         "things": [{"name": "rack shell", "mesh": "base", "faces": 1, "at": [4, 0, 0]}, {"name": "store shell", "mesh": "base", "faces": 1, "at": [0, -3, 0]}]}""";
    private static final String CRANE_MOVES = """
        {"format": 1, "machine": "gametest_crane", "rest": {"arm": 0, "hook": 0}, "sequences": {
          "from rack": {"length": 14, "steps": [{"name": "all", "start": 0, "length": 14, "moves": [
              {"joint": "arm", "from": 0, "to": 4, "start": 0, "length": 5, "curve": "ease"}, {"joint": "arm", "from": 4, "to": 0, "start": 6, "length": 5, "curve": "ease"}],
              "marks": [{"name": "taken", "at": 6, "node": "hook", "server": true}, {"name": "in", "at": 12, "node": "hook", "server": true}]}],
            "carried": {"rack shell": [{"by": "base", "at": 0}, {"by": "hook", "at": 5}, {"by": null, "at": 12}]}},
          "from store": {"length": 14, "steps": [{"name": "all", "start": 0, "length": 14, "moves": [
              {"joint": "hook", "from": 0, "to": -3, "start": 0, "length": 5, "curve": "ease"}, {"joint": "hook", "from": -3, "to": 0, "start": 6, "length": 5, "curve": "ease"}],
              "marks": [{"name": "in", "at": 12, "node": "hook", "server": true}]}],
            "carried": {"store shell": [{"by": "base", "at": 0}, {"by": "hook", "at": 5}, {"by": null, "at": 12}]}},
          "refill": {"length": 20, "steps": [{"name": "all", "start": 0, "length": 20, "moves": [
              {"joint": "hook", "from": 0, "to": -3, "start": 0, "length": 4, "curve": "ease"}, {"joint": "hook", "from": -3, "to": 0, "start": 4, "length": 4, "curve": "ease"},
              {"joint": "arm", "from": 0, "to": 4, "start": 8, "length": 4, "curve": "ease"}, {"joint": "arm", "from": 4, "to": 0, "start": 14, "length": 4, "curve": "ease"}],
              "marks": [{"name": "set down", "at": 13, "node": "hook", "server": true}]}],
            "carried": {"store shell": [{"by": "base", "at": 0}, {"by": "hook", "at": 4}, {"by": "base", "at": 12}]}}},
         "needs": [{"to move": "arm", "joint": "hook", "at": 0}, {"to move": "hook", "joint": "arm", "at": 0}]}""";

    private static MachineFootEntity crane(ServerLevel level, BlockPos at, CompoundTag saved) {
        return foot(level, at, tag -> tag.merge(saved).putString("machine", CRANE.toString()));
    }

    private static BlockPos craneAt(GameTestHelper helper) {
        BlockPos at = place(helper);
        Machines.learn(CRANE, CRANE_MACHINE, CRANE_MOVES);
        MachineRacks.learn(CRANE, "{\"deck\": {\"filled\": \"set down\", \"emptied\": \"taken\"}}");
        MachineOrders.learn(CRANE, "{\"load\": [\"from rack\", \"from store\"]}");
        return at;
    }

    /** The shells one sees, as places counted from the machine. */
    private static List<Vec3> shells(ServerLevel level, MachineFootEntity foot) {
        Machine of = Machines.get(level, CRANE);
        double now = level.getGameTime();
        Matrix4f[] places = foot.placesAt(of, now);
        Matrix4f home = new Matrix4f(places[of.part("base")]).invertAffine();
        return foot.thingsAt(places, now).values().stream().map(m -> new Matrix4f(home).mul(m)).map(m -> new Vec3(m.m30(), m.m31(), m.m32())).toList();
    }

    private static void lies(GameTestHelper helper, MachineFootEntity foot, boolean there, String when) {
        List<Vec3> shells = shells(helper.getLevel(), foot);
        helper.assertTrue(there ? shells.size() == 1 && shells.getFirst().distanceTo(new Vec3(4, 0, 0)) < 1e-3 : shells.isEmpty(), when + ": " + shells);
        helper.assertTrue(foot.full().equals(there ? Set.of("deck") : Set.of()), when + ", full: " + foot.full());
    }

    /** Refilled, saved and loaded, emptied once, and then the same order takes from the store. */
    @GameTest(template = "empty", batch = "machine_rack", timeoutTicks = 300)
    public static void aRackRemembersItsShellAndGivesItOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = craneAt(helper);
        MachineFootEntity[] foot = {crane(level, at, new CompoundTag())};
        helper.startSequence().thenExecuteAfter(2, () -> {
            lies(helper, foot[0], false, "a new rack");
            helper.assertTrue(foot[0].start("refill"), "it must fill: " + foot[0].hinders("refill"));
            helper.assertFalse(foot[0].start("load"), "one thing at a time");
        }).thenExecuteAfter(16, () -> {
            helper.assertFalse(foot[0].clock().idle(), "the arm is still on its way back");
            lies(helper, foot[0], true, "set down, and drawn once");
            CompoundTag saved = foot[0].saveWithoutMetadata(level.registryAccess());
            foot[0] = crane(level, at, saved);
            lies(helper, foot[0], true, "loaded in the middle");
        }).thenExecuteAfter(8, () -> {
            helper.assertTrue(foot[0].clock().idle() && !foot[0].start("refill"), "it is over, and the rack is full");
            foot[0] = crane(level, at, foot[0].saveWithoutMetadata(level.registryAccess()));
            lies(helper, foot[0], true, "loaded at rest");
            CompoundTag told = foot[0].getUpdateTag(level.registryAccess());
            helper.assertTrue(told.getList("emptiers", 8).toString().contains("from rack"), "players must hear of it: " + told);
            helper.assertTrue(foot[0].start("load") && foot[0].clock().sequence().equals("from rack"), "the rack comes first");
        }).thenExecuteAfter(3, () -> lies(helper, foot[0], true, "not taken yet")).thenExecuteAfter(5, () -> {
            helper.assertTrue(foot[0].full().isEmpty() && shells(level, foot[0]).size() == 1, "one shell, on the hook: " + shells(level, foot[0]));
            foot[0] = crane(level, at, foot[0].saveWithoutMetadata(level.registryAccess()));
            helper.assertTrue(foot[0].full().isEmpty() && shells(level, foot[0]).size() == 1, "loaded again, still one: " + shells(level, foot[0]));
        }).thenExecuteAfter(10, () -> {
            lies(helper, foot[0], false, "taken");
            helper.assertTrue(foot[0].hinders("from rack").equals("deck is empty"), "there is none left");
            helper.assertTrue(foot[0].start("load") && foot[0].clock().sequence().equals("from store"), "so the store is next");
        }).thenSucceed();
    }

    /** It keeps its shell when it comes aboard, and gives it there. */
    @GameTest(template = "empty", batch = "machine_rack_aboard", timeoutTicks = 1200)
    public static void aFullRackComesAboard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(0, 60, 0));
        whenOver(helper, () -> level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState()));
        craneAt(helper);
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> foot[0] = crane(level, at, new CompoundTag())).thenExecuteAfter(2, () -> helper.assertTrue(foot[0].start("refill"), "it must fill")).thenExecuteAfter(25, () -> {
            lies(helper, foot[0], true, "on the ground");
            ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, at, List.of(at), new BoundingBox3i(at.getX(), at.getY(), at.getZ(), at.getX(), at.getY(), at.getZ())));
            foot[0] = (MachineFootEntity) level.getBlockEntity(ship.getPlot().getCenterBlock());
            lies(helper, foot[0], true, "aboard");
        }).thenExecuteAfter(5, () -> helper.assertTrue(foot[0].start("load") && foot[0].clock().sequence().equals("from rack"), "it must give it: " + foot[0].hinders("load"))).thenExecuteAfter(20, () -> {
            lies(helper, foot[0], false, "given");
            helper.assertTrue(foot[0].clock().idle() && foot[0].start("refill"), "and it can be filled there");
        }).thenExecuteAfter(25, () -> lies(helper, foot[0], true, "filled aboard")).thenSucceed();
    }

    /** A rack file that cannot be used must not make shells free, whether it breaks before the start or in the middle. A later one that is good again finds the rack as it was. */
    @GameTest(template = "empty", batch = "machine_rack_refused", timeoutTicks = 200)
    public static void aRefusedRackFileGivesNoShell(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = craneAt(helper);
        Runnable breaks = () -> MachineRacks.learn(CRANE, "{\"deck\": {\"filled\": \"set down\", \"emptied\": \"typo\"}}");
        breaks.run();
        MachineFootEntity[] foot = {crane(level, at, new CompoundTag())};
        helper.startSequence().thenExecuteAfter(2, () -> {
            helper.assertTrue(!foot[0].start("load") && !foot[0].start("from rack") && foot[0].hinders("from rack").contains("machine_racks"), "it must not run: " + foot[0].hinders("load"));
            craneAt(helper);
            foot[0] = crane(level, at, fullDeck());
            helper.assertTrue(foot[0].start("load"), "good again: " + foot[0].hinders("load"));
        }).thenExecuteAfter(3, breaks).thenExecuteAfter(15, () -> {
            helper.assertTrue(foot[0].clock().idle() && foot[0].full().equals(Set.of("deck")), "nobody took it: " + foot[0].full());
            craneAt(helper);
        }).thenExecuteAfter(2, () -> lies(helper, foot[0], true, "and there it is")).thenSucceed();
    }

    private static CompoundTag fullDeck() {
        CompoundTag tag = new CompoundTag();
        ListTag full = new ListTag();
        full.add(StringTag.valueOf("deck"));
        tag.put("full", full);
        return tag;
    }

    /** A player hears late that the rack is empty: the shell on the hook, and then in the gun, is not back on deck meanwhile. */
    @GameTest(template = "empty", batch = "machine_rack_late", timeoutTicks = 200)
    public static void aTakenShellIsNotSeenOnDeckAgain(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = craneAt(helper);
        MachineFootEntity[] foot = {crane(level, at, fullDeck())};
        helper.startSequence().thenExecuteAfter(2, () -> helper.assertTrue(foot[0].start("from rack"), "it must run")).thenExecuteAfter(9, () -> {
            helper.assertTrue(foot[0].full().isEmpty(), "it is taken");
            foot[0] = crane(level, at, foot[0].saveWithoutMetadata(level.registryAccess()).merge(fullDeck()));      // what somebody knows who has not heard of it yet
            List<Vec3> shells = shells(level, foot[0]);
            helper.assertTrue(shells.size() == 1 && shells.getFirst().distanceTo(new Vec3(4, 0, 0)) > 0.1, "one, on the hook: " + shells);
        }).thenExecuteAfter(4, () -> helper.assertTrue(!foot[0].clock().idle() && shells(level, foot[0]).isEmpty(), "in the gun: " + shells(level, foot[0]))).thenSucceed();
    }

    /** Whoever is here already hears of the feet anew after a reload, behind the files, and then sees the same as somebody who comes later. */
    @GameTest(template = "empty", batch = "machine_rack_reload", timeoutTicks = 200)
    public static void afterAReloadPlayersHearOfTheRacksAgain(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = craneAt(helper);
        MachineFootEntity foot = crane(level, at, fullDeck());
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(level);
        player.setGameMode(GameType.SPECTATOR);
        player.teleportTo(at.getX() + 0.5, at.getY() + 3, at.getZ() + 0.5);
        EmbeddedChannel wire = (EmbeddedChannel) player.connection.getConnection().channel();
        helper.startSequence().thenWaitUntil(() -> {
            // As a client does. Without it the game sends one batch of chunks and then no more, and whether this one was ready in time is chance.
            player.connection.chunkSender.onChunkBatchReceivedByClient(64);
            helper.assertTrue(level.getChunkSource().chunkMap.getPlayers(new ChunkPos(at), false).contains(player), "the player must be sent the chunk");
        }).thenExecuteAfter(2, () -> {
            heard(wire, at);
            Machines.learn(CRANE, CRANE_MACHINE, CRANE_MOVES.replace("from rack", "off the deck"));
            MachineRacks.learn(CRANE, "{\"deck\": {\"filled\": \"set down\", \"emptied\": \"taken\"}}");
            Machines.onDatapackSync(new OnDatapackSyncEvent(level.getServer().getPlayerList(), null));
        }).thenExecuteAfter(3, () -> {
            String late = foot.getUpdateTag(level.registryAccess()).toString();
            List<String> heard = heard(wire, at);
            helper.assertTrue(late.contains("off the deck") && heard.equals(List.of("files", late)), "somebody new hears " + late + ", somebody here " + heard);
            level.getServer().getPlayerList().remove(player);
        }).thenSucceed();
    }

    /** What has gone to a player since the last look: files of machines, and the tag of the foot there. */
    private static List<String> heard(EmbeddedChannel wire, BlockPos foot) {
        wire.flushOutbound();
        return Stream.generate(wire::<Object>readOutbound).takeWhile(Objects::nonNull)
            .flatMap(m -> m instanceof ClientboundBundlePacket many ? StreamSupport.stream(many.subPackets().spliterator(), false) : Stream.of(m))
            .map(m -> m instanceof ClientboundCustomPayloadPacket own && own.payload() instanceof NeutronMachinesPayload ? "files" : m instanceof ClientboundBlockEntityDataPacket one && one.getPos().equals(foot) ? one.getTag().toString() : "")
            .filter(m -> !m.isEmpty()).distinct().toList();
    }

    private static final ResourceLocation BATTERY = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "gametest_battery");
    /** The same crane with a gun, and a house that stands back as long as the gun is loaded. */
    private static final String BATTERY_MACHINE = CRANE_MACHINE.replace("\"slide\": [-3, 0]}]", """
        "slide": [-3, 0]},
          {"name": "house", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [0, 0, 1], "slide": [0, 2]},
          {"name": "barrel", "parent": "base", "mesh": "base", "hinge": [0, 0.5, 0], "axis": [1, 0, 0], "slide": [-2, 0]}],
         "points": [{"name": "breech", "part": "barrel", "at": [0, 0.5, 0]}, {"name": "muzzle", "part": "barrel", "at": [3, 0.5, 0]}]""");
    private static final String BATTERY_MOVES = """
        {"format": 1, "machine": "gametest_battery", "rest": {"arm": 0, "hook": 0, "house": 0, "barrel": 0}, "sequences": {
          "from rack": {"length": 18, "steps": [{"name": "all", "start": 0, "length": 18, "moves": [
              {"joint": "arm", "from": 0, "to": 4, "start": 0, "length": 5, "curve": "ease"}, {"joint": "arm", "from": 4, "to": 0, "start": 6, "length": 5, "curve": "ease"},
              {"joint": "house", "from": 0, "to": 2, "start": 13, "length": 4, "curve": "ease"}],
              "marks": [{"name": "taken", "at": 6, "node": "hook", "server": true}, {"name": "in", "at": 12, "node": "hook", "server": true}]}],
            "carried": {"rack shell": [{"by": "base", "at": 0}, {"by": "hook", "at": 5}, {"by": null, "at": 12}]}},
          "from store": {"length": 18, "steps": [{"name": "all", "start": 0, "length": 18, "moves": [
              {"joint": "hook", "from": 0, "to": -3, "start": 0, "length": 5, "curve": "ease"}, {"joint": "hook", "from": -3, "to": 0, "start": 6, "length": 5, "curve": "ease"},
              {"joint": "house", "from": 0, "to": 2, "start": 13, "length": 4, "curve": "ease"}],
              "marks": [{"name": "in", "at": 12, "node": "hook", "server": true}]}],
            "carried": {"store shell": [{"by": "base", "at": 0}, {"by": "hook", "at": 5}, {"by": null, "at": 12}]}},
          "refill": {"length": 20, "steps": [{"name": "all", "start": 0, "length": 20, "moves": [
              {"joint": "hook", "from": 0, "to": -3, "start": 0, "length": 4, "curve": "ease"}, {"joint": "hook", "from": -3, "to": 0, "start": 4, "length": 4, "curve": "ease"},
              {"joint": "arm", "from": 0, "to": 4, "start": 8, "length": 4, "curve": "ease"}, {"joint": "arm", "from": 4, "to": 0, "start": 14, "length": 4, "curve": "ease"}],
              "marks": [{"name": "set down", "at": 13, "node": "hook", "server": true}]}],
            "carried": {"store shell": [{"by": "base", "at": 0}, {"by": "hook", "at": 4}, {"by": "base", "at": 12}]}},
          "fire": {"after": "from store", "length": 16, "steps": [{"name": "off", "start": 0, "length": 16, "marks": [{"name": "shot", "at": 2, "node": "barrel", "server": true}], "moves": [
              {"joint": "barrel", "from": 0, "to": -2, "start": 2, "length": 2, "curve": "brake 2"}, {"joint": "barrel", "from": -2, "to": 0, "start": 4, "length": 8, "curve": "ease"},
              {"joint": "house", "from": 2, "to": 0, "start": 12, "length": 4, "curve": "ease"}]}]}},
         "needs": [{"to move": "arm", "joint": "hook", "at": 0}, {"to move": "hook", "joint": "arm", "at": 0}]}""";

    /** The point of a rack: the gun is loaded and the rack full at once, so the second shot comes soon. Refilling begins from "loaded", with the house standing back, and leaves the gun as it is. */
    @GameTest(template = "empty", batch = "machine_rack_battery", timeoutTicks = 1200)
    public static void aLoadedBatteryRefillsItsRackAndFiresTwice(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(0, 60, 0)), wall = at.east(12);
        whenOver(helper, () -> List.of(at, wall).forEach(block -> level.setBlockAndUpdate(block, Blocks.AIR.defaultBlockState())));
        batteryFiles();
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> {
            level.setBlockAndUpdate(wall, Blocks.BEDROCK.defaultBlockState());
            foot[0] = foot(level, at, tag -> tag.putString("machine", BATTERY.toString()));
        }).thenExecuteAfter(2, () -> runs(helper, foot[0], "load", "from store")).thenExecuteAfter(22, () -> {
            holds(helper, foot[0], true, false, "loaded from the store");
            runs(helper, foot[0], "refill", "refill");
            helper.assertFalse(foot[0].start("fire"), "the refill ends first");
        }).thenExecuteAfter(24, () -> {
            holds(helper, foot[0], true, true, "loaded, and the rack full");
            helper.assertFalse(foot[0].start("load"), "it is loaded");
            runs(helper, foot[0], "fire", "fire");
        }).thenExecuteAfter(20, () -> {
            holds(helper, foot[0], false, true, "after the first shot");
            runs(helper, foot[0], "load", "from rack");
        }).thenExecuteAfter(22, () -> {
            holds(helper, foot[0], true, false, "loaded from the rack");
            runs(helper, foot[0], "fire", "fire");
        }).thenExecuteAfter(20, () -> {
            holds(helper, foot[0], false, false, "after the second shot");
            runs(helper, foot[0], "load", "from store");
        }).thenSucceed();
    }

    /** The rack's file breaks, the mark that empties it passes, and the file is good again before the gun is loaded, with a save in between. Neither gun nor rack may have changed, and the next run counts. */
    @GameTest(template = "empty", batch = "machine_rack_spoiled", timeoutTicks = 300)
    public static void aFileRepairedInTheMiddleOfARunGivesNoSecondShell(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        whenOver(helper, () -> level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState()));
        batteryFiles();
        MachineFootEntity[] foot = {foot(level, at, tag -> tag.merge(fullDeck()).putString("machine", BATTERY.toString()))};
        helper.startSequence().thenExecuteAfter(2, () -> runs(helper, foot[0], "load", "from rack"))
            .thenExecuteAfter(4, () -> MachineRacks.learn(BATTERY, "{\"deck\": {\"filled\": \"set down\", \"emptied\": \"typo\"}}")).thenExecuteAfter(4, () -> {
                batteryFiles();
                CompoundTag saved = foot[0].saveWithoutMetadata(level.registryAccess());
                foot[0] = foot(level, at, tag -> tag.merge(saved));
                helper.assertFalse(foot[0].clock().idle(), "the gun would be loaded only now");
            }).thenExecuteAfter(14, () -> {
                helper.assertTrue(foot[0].clock().idle() && foot[0].loaded().isEmpty() && foot[0].full().equals(Set.of("deck")), "the shell lies in the rack and nowhere else: loaded " + foot[0].loaded() + ", full " + foot[0].full());
                foot[0].send(Machines.get(level, BATTERY), "house", 0, 1);
            }).thenExecuteAfter(4, () -> runs(helper, foot[0], "load", "from rack"))
            .thenExecuteAfter(22, () -> holds(helper, foot[0], true, false, "the next run counts")).thenSucceed();
    }

    private static void batteryFiles() {
        Machines.learn(BATTERY, BATTERY_MACHINE, BATTERY_MOVES);
        MachineGuns.learn(BATTERY, "{\"only\": {\"make\": 1, \"shell\": 1, \"breech\": \"breech\", \"muzzle\": \"muzzle\", \"loaded\": \"in\", \"fired\": \"shot\"}}");
        MachineRacks.learn(BATTERY, "{\"deck\": {\"filled\": \"set down\", \"emptied\": \"taken\"}}");
        MachineOrders.learn(BATTERY, "{\"load\": [\"from rack\", \"from store\"]}");
    }

    private static void runs(GameTestHelper helper, MachineFootEntity foot, String order, String sequence) {
        helper.assertTrue(foot.start(order), order + " must start: " + foot.hinders(order));
        helper.assertTrue(foot.clock().sequence().equals(sequence), order + " is done by " + foot.clock().sequence() + ", not " + sequence);
    }

    private static void holds(GameTestHelper helper, MachineFootEntity foot, boolean loaded, boolean full, String when) {
        helper.assertTrue(foot.clock().idle() && foot.loaded().isEmpty() != loaded && foot.full().isEmpty() != full, when + ": " + foot.clock().sequence() + ", loaded " + foot.loaded() + ", full " + foot.full());
        Machine of = Machines.get(helper.getLevel(), BATTERY);
        Matrix4f[] places = foot.placesAt(of, helper.getLevel().getGameTime());
        float back = new Matrix4f(places[of.part("base")]).invertAffine().mul(places[of.part("house")]).m32();
        helper.assertTrue(Math.abs(back - (loaded ? 2 : 0)) < 1e-3, when + ": the house stands " + back + " back");
    }

    /** What is broken is gone: no shell on the ground, and none in the next machine that stands there. */
    @GameTest(template = "empty", batch = "machine_rack_broken", timeoutTicks = 200)
    public static void aBrokenRackLeavesNoShell(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = craneAt(helper);
        MachineFootEntity foot = crane(level, at, fullDeck());
        helper.startSequence().thenExecuteAfter(2, () -> {
            lies(helper, foot, true, "before");
            level.destroyBlock(at, true);
        }).thenExecuteAfter(5, () -> {
            var dropped = level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(6));
            helper.assertTrue(dropped.stream().allMatch(item -> item.getItem().is(NeutronBlocks.MACHINE_FOOT.get().asItem())), "no shell may drop: " + dropped);
            dropped.forEach(ItemEntity::discard);
            lies(helper, crane(level, at, new CompoundTag()), false, "a new one there");
        }).thenSucceed();
    }
}
