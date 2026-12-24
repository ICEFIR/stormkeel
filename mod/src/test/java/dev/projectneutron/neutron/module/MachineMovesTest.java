package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/** An invented machine, written by `scripts/sequence_fixture.py`, moves here as the Python reader has it. */
class MachineMovesTest {
    private static final Set<String> PARTS = Set.of("lid a", "lid b", "lid c", "ladle", "tip", "wheel", "tap", "turret");

    private static final Map<String, MachineMoves.Joint> JOINTS = Map.of("lid a", slide(3), "lid b", slide(3), "lid c", slide(3), "ladle", slide(14.4), "tap", slide(5),
        "tip", new MachineMoves.Joint(0, 90, true), "wheel", new MachineMoves.Joint(-180, 180, true), "turret", new MachineMoves.Joint(-180, 180, true));

    private static MachineMoves.Joint slide(double most) {
        return new MachineMoves.Joint(0, most, false);
    }

    static JsonObject file(String name) throws IOException {
        try (var in = MachineMovesTest.class.getResourceAsStream("/moves/" + name)) {
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    static MachineMoves works() throws IOException {
        return MachineMoves.read("works", file("works.moves.json"), JOINTS, PARTS);
    }

    @Test
    void everyJointStandsWherePythonHasIt() throws IOException {
        MachineMoves works = works();
        JsonObject looks = file("works_looks.json");
        assertEquals(works.sequences().keySet(), looks.keySet());
        for (var seq : works.sequences().values()) {
            for (JsonElement e : looks.getAsJsonObject(seq.name()).getAsJsonArray("poses")) {
                JsonArray row = e.getAsJsonArray();
                double clock = row.get(0).getAsDouble();
                Map<String, Double> pose = seq.pose(clock);
                assertEquals(row.get(2).getAsJsonObject().keySet(), pose.keySet());
                pose.forEach((joint, v) -> assertEquals(row.get(2).getAsJsonObject().get(joint).getAsDouble(), v, 1e-7, () -> joint + " of " + seq.name() + " at " + clock));
                assertEquals(row.get(1).isJsonNull() ? null : row.get(1).getAsString(), seq.step(clock) == null ? null : seq.step(clock).name(), () -> seq.name() + " at " + clock);
            }
        }
    }

    @Test
    void theSameMarksPassInTheSameOrder() throws IOException {
        for (var seq : works().sequences().values()) {
            for (JsonElement e : file("works_looks.json").getAsJsonObject(seq.name()).getAsJsonArray("marks")) {
                JsonArray row = e.getAsJsonArray();
                List<String> expected = StreamSupport.stream(row.get(2).getAsJsonArray().spliterator(), false).map(JsonElement::getAsString).toList();
                assertEquals(expected, seq.passed(row.get(0).getAsDouble(), row.get(1).getAsDouble()).stream().map(MachineMoves.Mark::name).toList(), () -> seq.name() + " " + row);
            }
        }
    }

    @Test
    void whatElseTheFileSays() throws IOException {
        MachineMoves works = works();
        var load = works.sequences().get("load");
        assertEquals("vent", load.steps().getLast().await());
        assertEquals(List.of(true, true, true, true, false), load.marks().stream().map(MachineMoves.Mark::server).toList());
        assertEquals(new MachineMoves.Ride(40, "tip"), load.carried().get("shell").get(1));
        assertNull(load.carried().get("shell").get(2).by());
        assertEquals(new MachineMoves.Need("ladle", "turret", 0, true), works.needs().getFirst());
        assertTrue(works.sequences().get("round").loop());
    }

    private static void refused(String why, Consumer<JsonObject> damage) throws IOException {
        JsonObject json = file("works.moves.json");
        damage.accept(json);
        String said = assertThrows(JsonParseException.class, () -> MachineMoves.read("works", json, JOINTS, PARTS)).getMessage();
        assertTrue(said.startsWith("works: ") && said.contains(why), said);
    }

    private static JsonObject sequence(JsonObject json, String name) {
        return json.getAsJsonObject("sequences").getAsJsonObject(name);
    }

    private static JsonObject need(String move, double at) {
        return JsonParser.parseString("{\"to move\": \"" + move + "\", \"joint\": \"turret\", \"at\": " + at + ", \"server\": true}").getAsJsonObject();
    }

    private static JsonObject first(JsonObject json, String sequence) {
        return sequence(json, sequence).getAsJsonArray("steps").get(0).getAsJsonObject();
    }

    private static JsonObject step(JsonObject json, int i) {
        return sequence(json, "load").getAsJsonArray("steps").get(i).getAsJsonObject();
    }

    private static JsonObject move(JsonObject json, int step, int i) {
        return step(json, step).getAsJsonArray("moves").get(i).getAsJsonObject();
    }

    @Test
    void damagedFilesAreRefusedByName() throws IOException {
        refused("this reads format 1", json -> json.addProperty("format", 2));
        refused("lacks \"rest\"", json -> json.remove("rest"));
        refused("unknown field \"speed\"", json -> move(json, 0, 0).addProperty("speed", 2));
        refused("there is no joint claw", json -> move(json, 0, 0).addProperty("joint", "claw"));
        refused("rest does not say where turret stands", json -> move(json, 0, 0).addProperty("joint", "turret"));
        refused("there is no curve bounce", json -> move(json, 0, 0).addProperty("curve", "bounce"));
        refused("there is no curve power 5", json -> move(json, 0, 0).addProperty("curve", "power 5"));
        refused("no whole number of ticks", json -> move(json, 0, 0).addProperty("start", 0.5));
        refused("no number in range", json -> move(json, 0, 0).addProperty("to", 1e300));
        refused("no number in range", json -> move(json, 0, 0).addProperty("to", "7"));
        refused("no number in range", json -> move(json, 0, 0).add("to", null));
        refused("moves on after its step, or not at all", json -> move(json, 0, 0).addProperty("length", 0));
        refused("moves on after its step", json -> step(json, 2).getAsJsonObject("repeat").addProperty("every", 1_000_000));
        refused("two moves of tip overlap", json -> move(json, 1, 1).addProperty("start", 8));
        refused("there is no part claw", json -> step(json, 3).getAsJsonArray("marks").get(0).getAsJsonObject().addProperty("node", "claw"));
        refused("tip cannot go to 91", json -> move(json, 1, 0).addProperty("to", 91));
        refused("ladle cannot go to -1", json -> json.getAsJsonObject("rest").addProperty("ladle", -1));
        refused("tip stands at 21.0 at tick 37, but its move begins at 20.5", json -> move(json, 1, 0).addProperty("to", 21));
        refused("ladle is under way at a wait", json -> step(json, 2).addProperty("wait", "steam"));
        refused("on the very tick at which it waits", json -> step(json, 3).getAsJsonArray("marks").get(1).getAsJsonObject().addProperty("at", 0));
        refused("round does not close: wheel begins at 90.0 and ends at 449.0", json -> first(json, "round").getAsJsonArray("moves").get(0).getAsJsonObject().addProperty("to", 449));
        refused("vent must end as it began, because load waits for it: tap", json -> first(json, "vent").getAsJsonArray("moves").get(1).getAsJsonObject().addProperty("to", 1));
        refused("needs: turret is not in rest: name it there", json -> json.getAsJsonArray("needs").get(0).getAsJsonObject().remove("server"));
        refused("needs: lid a is in rest, so the server does not steer it", json -> json.getAsJsonArray("needs").get(1).getAsJsonObject().addProperty("server", true));
        refused("lid a cannot go to 4.0", json -> json.getAsJsonArray("needs").get(1).getAsJsonObject().addProperty("at", 4));
        refused("which cannot be together", json -> json.getAsJsonArray("needs").add(need("ladle", 5)));
        refused("can never start: tip asks for turret at 5.0", json -> json.getAsJsonArray("needs").add(need("tip", 5)));
        refused("vent can never start", json -> json.getAsJsonArray("needs").add(need("tap", 5)));          // with load, which waits for it
        refused("repeat needs names that differ", json -> step(json, 2).getAsJsonObject("repeat").add("each", new JsonArray()));
        refused("repeat needs names that differ", json -> step(json, 2).getAsJsonObject("repeat").getAsJsonArray("each").add("a"));
        refused("two steps have the same name", json -> step(json, 1).addProperty("name", "lids"));
        refused("a mark for the server is there twice", json -> step(json, 2).getAsJsonArray("marks").get(0).getAsJsonObject().addProperty("name", "clack"));
        refused("a name has 65 letters", json -> step(json, 1).addProperty("name", "x".repeat(65)));
        refused("round is a loop", json -> first(json, "round").getAsJsonArray("marks").get(0).getAsJsonObject().addProperty("server", true));
        refused("vent begins where load waits for it", json -> sequence(json, "vent").addProperty("after", "load"));
        refused("ends after its sequence", json -> sequence(json, "load").addProperty("length", 80));
        refused("has a mark after its end", json -> step(json, 3).getAsJsonArray("marks").get(0).getAsJsonObject().addProperty("at", 31));
        refused("two waits name \"vent\"", json -> step(json, 0).addProperty("wait", "vent"));
        refused("comes after itself", json -> sequence(json, "load").addProperty("after", "round"));
        refused("there is no joint turret 2", json -> json.getAsJsonArray("needs").get(0).getAsJsonObject().addProperty("joint", "turret 2"));
        refused("there is no sequence nobody", json -> sequence(json, "start").addProperty("after", "nobody"));
        refused("only the last may be null", json -> sequence(json, "load").getAsJsonObject("carried").getAsJsonArray("shell").get(0).getAsJsonObject().add("by", null));
        refused("loop is not true or false", json -> sequence(json, "load").addProperty("loop", 1));
        refused("works: ", json -> json.add("sequences", new JsonArray()));
        refused("works: ", json -> sequence(json, "load").addProperty("steps", 3));
    }
}
