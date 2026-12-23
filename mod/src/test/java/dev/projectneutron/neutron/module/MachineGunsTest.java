package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.Direction;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** Two guns side by side on one cradle, muzzles to the north, loaded by one mark and fired by one each. */
class MachineGunsTest {
    private static final String MACHINE = """
        {"foot": [0, 0, 0], "parts": [
          {"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
          {"name": "cradle", "parent": "base", "mesh": "base", "hinge": [0, 5, 0], "axis": [1, 0, 0], "turn": [0, 30]},
          {"name": "left", "parent": "cradle", "mesh": "base", "hinge": [-2, 5, 0], "axis": [0, 0, 1], "slide": [0, 4]},
          {"name": "right", "parent": "cradle", "mesh": "base", "hinge": [2, 5, 0], "axis": [0, 0, 1], "slide": [0, 4]}],
         "points": [{"name": "breech left", "part": "left", "at": [-2, 5, 1]}, {"name": "muzzle left", "part": "left", "at": [-2, 5, -10]},
                    {"name": "breech right", "part": "right", "at": [2, 5, 1]}, {"name": "muzzle right", "part": "right", "at": [2, 5, -10]}]}""";
    private static final String MOVES = """
        {"format": 1, "machine": "twins", "rest": {"left": 0, "right": 0}, "sequences": {
          "load": {"length": 10, "steps": [{"name": "in", "start": 0, "length": 10, "marks": [{"name": "shells in", "at": 10, "node": "base", "server": true}, {"name": "clank", "at": 5, "node": "base"}]}]},
          "fire": {"length": 10, "steps": [{"name": "off", "start": 0, "length": 10, "marks": [{"name": "left off", "at": 1, "node": "left", "server": true}, {"name": "right off", "at": 7, "node": "right", "server": true}]}]},
          "rest": {"length": 10, "steps": []}}}""";
    private static final String GUNS = """
        {"left": {"make": 1, "shell": 1, "breech": "breech left", "muzzle": "muzzle left", "loaded": "shells in", "fired": "left off"},
         "right": {"make": 1, "shell": 1, "breech": "breech right", "muzzle": "muzzle right", "loaded": "shells in", "fired": "right off"}}""";

    private final Machine machine = Machine.read("twins", json(MACHINE));
    private final MachineMoves moves = MachineMoves.read(machine, json(MOVES));

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private String why(String sequence, String... loaded) {
        return MachineGuns.read(machine, moves, json(GUNS)).hinders(moves.sequences().get(sequence), Set.of(loaded));
    }

    @Test
    void aRoundStartsBeforeTheMouthWhereverTheGunPoints() {
        MachineGuns.Gun left = MachineGuns.read(machine, moves, json(GUNS)).guns().getFirst();
        MachineGuns.Bore level = left.bore(MachinePose.of(machine, Map.of()));
        assertTrue(level.start().distance(-2, 5, -10.25f) < 1e-4 && level.way().distance(0, 0, -1) < 1e-5, level.toString());
        Matrix4f[] raised = MachinePose.of(machine, Map.of(machine.part("cradle"), 30.0, machine.part("left"), 4.0));      // up, and four blocks back
        MachineGuns.Bore up = left.bore(raised);
        float s = 0.5f, c = (float) Math.sqrt(0.75);
        assertTrue(up.way().distance(0, s, -c) < 1e-4, up.toString());
        assertTrue(up.start().distance(-2, 5 + 6.25f * s, -6.25f * c) < 1e-3, up.toString());
    }

    @Test
    void theFrameOfTheFootTurnsTheBoreToo() {
        MachineGuns.Gun left = MachineGuns.read(machine, moves, json(GUNS)).guns().getFirst();
        Matrix4f[] places = MachinePose.of(machine, Map.of());
        Matrix4f frame = MachineFootEntity.frame(Direction.EAST, new Vector3f(), machine.foot());
        for (Matrix4f place : places) {
            frame.mul(place, place);
        }
        assertTrue(left.bore(places).way().distance(1, 0, 0) < 1e-5);
    }

    @Test
    void onlyALoadedGunFiresAndOnlyAnEmptyOneIsLoaded() {
        assertNull(why("load"));
        assertEquals("right is loaded already", why("load", "right"));
        assertEquals("no gun is loaded", why("fire"));
        assertNull(why("fire", "right"), "one that did not go off may be tried again");
        assertNull(why("rest", "left", "right"));
        assertNull(why("no such sequence"));
        assertNull(MachineGuns.NONE.hinders(moves.sequences().get("fire"), Set.of()));
    }

    private void refused(String part, Consumer<JsonObject> change) {
        JsonObject guns = json(GUNS);
        change.accept(guns.getAsJsonObject("left"));
        String said = assertThrows(JsonParseException.class, () -> MachineGuns.read(machine, moves, guns)).getMessage();
        assertTrue(said.contains(part), said);
    }

    @Test
    void whatCouldNeverBeLoadedOrFiredIsRefusedByName() {
        refused("no point \"mouth\"", gun -> gun.addProperty("muzzle", "mouth"));
        refused("breech and a muzzle apart", gun -> gun.addProperty("muzzle", "breech left"));
        refused("breech and a muzzle apart", gun -> gun.addProperty("muzzle", "muzzle right"));
        refused("called \"clank\"", gun -> gun.addProperty("loaded", "clank"));
        refused("by one mark", gun -> gun.addProperty("fired", "shells in"));
        refused("left needs", gun -> gun.remove("shell"));
        refused("left needs", gun -> gun.addProperty("colour", "red"));
        refused("the guns of twins", gun -> gun.addProperty("make", "big"));
    }
}
