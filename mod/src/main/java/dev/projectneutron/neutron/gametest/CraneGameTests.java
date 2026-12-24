package dev.projectneutron.neutron.gametest;

import static dev.projectneutron.neutron.gametest.ModuleGameTests.whenOver;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.crane.CraneTrip;
import dev.projectneutron.neutron.crane.CraneWork;
import dev.projectneutron.neutron.module.MachineLeverBlock;
import dev.projectneutron.neutron.module.MachineLeverEntity;
import dev.projectneutron.neutron.module.Machine;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.MachineGuns;
import dev.projectneutron.neutron.module.Machines;
import dev.projectneutron.neutron.net.NeutronMachinesPayload;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Matrix4f;

/** An invented crane with two grabs in the running game: it looks at a real deck, fetches, feeds, and is saved, sent and taken aboard. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CraneGameTests {
    private static final ResourceLocation CRANE = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "gametest_gantry");
    private static final String MACHINE = """
        {"foot": [0, 0, 0], "parts": [
          {"name": "base", "parent": null, "mesh": "box", "hinge": [0, 0, 0]},
          {"name": "portal", "parent": "base", "mesh": "box", "hinge": [0, 0, 4.5], "axis": [0, 0, 1], "slide": [0, 10]},
          {"name": "crab 0", "parent": "portal", "mesh": "box", "hinge": [0.5, 10, 4.5], "axis": [1, 0, 0], "slide": [-4, 4]},
          {"name": "crab 1", "parent": "portal", "mesh": "box", "hinge": [0.5, 10, 4.5], "axis": [1, 0, 0], "slide": [-4, 4]},
          {"name": "yoke 0", "parent": "crab 0", "mesh": "box", "hinge": [0.5, 9.5, 4.5], "axis": [0, 1, 0], "slide": [-9, 0]},
          {"name": "yoke 1", "parent": "crab 1", "mesh": "box", "hinge": [0.5, 9.5, 4.5], "axis": [0, 1, 0], "slide": [-9, 0]},
          {"name": "jaw 0", "parent": "yoke 0", "mesh": "box", "hinge": [0.5, 9, 4.5], "axis": [1, 0, 0], "slide": [0, 1]},
          {"name": "jaw 1", "parent": "yoke 1", "mesh": "box", "hinge": [0.5, 9, 4.5], "axis": [1, 0, 0], "slide": [0, 1]},
          {"name": "house", "parent": "base", "mesh": "box", "hinge": [0, 1, 4]},
          {"name": "ram", "parent": "base", "mesh": "box", "hinge": [0, 1, 8], "axis": [0, 0, 1], "slide": [-3, 0]}],
         "things": [{"name": "shell", "mesh": "box", "faces": 1, "at": [0, 0, 0]}]}""";
    private static final String MOVES = """
        {"format": 1, "machine": "gametest_gantry", "rest": {"ram": 0}, "sequences": {
          "ram": {"length": 20, "steps": [{"name": "all", "start": 0, "length": 20, "moves": [
              {"joint": "ram", "from": 0, "to": -3, "start": 0, "length": 10, "curve": "ease"}, {"joint": "ram", "from": -3, "to": 0, "start": 10, "length": 10, "curve": "ease"}],
              "marks": [{"name": "taken", "at": 5, "node": "ram", "server": true}]}]}}}""";
    private static final String FILE = """
        {"zero": [0.5, 0, 1.5],
         "rails": {"portal": [3, 13], "legs": [6, 7], "leg": 1, "joint": ["portal", -3, 1]},
         "beam": {"side": 4, "apart": 4, "under": 10},
         "grab": {"high": 9, "low": 0, "feet": 1, "long": 1.5, "wide": 1.5},
         "speed": {"roll": 0.5, "glide": 0.5, "lift": 0.5, "ramp": 4, "jaws": 4},
         "grabs": [{"glide": ["crab 0", 0, 1], "lift": ["yoke 0", -9, 1], "jaws": ["jaw 0", 0, 1]}, {"glide": ["crab 1", 0, 1], "lift": ["yoke 1", -9, 1], "jaws": ["jaw 1", 0, 1]}],
         "shell": {"thing": "shell", "long": 1, "round": 0.5, "kind": "iron"},
         "trays": {"part": "house", "x": 3, "above": 7, "at": 2, "places": [-2, 2], "needs": {"ram": 0}},
         "feed": {"run": "ram", "emptied": "taken"},
         "closed": [[1, 5, -4, 4, 2]]}""";

    /** The same with longer chains, two cradles and a store under a hatch, whose lid slides away under the deck. */
    private static final ResourceLocation STORE = CRANE.withSuffix("_store");
    private static final String DEEP = MACHINE.replace("\"slide\": [-9, 0]", "\"slide\": [-13, 0]")
        .replace("{\"name\": \"house\"", "{\"name\": \"lid\", \"parent\": \"base\", \"mesh\": \"box\", \"hinge\": [0, 0, 9.5], \"axis\": [0, 0, 1], \"slide\": [0, 5]}, {\"name\": \"house\"")
        .replace("\"things\"", "\"boxes\": [{\"part\": \"lid\", \"from\": [-4.5, -2, 6.5], \"to\": [4.5, -1, 11.5]}], \"things\"");
    private static final String STORE_FILE = FILE.replace("\"low\": 0", "\"low\": -4").replace("\"closed\"",
        "\"cradles\": [[12, -2, 1], [12, 2, 1]], \"store\": {\"x\": 8, \"at\": -3, \"places\": [-2, 2], \"hatch\": {\"ticks\": 20, \"open\": {\"lid\": 5}}}, \"closed\"");

    private static void learn() {
        Machines.learn(CRANE, MACHINE, MOVES, FILE, true);
        Machines.learn(STORE, DEEP, MOVES.replace("gametest_gantry", STORE.getPath()), STORE_FILE, true);
    }

    private static MachineFootEntity buildStore(GameTestHelper helper, BlockPos at) {
        MachineFootEntity foot = build(helper, at, new CompoundTag());
        BlockPos.betweenClosed(at.offset(-4, -1, 7), at.offset(4, -1, 11)).forEach(block -> helper.getLevel().setBlockAndUpdate(block, Blocks.AIR.defaultBlockState()));
        CompoundTag tag = new CompoundTag();
        tag.putString("machine", STORE.toString());
        foot.loadCustomOnly(tag, helper.getLevel().registryAccess());
        for (int i = 0; i < 6; i++) {
            helper.assertTrue(foot.stock("iron") == i + 1, "it takes six");
        }
        return foot;
    }

    /** Somebody stands before the lever, which looks north, and clicks so far to the right of its middle. */
    private static void click(GameTestHelper helper, BlockPos lever, double right) {
        BlockState state = helper.getLevel().getBlockState(lever);
        helper.assertTrue(state.useWithoutItem(helper.getLevel(), helper.makeMockPlayer(GameType.SURVIVAL), new BlockHitResult(new Vec3(lever.getX() + .5 + right, lever.getY() + .3, lever.getZ() + .5), Direction.UP, lever, false)).consumesAction(), "it can be clicked");
    }

    private static boolean shows(GameTestHelper helper, MachineLeverBlock.Place place, BlockPos... levers) {
        return Arrays.stream(levers).allMatch(lever -> helper.getLevel().getBlockState(lever).getValue(MachineLeverBlock.PLACE) == place);
    }

    private static long onDeck(MachineFootEntity foot) {
        return foot.crane().deck().all().stream().filter(shell -> shell.z() > 0).count();
    }

    private static boolean rests(MachineFootEntity foot) {
        return !foot.crane().busy() && foot.crane().held().isEmpty() && foot.crane().trays().size() == 2;
    }

    /** Stop, ready, clear: the crane does it, no shell is lost, and a second lever shows the same. */
    @GameTest(template = "empty", batch = "lever_of_crane", timeoutTicks = 4000)
    public static void theLeverOrdersTheCrane(GameTestHelper helper) {
        BlockPos at = place(helper), one = at.offset(-7, 0, 0), two = at.offset(7, 0, 0);
        MachineFootEntity[] foot = new MachineFootEntity[1];
        int[] hatch = new int[3];       // ticks at which a grab was below deck, at which the lid was not open then, and at which it was shut
        helper.onEachTick(() -> {
            if (foot[0] != null && foot[0].crane() != null) {
                long now = helper.getLevel().getGameTime();
                double lid = foot[0].joints().at("lid", now);
                boolean below = foot[0].crane().inHatch(now) || foot[0].crane().inHatch(now + 1);     // it is open a tick before
                hatch[0] += below ? 1 : 0;
                hatch[1] += below && lid < 5 - 1e-6 ? 1 : 0;
                hatch[2] += lid == 0 ? 1 : 0;
            }
        });
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> {
            foot[0] = buildStore(helper, at);
            for (BlockPos lever : List.of(one, two)) {
                helper.getLevel().setBlockAndUpdate(lever, NeutronBlocks.MACHINE_LEVER.get().defaultBlockState());
            }
        }).thenExecuteAfter(3, () -> click(helper, one, 0)).thenExecuteAfter(40, () -> {
            CraneWork crane = foot[0].crane();
            helper.assertTrue(crane.order() == CraneWork.Order.STOP && !crane.busy() && crane.trays().isEmpty(), "it stands: " + crane.order() + " " + crane.busy() + " " + crane.trays());
            helper.assertTrue(shows(helper, MachineLeverBlock.Place.STOP, one, two), "both levers show it");
            click(helper, two, -.4);
        }).thenWaitUntil(() -> helper.assertTrue(rests(foot[0]) && onDeck(foot[0]) == 2, "the guns are fed and the cradles full: " + foot[0].crane().seen(helper.getLevel().getGameTime()))).thenExecute(() -> {
            helper.assertTrue(shows(helper, MachineLeverBlock.Place.READY, one, two), "both levers show it");
            click(helper, one, .4);
        }).thenWaitUntil(() -> helper.assertTrue(rests(foot[0]) && onDeck(foot[0]) == 0, "the deck is clear")).thenExecute(() -> {
            CraneWork crane = foot[0].crane();
            helper.assertTrue(crane.stored().size() + crane.deck().all().size() == 4 && crane.left().isEmpty(), "four are in the store: " + crane.stored() + crane.deck().all());
            helper.assertTrue(shows(helper, MachineLeverBlock.Place.CLEAR, one, two), "both levers show it");
        }).thenExecuteAfter(30, () -> {
            helper.assertTrue(hatch[0] > 50 && hatch[1] == 0, "below deck for " + hatch[0] + " ticks, and in " + hatch[1] + " of them the lid was not open");
            helper.assertTrue(hatch[2] > 40 && foot[0].joints().at("lid", helper.getLevel().getGameTime()) == 0, "it is shut when nobody needs it");
        }).thenSucceed();
    }

    /** Each lever orders only a crane of its own ship: one on the ground beside her does not, however near it is. */
    /** A new file comes while a grab is below deck, first one with a hatch where there was none, then one that opens less far: the lid stands open from the next tick on. */
    @GameTest(template = "empty", batch = "hatch_reload", timeoutTicks = 4000)
    public static void aNewFileShutsNoHatchOnAGrab(GameTestHelper helper) {
        BlockPos at = place(helper);
        ServerLevel level = helper.getLevel();
        MachineFootEntity[] foot = new MachineFootEntity[1];
        whenOver(helper, CraneGameTests::learn);
        Consumer<String> file = crane -> Machines.learn(STORE, DEEP, MOVES.replace("gametest_gantry", STORE.getPath()), crane, true);
        BiConsumer<Double, String> stands = (open, when) -> {
            helper.assertTrue(foot[0].crane().inHatch(level.getGameTime()), "a grab is still below deck " + when);
            helper.assertTrue(Math.abs(foot[0].joints().at("lid", level.getGameTime()) - open) < 1e-6, "the lid is at " + foot[0].joints().at("lid", level.getGameTime()) + " and not at " + open + " " + when);
        };
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> {
            foot[0] = buildStore(helper, at);
            file.accept(STORE_FILE.replace(", \"hatch\": {\"ticks\": 20, \"open\": {\"lid\": 5}}", ""));
        }).thenWaitUntil(() -> helper.assertTrue(foot[0].crane().at(level.getGameTime()).grabs().stream().anyMatch(grab -> grab.z() < -2), "a grab goes down")).thenExecute(() -> {
            stands.accept(0.0, "without a hatch");
            file.accept(STORE_FILE);
        }).thenExecuteAfter(2, () -> {
            stands.accept(5.0, "after the first file");
            file.accept(STORE_FILE.replace("\"lid\": 5", "\"lid\": 4"));
        }).thenExecuteAfter(2, () -> stands.accept(4.0, "after the second file"))
            .thenWaitUntil(() -> helper.assertTrue(rests(foot[0]) && onDeck(foot[0]) == 2 && foot[0].joints().at("lid", level.getGameTime()) == 0, "the crane goes on, and the hatch shuts")).thenSucceed();
    }

    /** The same, and somebody stands shut in where the lid would come to at once: it goes there as always, waits for them and is never in them. */
    @GameTest(template = "empty", batch = "hatch_reload_people", timeoutTicks = 4000)
    public static void aNewFileThrowsNoHatchOntoSomebody(GameTestHelper helper) {
        BlockPos at = place(helper);
        ServerLevel level = helper.getLevel();
        List<BlockPos> cell = List.of(at.offset(0, -3, 11), at.offset(0, -2, 10));
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ArmorStand one = new ArmorStand(EntityType.ARMOR_STAND, level);
        int[] waited = new int[1];
        whenOver(helper, () -> {
            learn();
            one.discard();
            cell.forEach(block -> level.setBlockAndUpdate(block, Blocks.AIR.defaultBlockState()));
        });
        helper.onEachTick(() -> {
            if (foot[0] != null && one.isAddedToLevel()) {
                double open = open(foot[0]);
                waited[0] += foot[0].waiting() ? 1 : 0;
                helper.assertFalse(inLid(at, one, open), "the lid is in somebody at " + from(at, one) + ", open to " + open);
            }
        });
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> foot[0] = buildStore(helper, at)).thenWaitUntil(() -> helper.assertTrue(foot[0].crane().at(level.getGameTime()).grabs().stream().anyMatch(grab -> grab.z() < -2), "a grab goes down")).thenExecute(() -> {
            helper.assertTrue(open(foot[0]) > 5 - 1e-3, "it is open");
            cell.forEach(block -> level.setBlockAndUpdate(block, Blocks.STONE.defaultBlockState()));
            one.setPos(Vec3.atBottomCenterOf(at).add(0, -2, 11));
            level.addFreshEntity(one);
            Machines.learn(STORE, DEEP, MOVES.replace("gametest_gantry", STORE.getPath()), STORE_FILE.replace("\"lid\": 5", "\"lid\": 4"), true);
        }).thenWaitUntil(() -> helper.assertTrue(from(at, one).y > -1.05, "they are put out of its way, and not left at " + from(at, one))).thenExecute(() -> {
            helper.assertTrue(waited[0] >= 18, "it waited only " + waited[0] + " ticks for them");
            cell.forEach(block -> level.setBlockAndUpdate(block, Blocks.AIR.defaultBlockState()));
        }).thenWaitUntil(() -> helper.assertTrue(rests(foot[0]) && onDeck(foot[0]) == 2 && open(foot[0]) == 0, "the crane goes on, and the hatch shuts")).thenSucceed();
    }

    /** How far the lid really is open; while the machine waits its joint alone would say that it goes on. */
    private static double open(MachineFootEntity foot) {
        Machine of = Machines.get(foot.getLevel(), STORE);
        return foot.placesAt(of, foot.getLevel().getGameTime())[of.part("lid")].m32() - 10;
    }

    private static boolean inLid(BlockPos foot, Entity one, double open) {
        return one.getBoundingBox().move(Vec3.atBottomCenterOf(foot).reverse()).deflate(.05).intersects(new AABB(-4.5, -2, 6.5 + open, 4.5, -1, 11.5 + open));
    }

    private static Vec3 from(BlockPos foot, Entity one) {
        return one.position().subtract(Vec3.atBottomCenterOf(foot));
    }

    /**
     * People at the hatch. Shut, it carries them. Whoever stands on it when it opens slides off and falls, or is on deck. Who is in its way when it shuts
     * holds it for a second and is put aside. Nobody is ever inside the lid, and the crane goes on with its work.
     */
    @GameTest(template = "empty", batch = "hatch_people", timeoutTicks = 4000)
    public static void theHatchCarriesPeopleAndNobodySticksInIt(GameTestHelper helper) {
        BlockPos at = place(helper), pillar = at.offset(0, -3, 7);
        ServerLevel level = helper.getLevel();
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ArmorStand on = new ArmorStand(EntityType.ARMOR_STAND, level), under = new ArmorStand(EntityType.ARMOR_STAND, level);
        whenOver(helper, () -> {
            on.discard();
            under.discard();
            level.setBlockAndUpdate(pillar, Blocks.AIR.defaultBlockState());
        });
        double[] open = new double[1];
        int[] waited = new int[1];
        helper.onEachTick(() -> {
            if (foot[0] == null || foot[0].crane() == null) {
                return;
            }
            open[0] = open(foot[0]);
            waited[0] += foot[0].waiting() ? 1 : 0;
            for (ArmorStand one : List.of(on, under)) {
                helper.assertFalse(one.isAddedToLevel() && inLid(at, one, open[0]), "somebody is in the lid, at " + from(at, one) + ", and it is open to " + open[0]);
            }
        });
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> {
            foot[0] = buildStore(helper, at);
            foot[0].order(CraneWork.Order.STOP);
            on.setPos(Vec3.atBottomCenterOf(at).add(-3.5, 1, 9));
            level.addFreshEntity(on);
        }).thenExecuteAfter(40, () -> {
            helper.assertTrue(open[0] == 0 && on.onGround() && from(at, on).distanceTo(new Vec3(-3.5, -1, 9)) < .05, "they stand on the shut lid, not at " + from(at, on) + ", and it is open to " + open[0]);
            foot[0].order(CraneWork.Order.READY);
        }).thenWaitUntil(() -> helper.assertTrue(open[0] > 5 - 1e-3, "it opens with somebody on it")).thenExecuteAfter(20, () -> {
            Vec3 is = from(at, on);
            helper.assertTrue(is.y < -2 || is.y > -.01, "they hang in the open hatch, at " + is);
            on.discard();
        }).thenWaitUntil(() -> helper.assertTrue(open[0] > 5 - 1e-3 && !foot[0].crane().opensHatch(level.getGameTime()), "it is about to shut")).thenExecute(() -> {
            level.setBlockAndUpdate(pillar, Blocks.STONE.defaultBlockState());
            under.setPos(Vec3.atBottomCenterOf(at).add(0, -2, 7));
            level.addFreshEntity(under);
            waited[0] = 0;
        }).thenWaitUntil(() -> helper.assertTrue(from(at, under).y > -1.05, "they are put out of its way, and not left at " + from(at, under))).thenExecute(() -> {
            helper.assertTrue(waited[0] >= 18 && waited[0] <= 22, "it waited " + waited[0] + " ticks for them and not a second");
            helper.assertTrue(under.isAlive() && under.getHealth() == under.getMaxHealth(), "hurt");
            level.setBlockAndUpdate(pillar, Blocks.AIR.defaultBlockState());
        }).thenWaitUntil(() -> helper.assertTrue(rests(foot[0]) && onDeck(foot[0]) == 2 && open[0] == 0, "the crane has done its work and the hatch is shut: " + open[0])).thenSucceed();
    }

    @GameTest(template = "empty", batch = "lever_of_crane_aboard", timeoutTicks = 400)
    public static void aLeverOrdersTheCraneOfItsOwnShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), ground = at.offset(0, 3, 0);
        MachineFootEntity[] foot = new MachineFootEntity[1];
        MachineLeverEntity[] lever = new MachineLeverEntity[2];
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> {
            build(helper, at, new CompoundTag());
            level.setBlockAndUpdate(at.offset(3, 0, 0), NeutronBlocks.MACHINE_LEVER.get().defaultBlockState());
        }).thenExecuteAfter(2, () -> {
            List<BlockPos> all = deck(at);
            all.addAll(List.of(at, at.offset(3, 0, 0)));
            ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, at, all, new BoundingBox3i(at.getX() - 8, at.getY() - 1, at.getZ() - 2, at.getX() + 8, at.getY(), at.getZ() + 18)));
            BlockPos aboard = ship.getPlot().getCenterBlock();
            level.setBlockAndUpdate(ground, NeutronBlocks.MACHINE_LEVER.get().defaultBlockState());
            foot[0] = (MachineFootEntity) level.getBlockEntity(aboard);
            lever[0] = (MachineLeverEntity) level.getBlockEntity(aboard.offset(3, 0, 0));
            lever[1] = (MachineLeverEntity) level.getBlockEntity(ground);
        }).thenExecuteAfter(2, () -> {
            lever[1].click(CraneWork.Order.STOP, null);
            helper.assertTrue(foot[0].crane().order() == CraneWork.Order.READY, "the one on the ground orders nothing aboard");
            lever[0].click(CraneWork.Order.CLEAR, null);
            helper.assertTrue(foot[0].crane().order() == CraneWork.Order.CLEAR, "the one aboard does");
            level.setBlockAndUpdate(ground, Blocks.AIR.defaultBlockState());
        }).thenSucceed();
    }

    /** A deck high up, and the foot of the crane on it. */
    private static MachineFootEntity build(GameTestHelper helper, BlockPos at, CompoundTag saved) {
        ServerLevel level = helper.getLevel();
        learn();
        deck(at).forEach(block -> level.setBlockAndUpdate(block, Blocks.IRON_BLOCK.defaultBlockState()));
        level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(at, NeutronBlocks.MACHINE_FOOT.get().defaultBlockState());
        MachineFootEntity foot = (MachineFootEntity) level.getBlockEntity(at);
        CompoundTag tag = saved.copy();
        tag.putString("machine", CRANE.toString());
        foot.loadCustomOnly(tag, level.registryAccess());
        return foot;
    }

    private static List<BlockPos> deck(BlockPos foot) {
        List<BlockPos> out = new ArrayList<>();
        BlockPos.betweenClosed(foot.offset(-8, -1, -2), foot.offset(8, -1, 18)).forEach(block -> out.add(block.immutable()));
        return out;
    }

    private static BlockPos place(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(new BlockPos(0, 60, 0));
        whenOver(helper, () -> BlockPos.betweenClosed(at.offset(-8, -1, -2), at.offset(8, 12, 18)).forEach(block -> helper.getLevel().setBlockAndUpdate(block, Blocks.AIR.defaultBlockState())));
        return at;
    }

    private static Set<Integer> numbers(MachineFootEntity foot) {
        Set<Integer> out = new TreeSet<>();
        foot.crane().seen(foot.getLevel().getGameTime()).forEach(one -> out.add(one.shell().id()));
        return out;
    }

    /** Where one sees a shell, counted from the middle of the foot's underside. */
    private static Vec3 seen(MachineFootEntity foot, int id) {
        Machine of = Machines.get(foot.getLevel(), CRANE);
        double now = foot.getLevel().getGameTime();
        Matrix4f place = foot.shellsAt(of, foot.placesAt(of, now), now).stream().filter(one -> one.id() == id).findFirst().orElseThrow().place();
        return new Vec3(place.m30() - 0.5, place.m31(), place.m32() - 0.5);
    }

    /** Where portal and grabs are, but not how far the jaws are shut: out of a save they are shut or open. */
    private static List<Double> place(CraneTrip.Pose pose) {
        List<Double> out = new ArrayList<>(List.of(pose.x()));
        pose.grabs().forEach(grab -> out.addAll(List.of(grab.y(), grab.z())));
        return out;
    }

    private static CraneTrip.Pose pose(MachineFootEntity foot) {
        return foot.crane().at(foot.getLevel().getGameTime());
    }

    /** From anywhere on deck into the trays and the guns; the ram waits for full trays, and the next shells come while nobody asks. */
    @GameTest(template = "empty", batch = "crane_feeds", timeoutTicks = 2400)
    public static void theCraneFetchesFromTheDeckAndFeeds(GameTestHelper helper) {
        BlockPos at = place(helper);
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> foot[0] = build(helper, at, new CompoundTag())).thenExecuteAfter(2, () -> {
            helper.assertTrue(foot[0].lay("iron", 12, -4) == 1 && foot[0].lay("iron", 8, 3) == 2 && foot[0].lay("iron", 13, 1) == 3, "three shells lie on deck");
            helper.assertTrue(foot[0].lay("iron", 12, -4) == 0 && foot[0].lay("iron", 3, 2) == 0, "no two in one place, and none in the way of the trays");
            helper.assertTrue(seen(foot[0], 1).distanceTo(new Vec3(0.5 - 4, 1, 1.5 + 12)) < 1e-4, "it lies on deck, with room for the jaws under it: " + seen(foot[0], 1));
            helper.assertTrue("a tray is empty".equals(foot[0].hinders("ram")), "the ram needs shells: " + foot[0].hinders("ram"));
        }).thenWaitUntil(() -> helper.assertTrue(foot[0].crane().trays().size() == 2 && !foot[0].crane().busy(), "both trays are filled")).thenExecute(() -> {
            helper.assertTrue(seen(foot[0], foot[0].crane().trays().get(0).id()).distanceTo(new Vec3(0.5 - 2, 2, 1.5 + 3)) < 1e-4, "it lies in its tray");
            helper.assertTrue(numbers(foot[0]).equals(Set.of(1, 2, 3)), "none is lost: " + numbers(foot[0]));
            helper.assertTrue(foot[0].start("ram"), "now it rams: " + foot[0].hinders("ram"));
        }).thenExecuteAfter(8, () -> {
            helper.assertTrue(foot[0].crane().trays().isEmpty() && numbers(foot[0]).size() == 1, "the guns have two: " + numbers(foot[0]));
            helper.assertFalse(foot[0].send(Machines.get(helper.getLevel(), CRANE), "portal", 5, 1), "nobody else moves the crane");
        }).thenWaitUntil(() -> helper.assertTrue(foot[0].crane().trays().size() == 1, "the third one comes by itself")).thenSucceed();
    }

    /** Saved and loaded in the middle of a trip, again and again: it goes on from where it was, with every shell and its number. */
    @GameTest(template = "empty", batch = "crane_saved", timeoutTicks = 2400)
    public static void aSavedCraneGoesOnWhereItWas(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        MachineFootEntity[] foot = new MachineFootEntity[1];
        var steps = ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> foot[0] = build(helper, at, new CompoundTag())).thenExecuteAfter(2, () -> {
            foot[0].lay("iron", 13, -4);
            foot[0].lay("iron", 9, 4);
        });
        for (int i = 0; i < 12; i++) {
            steps.thenExecuteAfter(9, () -> {
                CraneTrip.Pose before = pose(foot[0]);
                CompoundTag saved = foot[0].saveWithoutMetadata(level.registryAccess());
                foot[0] = build(helper, at, saved);
                helper.assertTrue(place(before).equals(place(pose(foot[0]))), "it was at " + before + " and is at " + pose(foot[0]));
                helper.assertTrue(numbers(foot[0]).equals(Set.of(1, 2)), "both shells are there: " + numbers(foot[0]));
            });
        }
        steps.thenWaitUntil(() -> helper.assertTrue(foot[0].crane().trays().size() == 2, "it arrives all the same")).thenSucceed();
    }

    /** A reload brings a file that cannot be used: the crane keeps its old one and goes on, and nothing is lost. */
    @GameTest(template = "empty", batch = "crane_refused", timeoutTicks = 2400)
    public static void aRefusedFileChangesNothing(GameTestHelper helper) {
        BlockPos at = place(helper);
        MachineFootEntity[] foot = new MachineFootEntity[1];
        String bad = FILE.replace("\"yoke 1\"", "\"yoke 7\"");
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> foot[0] = build(helper, at, new CompoundTag())).thenExecuteAfter(2, () -> {
            foot[0].lay("iron", 12, -4);
            foot[0].lay("iron", 9, 4);
        }).thenExecuteAfter(15, () -> {
            CraneTrip.Pose before = pose(foot[0]);
            helper.assertFalse(Machines.learn(CRANE, MACHINE, MOVES, bad, true), "a bad file must not be used");
            helper.assertTrue(foot[0].crane().busy() && before.equals(pose(foot[0])) && numbers(foot[0]).equals(Set.of(1, 2)), "it goes on: " + pose(foot[0]));
        }).thenWaitUntil(() -> helper.assertTrue(foot[0].crane().trays().size() == 2 && !foot[0].crane().busy(), "and brings both")).thenExecute(() -> {
            helper.assertTrue(foot[0].start("ram"), "the guns get them: " + foot[0].hinders("ram"));
            helper.assertFalse(Machines.learn(CRANE, MACHINE, MOVES, bad, true), "a bad file must not be used");
        }).thenExecuteAfter(10, () -> helper.assertTrue(numbers(foot[0]).isEmpty(), "both are in the guns: " + numbers(foot[0]))).thenSucceed();
    }

    /** A crane whose first file is bad already has no old one to go on with: then its guns stand still too. */
    @GameTest(template = "empty", batch = "crane_never_good", timeoutTicks = 200)
    public static void withoutAnyGoodFileNothingRuns(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        ResourceLocation id = CRANE.withSuffix("_bad");
        String moves = MOVES.replace("gametest_gantry", id.getPath());
        whenOver(helper, () -> Machines.learn(id, MACHINE, moves, FILE, true));      // as long as one file of the set is bad no other test could bring its own
        Machines.learn(id, MACHINE, moves, FILE.replace("\"yoke 1\"", "\"yoke 7\""), false);
        level.setBlockAndUpdate(at, NeutronBlocks.MACHINE_FOOT.get().defaultBlockState());
        MachineFootEntity foot = (MachineFootEntity) level.getBlockEntity(at);
        CompoundTag tag = new CompoundTag();
        tag.putString("machine", id.toString());
        foot.loadCustomOnly(tag, level.registryAccess());
        helper.startSequence().thenExecuteAfter(2, () -> {
            helper.assertTrue(foot.crane() == null && !foot.start("ram") && foot.hinders("ram").contains("machine_cranes"), "it must not run: " + foot.hinders("ram"));
        }).thenSucceed();
    }

    /** Something is built in its way while it rolls: it stops, looks again and goes over it; what is too high closes the way. */
    @GameTest(template = "empty", batch = "crane_blocked", timeoutTicks = 2400)
    public static void itSeesWhatIsBuiltInItsWay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper), mast = at.offset(1, 0, 9);          // x 7, y 0 of the crane
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> foot[0] = build(helper, at, new CompoundTag())).thenExecuteAfter(2, () -> {
            foot[0].lay("iron", 13, -3);
            for (int i = 0; i < 9; i++) {
                level.setBlockAndUpdate(mast.above(i), Blocks.IRON_BLOCK.defaultBlockState());
            }
        }).thenExecuteAfter(200, () -> {
            helper.assertTrue(!foot[0].crane().busy() && foot[0].crane().held().isEmpty() && pose(foot[0]).x() < 7, "the mast closes the way: " + pose(foot[0]));
            for (int i = 4; i < 9; i++) {
                level.setBlockAndUpdate(mast.above(i), Blocks.AIR.defaultBlockState());
            }
        }).thenWaitUntil(() -> helper.assertTrue(pose(foot[0]).x() > 5, "a low one does not")).thenWaitUntil(() -> {
            CraneTrip.Pose now = pose(foot[0]);
            helper.assertTrue(now.x() > 8.5 || now.grabs().stream().allMatch(grab -> grab.z() >= 5 || Math.abs(grab.y() - 0.5) > 2), "it goes over it: " + now);
            helper.assertTrue(foot[0].crane().trays().size() == 1, "and brings the shell");
        }).thenSucceed();
    }

    /** Whoever is here already hears of the crane anew after a reload, behind the files, and then knows the same as somebody who comes later. */
    @GameTest(template = "empty", batch = "crane_reload", timeoutTicks = 400)
    public static void afterAReloadPlayersHearOfTheCraneAgain(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(level);
        player.setGameMode(GameType.SPECTATOR);
        player.teleportTo(at.getX() + 0.5, at.getY() + 3, at.getZ() + 0.5);
        EmbeddedChannel wire = (EmbeddedChannel) player.connection.getConnection().channel();
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> {
            foot[0] = build(helper, at, new CompoundTag());
        }).thenExecuteAfter(2, () -> foot[0].lay("iron", 12, 0)).thenWaitUntil(() -> {
            player.connection.chunkSender.onChunkBatchReceivedByClient(64);      // as a client does; without it the game sends one batch of chunks and then no more
            helper.assertTrue(level.getChunkSource().chunkMap.getPlayers(new ChunkPos(at), false).contains(player), "the player must be sent the chunk");
        }).thenExecuteAfter(2, () -> {
            heard(wire, at);
            learn();
            Machines.onDatapackSync(new OnDatapackSyncEvent(level.getServer().getPlayerList(), null));
        }).thenExecuteAfter(3, () -> {
            List<String> heard = heard(wire, at);
            String late = foot[0].getUpdateTag(level.registryAccess()).getCompound("crane").toString();
            helper.assertTrue(heard.size() >= 2 && heard.getFirst().equals("files") && heard.getLast().equals(late), "somebody new hears " + late + ", somebody here " + heard);
            level.getServer().getPlayerList().remove(player);
        }).thenSucceed();
    }

    /** What has gone to a player since the last look: files of machines, and what the foot there says of its crane. */
    private static List<String> heard(EmbeddedChannel wire, BlockPos at) {
        wire.flushOutbound();
        List<String> out = new ArrayList<>();
        for (Object sent = wire.readOutbound(); sent != null; sent = wire.readOutbound()) {
            for (Object packet : sent instanceof ClientboundBundlePacket bundle ? bundle.subPackets() : List.of(sent)) {
                if (packet instanceof ClientboundCustomPayloadPacket(NeutronMachinesPayload files) && files.id().equals(CRANE)) {
                    out.add("files");
                } else if (packet instanceof ClientboundBlockEntityDataPacket data && data.getPos().equals(at)) {
                    out.add(data.getTag().getCompound("crane").toString());
                }
            }
        }
        return out;
    }

    /** Taken aboard with its deck in the middle of a trip, it works there as on the ground. */
    @GameTest(template = "empty", batch = "crane_aboard", timeoutTicks = 2400)
    public static void theCraneWorksAboard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = place(helper);
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> foot[0] = build(helper, at, new CompoundTag())).thenExecuteAfter(2, () -> {
            foot[0].lay("iron", 12, -4);
            foot[0].lay("iron", 13, 4);
        }).thenExecuteAfter(12, () -> {
            helper.assertTrue(foot[0].crane().busy(), "it is on its way");
            List<BlockPos> all = deck(at);
            all.add(at);
            CraneTrip.Pose before = pose(foot[0]);
            ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, at, all, new BoundingBox3i(at.getX() - 8, at.getY() - 1, at.getZ() - 2, at.getX() + 8, at.getY(), at.getZ() + 18)));
            foot[0] = (MachineFootEntity) level.getBlockEntity(ship.getPlot().getCenterBlock());
            helper.assertTrue(place(before).equals(place(pose(foot[0]))) && numbers(foot[0]).equals(Set.of(1, 2)), "aboard it is where it was at " + before + ", with both shells: " + pose(foot[0]) + " " + numbers(foot[0]));
        }).thenWaitUntil(() -> helper.assertTrue(foot[0].crane().trays().size() == 2 && !foot[0].crane().busy(), "both trays are filled aboard")).thenExecute(() -> {
            helper.assertTrue(foot[0].order(CraneWork.Order.STOP) && !foot[0].crane().wants(), "and it can be stopped");
        }).thenSucceed();
    }

    /** A barrel that is there only while the portal of the crane is at its end: the shot asks where the crane is, as the picture does. */
    @GameTest(template = "empty", batch = "crane_gun_gone", timeoutTicks = 600)
    public static void aGunThatTheCraneTakesAwayKeepsItsShell(GameTestHelper helper) {
        BlockPos at = place(helper);
        ResourceLocation id = CRANE.withSuffix("_gun");
        String machine = MACHINE.replace("\"things\":", "\"points\": [{\"name\": \"breech\", \"part\": \"barrel\", \"at\": [0, 5, 0]}, {\"name\": \"muzzle\", \"part\": \"barrel\", \"at\": [0, 5, -3]}], \"shown\": {\"barrel\": [\"portal\", 0, 1]}, \"things\":")
            .replace("{\"name\": \"house\"", "{\"name\": \"barrel\", \"parent\": \"base\", \"mesh\": \"box\", \"hinge\": [0, 5, 0]}, {\"name\": \"house\"");
        String moves = MOVES.replace("gametest_gantry", id.getPath()).replace("\"sequences\": {", "\"sequences\": {\"load\": {\"length\": 4, \"steps\": [{\"name\": \"in\", \"start\": 0, \"length\": 4, \"marks\": [{\"name\": \"shell in\", \"at\": 2, \"node\": \"base\", \"server\": true}]}]}, "
            + "\"fire\": {\"length\": 4, \"steps\": [{\"name\": \"off\", \"start\": 0, \"length\": 4, \"marks\": [{\"name\": \"shot\", \"at\": 2, \"node\": \"base\", \"server\": true}]}]}, ");
        MachineFootEntity[] foot = new MachineFootEntity[1];
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> {
            foot[0] = build(helper, at, new CompoundTag());
            helper.assertTrue(Machines.learn(id, machine, moves, FILE, true), "the file must be good");
            MachineGuns.learn(id, "{\"only\": {\"make\": 1, \"shell\": 1, \"breech\": \"breech\", \"muzzle\": \"muzzle\", \"loaded\": \"shell in\", \"fired\": \"shot\"}}");
            CompoundTag tag = new CompoundTag();
            tag.putString("machine", id.toString());
            foot[0].loadCustomOnly(tag, helper.getLevel().registryAccess());
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(foot[0].start("load"), "it must load: " + foot[0].hinders("load"));
            foot[0].lay("iron", 13, 0);
        }).thenWaitUntil(() -> helper.assertTrue(pose(foot[0]).x() > 6, "the crane rolls away")).thenExecute(() -> {
            helper.assertTrue(foot[0].order(CraneWork.Order.STOP) && foot[0].loaded().equals(Set.of("only")), "it is loaded: " + foot[0].loaded());
        }).thenExecuteAfter(3, () -> {
            Machine of = Machines.get(helper.getLevel(), id);
            helper.assertFalse(foot[0].shows(of, of.part("barrel")), "the barrel is not there: " + pose(foot[0]));
            helper.assertTrue(foot[0].start("fire"), "it is told to fire: " + foot[0].hinders("fire"));
        }).thenExecuteAfter(12, () -> helper.assertTrue(foot[0].clock().idle() && foot[0].loaded().equals(Set.of("only")), "the shell stays in the gun")).thenSucceed();
    }

    /** What a look at the whole deck costs, for the log. */
    @GameTest(template = "empty", batch = "crane_cost", timeoutTicks = 400)
    public static void whatALookAtTheDeckCosts(GameTestHelper helper) {
        BlockPos at = place(helper);
        ShieldGameTests.ticking(helper, at, 48).thenExecute(() -> {
            MachineFootEntity foot = build(helper, at, new CompoundTag());
            long best = Long.MAX_VALUE;
            for (int i = 0; i < 60; i++) {
                long from = System.nanoTime();
                foot.lay("iron", 13, 4);
                best = Math.min(best, System.nanoTime() - from);
            }
            Neutron.LOGGER.info("a look at the deck of the crane, {} by {} blocks, takes {} us", 16, 16, best / 1000);
        }).thenSucceed();
    }
}
