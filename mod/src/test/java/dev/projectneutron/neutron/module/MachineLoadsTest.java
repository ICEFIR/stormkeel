package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.module.MachineMoves.Hold;
import java.io.IOException;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** An invented engine hands an egg from part to part; `scripts/machine_fixture.py` says where the Python reader has it. */
class MachineLoadsTest {
    private static JsonObject json(String file) throws IOException {
        return JsonParser.parseString(MachineTest.text(file)).getAsJsonObject();
    }

    private static Machine engine() throws IOException {
        return Machine.read("engine", json("engine.json"));
    }

    /** Standing at this tick, with every wait let go. */
    private static MachineClock at(MachineMoves moves, String sequence, double tick) {
        return new MachineClock(1, sequence, tick, 0, 0, 1, 0, moves.print(), null);
    }

    @Test
    void theEggLiesWhereThePythonReaderHasIt() throws IOException {
        assertEquals(14, agrees("engine.moves.json", "engine_loads.json"));
        assertEquals(8, agrees("engine_held.moves.json", "engine_held_loads.json"));
    }

    private static int agrees(String file, String expected) throws IOException {
        Machine machine = engine();
        MachineMoves moves = MachineMoves.read(machine, json(file));
        int there = 0;
        for (JsonElement e : JsonParser.parseString(MachineTest.text(expected)).getAsJsonArray()) {
            JsonArray row = e.getAsJsonArray();
            MachineClock clock = at(moves, row.get(0).getAsString(), row.get(1).getAsDouble());
            Map<Integer, Hold> carries = clock.carries(moves, 0);
            assertEquals(row.get(2).isJsonNull(), carries.isEmpty(), "whether it is there at " + row);
            if (carries.isEmpty()) {
                continue;
            }
            there++;
            Hold hold = carries.get(0);
            Matrix4f lies = MachinePose.of(machine, MachineMoves.joints(machine, MachineMoves.held(moves, moves.sequences().get(row.get(0).getAsString()), row.get(1).getAsDouble())))[hold.by()].mul(hold.way());
            Matrix4f gone = lies.mul(new Matrix4f().translation(machine.things().getFirst().at()).invertAffine());      // from where it lay at first, as the other reader tells it
            for (int i = 0; i < 3; i++) {
                for (int k = 0; k < 4; k++) {
                    assertEquals(row.get(2).getAsJsonArray().get(i).getAsJsonArray().get(k).getAsFloat(), gone.get(k, i), k < 3 ? 1e-3 : 8e-3, row + ", " + i + " " + k);
                }
            }
        }
        return there;
    }

    @Test
    void whoeverTakesItLeavesItWhereItLies() throws IOException {
        Machine machine = engine();
        MachineMoves moves = MachineMoves.read(machine, json("engine.moves.json"));
        for (int tick : new int[] {23, 40}) {
            Matrix4f[] lies = new Matrix4f[2];
            for (int k = 0; k < 2; k++) {
                MachineClock clock = at(moves, "feed", tick - 1e-6 * (1 - k));
                Hold hold = clock.carries(moves, 0).get(0);
                lies[k] = MachinePose.of(machine, MachineMoves.joints(machine, clock.moves(moves, 0)))[hold.by()].mul(hold.way());
            }
            assertTrue(lies[0].equals(lies[1], 1e-4f), "at " + tick + ": " + lies[0] + lies[1]);
        }
    }

    @Test
    void aMachineAtRestCarriesNothingAndOneThatWaitsKeepsWhatItHas() throws IOException {
        Machine machine = engine();
        JsonObject json = json("engine.moves.json");
        JsonObject sequences = json.getAsJsonObject("sequences");
        sequences.getAsJsonObject("feed").getAsJsonArray("steps").add(JsonParser.parseString("{\"name\": \"rest\", \"start\": 60, \"length\": 5, \"wait\": \"look\"}"));
        sequences.getAsJsonObject("feed").addProperty("length", 65);
        sequences.getAsJsonObject("feed").getAsJsonObject("carried").getAsJsonArray("egg").remove(3);
        sequences.add("look", JsonParser.parseString("{\"length\": 10, \"steps\": [{\"name\": \"look\", \"start\": 0, \"length\": 10}]}"));
        MachineMoves moves = MachineMoves.read(machine, json);
        MachineRun run = new MachineRun();
        assertTrue(run.carries(moves, 0).isEmpty());
        assertTrue(run.start(moves, "feed", 0) && run.release(moves, "steam", 0));
        Hold held = run.carries(moves, 61).get(0);
        assertEquals(machine.part("rod"), held.by());
        assertTrue(run.start(moves, "look", 61), run.hinders(moves, "look", 61));
        assertEquals(held, run.carries(moves, 66).get(0), "the one that waits still has it");
        for (int tick = 61; tick < 90; tick++) {
            run.tick(moves, tick);
        }
        assertTrue(run.clock().idle() && run.carries(moves, 90).isEmpty(), "once all is over the game knows what became of it");
    }

    private static String refused(JsonObject machine, JsonObject moves) {
        return assertThrows(JsonParseException.class, () -> MachineMoves.read(Machine.read("engine", machine), moves)).getMessage();
    }

    @Test
    void whatCannotBeCarriedIsRefusedByName() throws IOException {
        JsonObject machine = json("engine.json"), moves = json("engine.moves.json");
        JsonElement things = machine.remove("things");
        assertTrue(refused(machine, moves).contains("carries egg, which is not among the things"));
        machine.add("things", things);
        things.getAsJsonArray().add(things.getAsJsonArray().get(0));
        assertTrue(assertThrows(JsonParseException.class, () -> Machine.read("engine", machine)).getMessage().contains("no name of its own"));
    }

    /** After a reload a player goes on with the old file until the server speaks. Its numbers mean nothing in a new list of things. */
    @Test
    void anOlderFileThatGoesOnCarriesNothing() throws IOException {
        Machine machine = engine();
        MachineMoves old = MachineMoves.read(machine, json("engine.moves.json"));
        JsonObject other = json("engine.moves.json");
        other.getAsJsonObject("sequences").remove("again");
        MachineMoves changed = MachineMoves.read(machine, other);
        MachineRun run = new MachineRun();
        assertTrue(run.start(old, "feed", 0) && run.release(old, "steam", 0));
        run.tick(old, 12);
        assertEquals(1, run.carries(old, 12).size());
        assertTrue(run.carries(null, 12).isEmpty(), "the new moves are no good");
        assertTrue(run.carries(changed, 12).isEmpty(), "the new moves are others");
        assertTrue(run.at(machine, changed, 12).get(machine.part("tap")) > 0, "its joints do go on");
        assertEquals(1, run.carries(MachineMoves.read(engine(), json("engine.moves.json")), 12).size(), "the same file read anew is the same");
    }

    /** The wheel moves the head, and the head takes the egg from the tap. If a goal could turn the wheel meanwhile, the egg would jump. */
    @Test
    void whatAHandoverDependsOnMustBeHeld() throws IOException {
        JsonObject machine = json("engine.json"), moves = json("engine.moves.json");
        moves.getAsJsonObject("sequences").remove("again");
        moves.getAsJsonObject("sequences").getAsJsonObject("feed").getAsJsonArray("steps").get(0).getAsJsonObject().getAsJsonArray("moves").remove(2);
        assertTrue(refused(machine, moves).contains("hands egg to head, but there it would jump: nothing holds wheel still"), "it is at rest, but free");
        moves.getAsJsonObject("rest").remove("wheel");
        assertTrue(refused(machine, moves).contains("hands egg to head, but there it would jump: nothing holds wheel still"), "something else steers it");
        moves.getAsJsonObject("sequences").getAsJsonObject("feed").getAsJsonObject("carried").add("egg", JsonParser.parseString("[{\"by\": \"tap\", \"at\": 4}, {\"by\": \"rod\", \"at\": 23}]"));
        assertTrue(refused(machine, moves).contains("nothing holds wheel still"), "the rod points at a pin on the wheel");
    }

    /** Plays it as the server does and looks right before and right at every tick: nothing that is carried may be elsewhere then. */
    private static void neverJumps(Machine machine, MachineMoves moves, MachineRun run, int from, int to) {
        int looked = 0;
        for (int tick = from; tick <= to; tick++) {
            var before = run.carries(moves, tick - 1e-7);
            var after = run.carries(moves, tick);
            Matrix4f[] was = MachinePose.of(machine, run.at(machine, moves, tick - 1e-7)), is = MachinePose.of(machine, run.at(machine, moves, tick));
            for (var thing : before.entrySet()) {
                Hold next = after.get(thing.getKey());
                if (next != null) {
                    looked++;
                    Matrix4f a = was[thing.getValue().by()].mul(thing.getValue().way(), new Matrix4f()), b = is[next.by()].mul(next.way(), new Matrix4f());
                    assertTrue(a.equals(b, 5e-3f), "it jumps at " + tick + ":\n" + a + b);
                }
            }
            run.tick(moves, tick);
        }
        assertTrue(looked > 40, "it was carried for " + looked + " ticks");
    }

    @Test
    void aJointThatAWaitingSequenceHoldsCountsWhereItIsHeld() throws IOException {
        Machine machine = engine();
        MachineMoves moves = MachineMoves.read(machine, json("engine_held.moves.json"));
        MachineRun run = new MachineRun();
        assertTrue(!run.start(moves, "feed", 0) && run.to(moves, "wheel", 90, 9, 0));
        assertTrue(run.start(moves, "feed", 11));
        for (int tick = 11; tick <= 22; tick++) {
            run.tick(moves, tick);
        }
        assertTrue(run.start(moves, "take", 22), run.hinders(moves, "take", 22));
        assertTrue(!run.to(moves, "wheel", 0, 9, 30), "it is held for both");
        neverJumps(machine, moves, run, 23, 80);
    }

    /** This file is wrong, since `rest` has the wheel elsewhere, and the Python reader refuses it. A data pack may bring it all the same. */
    @Test
    void aJointThatItsOwnMovesNeedElsewhereCountsWhereItIsHeld() throws IOException {
        Machine machine = engine();
        JsonObject json = json("engine.moves.json");
        json.getAsJsonObject("sequences").remove("again");
        JsonObject step = json.getAsJsonObject("sequences").getAsJsonObject("feed").getAsJsonArray("steps").get(0).getAsJsonObject();
        step.remove("wait");
        step.getAsJsonArray("moves").remove(2);
        json.add("needs", JsonParser.parseString("[{\"to move\": \"tap\", \"joint\": \"wheel\", \"at\": 90}]"));
        MachineMoves moves = MachineMoves.read(machine, json);
        MachineRun run = new MachineRun();
        assertTrue(run.to(moves, "wheel", 90, 9, 0) && run.start(moves, "feed", 11));
        neverJumps(machine, moves, run, 12, 71);
    }

    /** On a turret that turns as somebody aims, a shell goes from tray to barrel as if the turret stood still. */
    @Test
    void whatCarriesBothHoldersMayMove() {
        String joint = "\"mesh\": \"base\", \"axis\": [0, 1, 0], \"hinge\": [";
        JsonObject turret = JsonParser.parseString("{\"foot\": [0, 0, 0], \"things\": [{\"name\": \"shell\", \"mesh\": \"base\", \"at\": [3, 0, 0]}], \"parts\": [{\"name\": \"base\", \"parent\": null, \"mesh\": \"base\", \"hinge\": [0, 0, 0]},"
            + "{\"name\": \"turret\", \"parent\": \"base\", " + joint + "0, 0, 0], \"turn\": [-180, 180]}, {\"name\": \"tray\", \"parent\": \"turret\", " + joint + "3, 0, 0], \"slide\": [0, 5]},"
            + "{\"name\": \"barrel\", \"parent\": \"turret\", \"mesh\": \"base\", \"hinge\": [5, 5, 0]}]}").getAsJsonObject();
        JsonObject moves = JsonParser.parseString("{\"format\": 1, \"machine\": \"m\", \"rest\": {\"tray\": 0}, \"sequences\": {\"load\": {\"length\": 20, \"carried\": {\"shell\": [{\"by\": \"tray\", \"at\": 0}, {\"by\": \"barrel\", \"at\": 10}]},"
            + "\"steps\": [{\"name\": \"up\", \"start\": 0, \"length\": 10, \"moves\": [{\"joint\": \"tray\", \"from\": 0, \"to\": 5, \"start\": 0, \"length\": 10, \"curve\": \"even\"}]}]}}}").getAsJsonObject();
        Machine machine = Machine.read("m", turret);
        MachineMoves read = MachineMoves.read(machine, moves);
        MachineRun run = new MachineRun();
        assertTrue(run.start(read, "load", 0) && run.to(read, "turret", 90, 9, 0));
        Matrix4f[] lies = new Matrix4f[2];
        for (int k = 0; k < 2; k++) {
            double tick = 10 - 1e-6 * (1 - k);
            Hold hold = run.carries(read, tick).get(0);
            lies[k] = MachinePose.of(machine, run.at(machine, read, tick))[hold.by()].mul(hold.way());
        }
        assertTrue(lies[0].equals(lies[1], 1e-4f) && lies[1].getTranslation(new Vector3f()).distance(0, 5, -3) < 1e-3, "turned with the turret: " + lies[0] + lies[1]);
    }
}
