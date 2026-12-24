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
        Machine machine = Machine.read("crane", json(MACHINE));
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
