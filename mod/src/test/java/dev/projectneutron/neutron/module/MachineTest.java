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
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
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

    @Test
    void boxesCountFromTheHingeOfTheirPart() throws IOException {
        JsonObject json = engine();
        json.remove("boxes");
        assertTrue(Machine.read("engine", json).boxes().stream().allMatch(List::isEmpty), "a file without boxes is right too");
        json.add("boxes", JsonParser.parseString("[{\"part\": \"tap\", \"from\": [1, 2, 3], \"to\": [2, 4, 6], \"tilt\": {\"axis\": [0, 0, 1], \"degrees\": 90}}]"));
        Machine machine = Machine.read("engine", json);
        int tap = machine.part("tap");
        Machine.Box box = machine.boxes().get(tap).getFirst();
        Vector3f hinge = machine.parts().get(tap).hinge();
        assertEquals(new Vec3(1.5 - hinge.x, 3 - hinge.y, 4.5 - hinge.z).distanceTo(box.box().getCenter()), 0, 1e-6);
        assertEquals(0, box.tilt().transform(new Vector3f(1, 0, 0)).distance(0, 1, 0), 1e-6);
        assertTrue(machine.boxes().get(machine.part("wheel")).isEmpty());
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
        refused("no part nobody", json -> json.add("boxes", JsonParser.parseString("[{\"part\": \"nobody\", \"from\": [0, 0, 0], \"to\": [1, 1, 1]}]")));
        refused("no room in it", json -> json.add("boxes", JsonParser.parseString("[{\"part\": \"wheel\", \"from\": [0, 0, 0], \"to\": [1, 0, 1]}]")));
        refused("lacks \"to\"", json -> json.add("boxes", JsonParser.parseString("[{\"part\": \"wheel\", \"from\": [0, 0, 0]}]")));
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
