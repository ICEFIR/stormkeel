package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Consumer;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

/** An invented engine, written by `scripts/machine_fixture.py`, stands here as the Python model has it. */
class MachineTest {
    static String text(String name) throws IOException {
        try (var in = MachineTest.class.getResourceAsStream("/machine/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject engine() throws IOException {
        return JsonParser.parseString(text("engine.json")).getAsJsonObject();
    }

    @Test
    void everyPartStandsWhereThePythonModelHasIt() throws IOException {
        Machine machine = Machine.read("engine", engine());
        for (JsonElement e : JsonParser.parseString(text("engine_poses.json")).getAsJsonArray()) {
            double wheel = e.getAsJsonObject().get("wheel").getAsDouble();
            Matrix4f[] places = MachinePose.of(machine, Map.of(machine.part("wheel"), wheel));
            for (var row : e.getAsJsonObject().getAsJsonObject("parts").entrySet()) {
                Matrix4f m = places[machine.part(row.getKey())];
                JsonArray at = row.getValue().getAsJsonObject().getAsJsonArray("at"), turn = row.getValue().getAsJsonObject().getAsJsonArray("turn");
                for (int i = 0; i < 3; i++) {
                    assertEquals(at.get(i).getAsFloat(), m.get(3, i), 6e-3, row.getKey() + " at " + wheel);   // the crank is read from a list of corners
                    for (int k = 0; k < 3; k++) {
                        assertEquals(turn.get(i).getAsJsonArray().get(k).getAsFloat(), m.get(k, i), 2e-3, row.getKey() + " turned at " + wheel);
                    }
                }
            }
        }
    }

    @Test
    void aWheelTurnsWithoutEndAndATapStopsAtItsEnd() throws IOException {
        Machine machine = Machine.read("engine", engine());
        int wheel = machine.part("wheel"), tap = machine.part("tap"), head = machine.part("head");
        assertEquals(90, MachinePose.value(machine, tap, Map.of(tap, 500.0)));
        assertEquals(500, MachinePose.value(machine, wheel, Map.of(wheel, 500.0)));
        assertEquals(MachinePose.value(machine, head, Map.of(wheel, 140.0)), MachinePose.value(machine, head, Map.of(wheel, 140.0 + 360 * 1000)), 1e-3);
    }

    private static void refused(String why, Consumer<JsonObject> damage) throws IOException {
        JsonObject json = engine();
        damage.accept(json);
        String said = assertThrows(JsonParseException.class, () -> Machine.read("engine", json)).getMessage();
        assertTrue(said.startsWith("engine: ") && said.contains(why), said);
    }

    private static JsonObject part(JsonObject json, int i) {
        return json.getAsJsonArray("parts").get(i).getAsJsonObject();
    }

    @Test
    void damagedFilesAreRefusedByName() throws IOException {
        refused("lacks \"parts\"", json -> json.remove("parts"));
        refused("there is no part nobody", json -> part(json, 1).addProperty("parent", "nobody"));
        refused("two parts are called base", json -> part(json, 1).addProperty("name", "base"));
        refused("must stand behind", json -> part(json, 1).addProperty("parent", "tap"));
        refused("lacks \"mesh\"", json -> part(json, 2).remove("mesh"));
        refused("not one block long", json -> part(json, 1).add("axis", JsonParser.parseString("[0, 2, 0]")));
        refused("from a least to a most", json -> part(json, 1).add("turn", JsonParser.parseString("[5, -5]")));
        refused("follows itself", json -> json.getAsJsonObject("geared").add("wheel", JsonParser.parseString("[\"needle\", 1]")));
        refused("do not rise", json -> json.getAsJsonObject("geared").add("head", JsonParser.parseString("[\"wheel\", [[0, 0], [0, 1]]]")));
        refused("does not move", json -> json.getAsJsonObject("geared").add("head", JsonParser.parseString("[\"base\", 1]")));
    }
}
