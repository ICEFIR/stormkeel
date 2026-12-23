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
        Machine machine = engine();
        MachineMoves moves = MachineMoves.read(machine, json("engine.moves.json"));
        int there = 0;
        for (JsonElement e : JsonParser.parseString(MachineTest.text("engine_loads.json")).getAsJsonArray()) {
            JsonArray row = e.getAsJsonArray();
            MachineClock clock = at(moves, row.get(0).getAsString(), row.get(1).getAsDouble());
            Map<Integer, Hold> carries = clock.carries(moves, 0);
            assertEquals(row.get(2).isJsonNull(), carries.isEmpty(), "whether it is there at " + row);
            if (carries.isEmpty()) {
                continue;
            }
            there++;
            Hold hold = carries.get(0);
            Matrix4f lies = MachinePose.of(machine, MachineMoves.joints(machine, clock.moves(moves, 0)))[hold.by()].mul(hold.way());
            Matrix4f gone = lies.mul(new Matrix4f().translation(machine.things().getFirst().at()).invertAffine());      // from where it lay at first, as the other reader tells it
            for (int i = 0; i < 3; i++) {
                for (int k = 0; k < 4; k++) {
                    assertEquals(row.get(2).getAsJsonArray().get(i).getAsJsonArray().get(k).getAsFloat(), gone.get(k, i), k < 3 ? 1e-3 : 8e-3, row + ", " + i + " " + k);
                }
            }
        }
        assertEquals(14, there);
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
        moves.getAsJsonObject("rest").remove("wheel");
        moves.getAsJsonObject("sequences").remove("again");
        moves.getAsJsonObject("sequences").getAsJsonObject("feed").getAsJsonArray("steps").get(0).getAsJsonObject().getAsJsonArray("moves").remove(2);
        moves.add("needs", JsonParser.parseString("[{\"to move\": \"tap\", \"joint\": \"wheel\", \"at\": 0, \"server\": true}]"));
        MachineMoves.read(Machine.read("engine", machine), moves);
        moves.getAsJsonArray("needs").get(0).getAsJsonObject().addProperty("at", 30);
        assertTrue(refused(machine, moves).contains("carries a thing while wheel is held at 30"));
        things.getAsJsonArray().add(things.getAsJsonArray().get(0));
        assertTrue(assertThrows(JsonParseException.class, () -> Machine.read("engine", machine)).getMessage().contains("no name of its own"));
    }
}
