package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.crane.CranePlanner;
import java.util.Map;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** One grab on a portal, and a ram that takes what lies in the tray. */
class MachineCraneTest {
    private static final String MACHINE = """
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
    private static final String MOVES = """
        {"format": 1, "machine": "crane", "rest": {"ram": 0}, "sequences": {
          "ram": {"length": 20, "steps": [{"name": "all", "start": 0, "length": 20, "moves": [
              {"joint": "ram", "from": 0, "to": -3, "start": 0, "length": 10, "curve": "ease"}, {"joint": "ram", "from": -3, "to": 0, "start": 10, "length": 10, "curve": "ease"}],
              "marks": [{"name": "taken", "at": 5, "node": "ram", "server": true}]}]}}}""";
    private static final String FILE = """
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
        refused("moves a joint of the crane", MOVES.replace("\"rest\": {", "\"rest\": {\"jaw\": 0, ").replace("\"moves\": [", "\"moves\": [{\"joint\": \"jaw\", \"from\": 0, \"to\": 1, \"start\": 0, \"length\": 5, \"curve\": \"ease\"}, "), FILE);
        refused("needs a tray", MOVES, FILE.replace("\"places\": [0]", "\"places\": [6]"));
        refused("a closed place", MOVES, FILE.replace("[1, 5, -4, 4, 2]", "[5, 1, -4, 4, 2]"));
        refused("lacks \"speed\"", MOVES, FILE.replace("\"speed\"", "\"haste\""));
        refused("out of range", MOVES, FILE.replace("\"roll\": 0.5", "\"roll\": 1e300"));
    }

    private static void refused(String why, String moves, String file) {
        String wrong = String.valueOf(assertThrows(JsonParseException.class, () -> read(moves, file)).getMessage());
        assertTrue(wrong.contains(why), why + " is not in: " + wrong);
    }
}
