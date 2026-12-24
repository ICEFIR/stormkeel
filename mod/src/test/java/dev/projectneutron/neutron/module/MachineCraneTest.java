package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.crane.CraneField;
import dev.projectneutron.neutron.crane.CraneKind;
import dev.projectneutron.neutron.crane.CranePlanner;
import dev.projectneutron.neutron.crane.CraneWork;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** One grab on a portal, and a ram that takes what lies in the tray. */
class MachineCraneTest {
    static final String MACHINE = """
        {"foot": [0, 0, 0], "parts": [
          {"name": "base", "parent": null, "mesh": "box", "hinge": [0, 0, 0]},
          {"name": "portal", "parent": "base", "mesh": "box", "hinge": [0, 0, 5], "axis": [0, 0, 1], "slide": [0, 10]},
          {"name": "crab", "parent": "portal", "mesh": "box", "hinge": [0, 10, 5], "axis": [1, 0, 0], "slide": [-4, 4]},
          {"name": "yoke", "parent": "crab", "mesh": "box", "hinge": [0, 9.5, 5], "axis": [0, 1, 0], "slide": [-9, 0]},
          {"name": "jaw", "parent": "yoke", "mesh": "box", "hinge": [0, 9, 5], "axis": [1, 0, 0], "slide": [0, 1]},
          {"name": "cog", "parent": "crab", "mesh": "box", "hinge": [0, 11, 5], "axis": [0, 0, 1], "turn": [-180, 180]},
          {"name": "ram", "parent": "base", "mesh": "box", "hinge": [0, 1, 8], "axis": [0, 0, 1], "slide": [-3, 0]}],
         "geared": {"cog": ["crab", 18]},
         "boxes": [{"part": "ram", "from": [-1, 1, 7], "to": [1, 2, 9]}],
         "things": [{"name": "shell", "mesh": "box", "faces": 1, "at": [0, 0, 0]}]}""";
    static final String MOVES = """
        {"format": 1, "machine": "crane", "rest": {"ram": 0}, "sequences": {
          "ram": {"length": 20, "steps": [{"name": "all", "start": 0, "length": 20, "moves": [
              {"joint": "ram", "from": 0, "to": -3, "start": 0, "length": 10, "curve": "ease"}, {"joint": "ram", "from": -3, "to": 0, "start": 10, "length": 10, "curve": "ease"}],
              "marks": [{"name": "taken", "at": 5, "node": "ram", "server": true}]}]}}}""";
    static final String FILE = """
        {"zero": [0, 0, 2],
         "rails": {"portal": [3, 13], "legs": [6, 7], "leg": 1, "joint": ["portal", -3, 1]},
         "beam": {"side": 4, "apart": 4, "under": 10},
         "grab": {"high": 9, "low": 0, "feet": 1, "long": 1.5, "wide": 1.5},
         "speed": {"roll": 0.5, "glide": 0.5, "lift": 0.5, "ramp": 4, "jaws": 4},
         "grabs": [{"glide": ["crab", 0, 1], "lift": ["yoke", -9, 1], "jaws": ["jaw", 0, 1]}],
         "shell": {"thing": "shell", "long": 1, "round": 0.5, "kind": "iron"},
         "trays": {"part": "base", "x": 3, "above": 7, "at": 2, "places": [0], "needs": {"ram": 0}},
         "feed": {"run": "ram", "emptied": "taken"},
         "closed": [[1, 5, -4, 4, 2]]}""";

    private static final String CRADLES = "\"cradles\": [[8, -2, 1], [8, 2, 1]]", STORE = "\"store\": {\"x\": 12, \"at\": 0, \"places\": [3]}";

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static MachineCrane read(String moves, String file) {
        return read(MACHINE, moves, file);
    }

    private static MachineCrane read(String of, String moves, String file) {
        Machine machine = Machine.read("crane", json(of));
        return MachineCrane.read(machine, moves == null ? null : MachineMoves.read(machine, json(moves)), json(file));
    }

    @Test
    void theJointsGoWhereTheCraneCounts() {
        MachineCrane crane = read(MOVES, FILE);
        var parked = CranePlanner.parked(crane.kind().shape(), 13);
        assertEquals(Map.of("portal", 10.0, "crab", 0.0, "yoke", 0.0, "jaw", 0.0), crane.values(parked));
        assertTrue(crane.hangs().getFirst().distance(new Vector3f(0, -0.5f, 0)) < 1e-4, "the shell hangs half a block below the hinge of the yoke: " + crane.hangs());
        assertEquals(new Vector3f(1, 3, 7), crane.inMachine(5, 1, 3));
        assertEquals(2, crane.field(0).top(2, 0));
        assertEquals(0, crane.field(0).top(6, 0));
    }

    @Test
    void cradlesAndStore() {
        assertTrue(read(MOVES, FILE).kind().cradles().isEmpty() && read(MOVES, FILE).kind().store() == null, "a crane needs neither");
        CraneKind kind = read(MOVES, FILE.replace("\"closed\"", CRADLES + ", " + STORE + ", \"closed\"")).kind();
        assertEquals(List.of(new CraneKind.Spot(8, -2, 1), new CraneKind.Spot(8, 2, 1)), kind.cradles());
        assertEquals(new CraneKind.Store(12, 0, List.of(3.0)), kind.store());
    }

    /** With the numbers of the example on the page: shells laid straight on a flat deck, as the game lays them. */
    @Test
    void itPicksUpFromAFlatDeck() {
        MachineCrane file = read(MOVES, FILE.replace("[0, 0, 2]", "[0.5, 0, 1.5]"));
        CraneField deck = new CraneSeat.Sight((x, y, z) -> y < 0 ? 1 : Double.NaN, file, MachineFootEntity.frame(Direction.NORTH, new Vector3f(), new Vector3f())).field();
        CraneWork crane = new CraneWork(file.kind());
        for (int y = -4; y <= 4; y += 4) {
            assertTrue(crane.put("iron", 12, y, deck.top(12.0, 13, y, y + 1) + file.kind().lies()) > 0);
        }
        for (int fed = 0, now = 0; fed < 3; now++) {
            assertTrue(now < 3000, "only " + fed + " came to the tray");
            crane.tick(now);
            crane.next(deck, true, now);
            fed += !crane.busy() && crane.feed(0) != null ? 1 : 0;
        }
    }

    /** The crane of the example with one cradle, and what stands on one column of its deck. */
    private static CraneWork over(CraneField[] deck, String file, int x, int y, double high) {
        MachineCrane crane = read(MOVES, file.replace("[0, 0, 2]", "[0.5, 0, 1.5]"));
        Matrix4f frame = MachineFootEntity.frame(Direction.NORTH, new Vector3f(), new Vector3f());
        Vector3f place = frame.transformPosition(crane.inMachine(x, y, 0));
        int i = (int) Math.floor(place.x), k = (int) Math.floor(place.z);
        deck[0] = new CraneSeat.Sight((a, b, c) -> b < 0 ? 1 : b == 0 && a == i && c == k ? high : Double.NaN, crane, frame).field();
        assertEquals(high, deck[0].top(x, y), "everybody sees what stands there");
        return new CraneWork(crane.kind());
    }

    /** A timber carries the shell in a cradle, and the feet of the grab reach in beside it: so the crane takes its shell from there. Anything higher, or not wholly under the shell, is in its way as ever. */
    @Test
    void itReachesIntoItsOwnCradles() {
        String own = FILE.replace("\"closed\"", "\"cradles\": [[8, 0.5, 1]], \"closed\"");
        for (double timber : new double[] {.25, .5, .75}) {
            for (int beside : new int[] {-1, 0, 1}) {
                CraneField[] deck = new CraneField[1];
                CraneWork crane = over(deck, own, 8, beside, timber);
                assertTrue(crane.put("iron", 8, .5, 1) > 0);
                assertEquals(timber <= .5 && beside == 0, crane.next(deck[0], true, 0), "timber " + timber + ", " + beside + " beside it");
            }
        }
    }

    /** What stands in a cradle is in everybody else's way: a leg that rolls by, and a grab that goes down beside it. Without the timber both trips are free. */
    @Test
    void aCradleIsNoGapForAnythingElse() {
        String small = FILE.replace("\"round\": 0.5", "\"round\": 0.25");
        for (double timber : new double[] {.75, 0}) {
            CraneField[] deck = new CraneField[1];
            CraneWork leg = over(deck, small.replace("\"legs\": [6, 7]", "\"legs\": [4.75, 7]").replace("\"wide\": 1.5", "\"wide\": 0.75").replace("\"closed\"", "\"cradles\": [[8, 4, 1]], \"closed\""), 8, 4, timber);
            assertTrue(leg.put("iron", 11, 0, 1) > 0);
            assertEquals(timber == 0, leg.next(deck[0], true, 0), "a leg past a timber of " + timber);
            CraneWork beside = over(deck, small.replace("\"closed\"", "\"cradles\": [[8, 0, 1]], \"closed\""), 8, 0, timber);
            assertTrue(beside.put("iron", 8, 1.6, 1) > 0);
            assertEquals(timber == 0, beside.next(deck[0], true, 0), "a grab beside a timber of " + timber);
        }
    }

    /** The legs run in under a roof that is part of the ship: over their feet it is in nobody's way, but what stands on the rails there is, and so is the same roof anywhere else. */
    @Test
    void theLegsRunIntoTheirNiche() {
        MachineCrane file = read(MOVES, FILE.replace("[0, 0, 2]", "[0.5, 0, 1.5]").replace("\"leg\": 1,", "\"leg\": 1, \"home\": 13, \"niche\": [12, 15, 3],"));
        assertEquals(13.0, file.kind().home());
        Matrix4f frame = MachineFootEntity.frame(Direction.NORTH, new Vector3f(), new Vector3f());
        for (int high = 0; high < 9; high++) {
            int at = high;
            CraneField deck = new CraneSeat.Sight((x, y, z) -> y < 0 || y == at ? 1 : Double.NaN, file, frame).field();
            for (int x = 5; x < 15; x++) {      // behind its own table
                for (int y = -7; y < 7; y++) {
                    boolean own = x >= 12 && (y == 6 || y == -7) && high >= 3;
                    assertEquals(own ? 0 : high + 1, deck.top(x, y), "a roof " + high + " high over " + x + ", " + y);
                }
            }
        }
        refused("cannot rest at 14", MOVES, FILE.replace("\"leg\": 1,", "\"leg\": 1, \"home\": 14,"));
        refused("a niche without room", MOVES, FILE.replace("\"leg\": 1,", "\"leg\": 1, \"niche\": [12, 15, 0],"));
        refused("a niche without room", MOVES, FILE.replace("\"leg\": 1,", "\"leg\": 1, \"niche\": [15, 12, 3],"));
    }

    /** A shell that lies off the middle of the grab: that is only for the eye, the crane counts as before. */
    @Test
    void aShellMayLieOffTheMiddleOfItsGrab() {
        MachineCrane plain = read(MOVES, FILE), off = read(MOVES, FILE.replace("\"long\": 1, \"round\"", "\"long\": 1, \"off\": 0.5, \"round\""));
        assertEquals(plain.kind(), off.kind());
        assertEquals(new Vector3f(plain.hangs().getFirst()).add(0, 0, .5f), off.hangs().getFirst());
        assertEquals(new Vector3f(1, 3, 7.5f), off.shellInMachine(5, 1, 3));
        assertEquals(plain.inMachine(5, 1, 3), plain.shellInMachine(5, 1, 3));
    }

    @Test
    void aBadFileLeavesTheOldSetInForce() {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("neutron", "crane_of_a_test");
        String bad = FILE.replace("\"low\": 0", "\"low\": -2");
        assertTrue(Machines.learn(id, MACHINE, MOVES, bad, false));
        assertTrue(Machines.refusesCrane(id) && Machines.craneOfServer(id) == null);
        assertTrue(Machines.learn(id, MACHINE, MOVES, FILE, true));
        MachineCrane good = Machines.craneOfServer(id);
        assertFalse(Machines.refusesCrane(id));
        assertFalse(Machines.learn(id, MACHINE.replace("shell", "egg"), "", bad, true));
        assertEquals(good, Machines.craneOfServer(id));
        assertTrue(Machines.ofServer(id).thing("shell") == 0 && Machines.movesOfServer(id) != null, "machine, moves and crane are one set");
        assertFalse(Machines.refusesCrane(id));
        Machines.learn(id, MACHINE, MOVES, FILE.replace("\"long\": 1,", "\"long\": 1.2,"), true);
        assertEquals(1.2, Machines.craneOfServer(id).kind().shellLong());
    }

    @Test
    void theHatchOfItsStore() {
        String open = FILE.replace("\"closed\"", STORE.replace("\"places\"", "\"hatch\": {\"ticks\": 20, \"open\": {\"ram\": -3}}, \"places\"") + ", \"closed\"");
        String still = MOVES.replace("{\"joint\": \"ram\", \"from\": 0, \"to\": -3, \"start\": 0, \"length\": 10, \"curve\": \"ease\"}, {\"joint\": \"ram\", \"from\": -3, \"to\": 0, \"start\": 10, \"length\": 10, \"curve\": \"ease\"}", "");
        String alone = open.replace("\"needs\": {\"ram\": 0}", "\"needs\": {}");
        MachineCrane crane = read(still, alone);
        assertEquals(20, crane.kind().store().opens());
        assertEquals(Map.of("ram", -3.0), crane.hatch());
        assertTrue(crane.joints().contains("ram"), "nobody else may move it");
        assertEquals(Map.of(), read(MOVES, FILE).hatch());
        refused("one that the trays need", still, open);
        refused("moves a joint of the crane", MOVES, alone);
        refused("the hatch wants 0 to -4", still, alone.replace("\"ram\": -3}", "\"ram\": -4}"));
        refused("does not lead", still, alone.replace("{\"ram\": -3}", "{\"cog\": 9}"));
        refused("the crane's own", still, alone.replace("{\"ram\": -3}", "{\"yoke\": -3}"));
        String airy = MACHINE.replace("\"part\": \"ram\"", "\"part\": \"base\"");
        assertEquals(Map.of(), read(airy, MOVES, FILE).hatch(), "only a leaf must be solid");
        assertTrue(assertThrows(RuntimeException.class, () -> read(airy, still, alone)).getMessage().contains("would fall into the store"));
        refused("a hatch without a joint", still, alone.replace("{\"ram\": -3}", "{}"));
        for (String ticks : List.of("-1", "0", "0.5", "2.5", "1001")) {
            refused("whole ticks", still, alone.replace("\"ticks\": 20", "\"ticks\": " + ticks));
        }
        refused("whole ticks", still, alone.replace("{\"ticks\": 20, \"open\": {\"ram\": -3}}", "{\"ticks\": 0}"));
    }

    @Test
    void whatCouldNotWorkIsRefusedByName() {
        refused("no joint that leads", MOVES, FILE.replace("\"crab\"", "\"cog\""));
        refused("no joint that leads", MOVES, FILE.replace("\"crab\"", "\"crane\""));
        refused("stands twice", MOVES, FILE.replace("\"jaw\"", "\"yoke\""));
        refused("the crane wants", MOVES, FILE.replace("\"low\": 0", "\"low\": -2"));
        refused("does not go where the crane counts", MOVES, FILE.replace("[\"crab\", 0, 1]", "[\"crab\", 0, -1]"));
        refused("no thing", MOVES, FILE.replace("\"thing\": \"shell\"", "\"thing\": \"egg\""));
        refused("no part", MOVES, FILE.replace("\"part\": \"base\"", "\"part\": \"table\""));
        refused("server mark", MOVES, FILE.replace("\"taken\"", "\"gone\""));
        refused("server mark", null, FILE);
        refused("the trays need", MOVES, FILE.replace("{\"ram\": 0}", "{\"portal\": 0}"));
        refused("may empty the trays", MOVES.replace("\"sequences\": {", "\"sequences\": {\"another\": {\"length\": 5, \"steps\": [{\"name\": \"all\", \"start\": 0, \"length\": 5, \"moves\": [{\"joint\": \"ram\", \"from\": 0, \"to\": 0, \"start\": 0, \"length\": 5, \"curve\": \"ease\"}], \"marks\": [{\"name\": \"taken\", \"at\": 2, \"node\": \"ram\", \"server\": true}]}]}, "), FILE);
        refused("not for ever", MOVES, FILE.replace("\"roll\": 0.5", "\"roll\": 1e-10"));
        refused("moves a joint of the crane", MOVES.replace("\"rest\": {", "\"rest\": {\"jaw\": 0, ").replace("\"moves\": [", "\"moves\": [{\"joint\": \"jaw\", \"from\": 0, \"to\": 1, \"start\": 0, \"length\": 5, \"curve\": \"ease\"}, "), FILE);
        refused("needs a tray", MOVES, FILE.replace("\"places\": [0]", "\"places\": [6]"));
        refused("a closed place", MOVES, FILE.replace("[1, 5, -4, 4, 2]", "[5, 1, -4, 4, 2]"));
        refused("no grab reaches this cradle", MOVES, FILE.replace("\"closed\"", CRADLES.replace("[8, 2, 1]", "[8, 5, 1]") + ", \"closed\""));
        refused("no grab reaches this place of the store", MOVES, FILE.replace("\"closed\"", STORE.replace("\"x\": 12", "\"x\": 3").replace("[3]", "[0]") + ", \"closed\""));
        refused("there must be 3 numbers", MOVES, FILE.replace("\"closed\"", CRADLES.replace("[8, 2, 1]", "[8, 2]") + ", \"closed\""));
        refused("a place for each of the 1 grabs, not 2", MOVES, FILE.replace("\"closed\"", STORE.replace("[3]", "[0, 4]") + ", \"closed\""));
        refused("a place for each of the 1 grabs, not 0", MOVES, FILE.replace("\"closed\"", STORE.replace("[3]", "[]") + ", \"closed\""));
        refused("lacks \"at\"", MOVES, FILE.replace("\"closed\"", STORE.replace("\"at\"", "\"on\"") + ", \"closed\""));
        refused("lacks \"speed\"", MOVES, FILE.replace("\"speed\"", "\"haste\""));
        refused("out of range", MOVES, FILE.replace("\"roll\": 0.5", "\"roll\": 1e300"));
    }

    /**
     * The deck as the crane sees it, whichever way its foot looks and wherever its zero lies between the blocks, against many single points of it. No
     * block may be missed; and where the columns lie on those of the blocks, none may be too high either.
     */
    @Test
    void theDeckSeenFromAllSides() {
        Random chance = new Random(4);
        for (int round = 0; round < 60; round++) {
            boolean straight = round % 2 == 0;
            String zero = straight ? "[0.5, 0, 1.5]" : "[" + .1 * chance.nextInt(10) + ", 0, " + (2 + .1 * chance.nextInt(10)) + "]";
            MachineCrane crane = read(MOVES, FILE.replace("[0, 0, 2]", zero));
            Direction ahead = Direction.from2DDataValue(round / 2 % 4);
            Matrix4f frame = MachineFootEntity.frame(ahead, straight ? new Vector3f() : new Vector3f(.25f * chance.nextInt(4), .5f * chance.nextInt(2), 0), new Vector3f());
            Map<List<Integer>, Double> world = new HashMap<>();
            for (int i = 0; i < 260; i++) {
                world.put(List.of(chance.nextInt(40) - 20, chance.nextInt(12), chance.nextInt(40) - 20), chance.nextInt(3) == 0 ? .5 : 1);
            }
            CraneField seen = new CraneSeat.Sight((x, y, z) -> world.getOrDefault(List.of(x, y, z), y < 0 ? 1 : Double.NaN), crane, frame).field();
            Matrix4f back = new Matrix4f(frame).invertAffine();
            double[] top = new double[seen.columns()];
            Arrays.fill(top, -1000);
            Vector3f nought = crane.inMachine(0, 0, 0);
            world.forEach((at, high) -> {
                for (double u = .02; u < 1; u += .06) {
                    for (double v = .02; v < 1; v += .06) {
                        Vector3f p = back.transformPosition(new Vector3f((float) (at.get(0) + u), (float) (at.get(1) + high), (float) (at.get(2) + v))).sub(nought);
                        for (int i = 0; i < top.length; i++) {       // the crane's x is the machine's z, its y the machine's x
                            if (p.z > seen.x(i) && p.z < seen.x(i) + 1 && p.x > seen.y(i) && p.x < seen.y(i) + 1) {
                                top[i] = Math.max(top[i], p.y);
                            }
                        }
                    }
                }
            });
            double deck = back.transformPosition(new Vector3f()).sub(nought).y;
            CraneField closed = crane.field(-1000);
            for (int i = 0; i < top.length; i++) {
                double plain = Math.max(Math.max(top[i], deck), closed.top(seen.x(i), seen.y(i))), is = seen.top(seen.x(i), seen.y(i));
                String where = "round " + round + ", " + ahead + ", column " + seen.x(i) + " " + seen.y(i) + ": seen " + is + ", there " + plain;
                assertTrue(plain > 11 || is >= plain - 1e-3, where);
                assertTrue(!straight || plain > 11 || Math.abs(is - plain) < 1e-3, where);
            }
        }
    }

    private static void refused(String why, String moves, String file) {
        String wrong = String.valueOf(assertThrows(JsonParseException.class, () -> read(moves, file)).getMessage());
        assertTrue(wrong.contains(why), why + " is not in: " + wrong);
    }
}
