package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.List;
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
          "fire": {"length": 10, "steps": [{"name": "off", "start": 0, "length": 10, "moves": [{"joint": "left", "from": 0, "to": 4, "start": 1, "length": 2, "curve": "brake 2"}], "marks": [{"name": "left off", "at": 1, "node": "left", "server": true}, {"name": "right off", "at": 7, "node": "right", "server": true}]}]},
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
        refused("no number of munitions.toml", gun -> gun.addProperty("make", "big"));
        for (double wrong : new double[] {0, 1.9, 256, 257, -1, 1e12}) {      // 257 would come out of its byte as 1
            refused("no number of munitions.toml", gun -> gun.addProperty("make", wrong));
            refused("no number of munitions.toml", gun -> gun.addProperty("shell", wrong));
        }
        for (String wrong : List.of("[1]", "\"1\"", "true", "null", "1.00000000000000001", "255.0000000000000000001")) {
            refused("no number of munitions.toml", gun -> gun.add("make", JsonParser.parseString(wrong)));
        }
    }

    /** With half the steam the tick ends after the mark, and the barrel is on its way back by then. The round starts where the mouth was at the mark. */
    @Test
    void aShotStartsWhereTheBarrelStoodAtTheMark() {
        MachineGuns guns = MachineGuns.read(machine, moves, json(GUNS));
        for (double pace : new double[] {1, 0.75, 0.6, 0.3}) {
            MachineRun run = new MachineRun();
            assertTrue(run.start(moves, "fire", 0) && (pace == 1 || run.pace(moves, pace, 0)));
            MachineClock.Fired fired = null;
            long now = 0;
            while (fired == null) {
                fired = run.tick(moves, ++now).fires().stream().findFirst().orElse(null);
            }
            assertEquals("left off", fired.mark().name());
            assertEquals(pace != 1, run.at(machine, moves, now).get(machine.part("left")) > 0.5, "whether the barrel has gone on since the mark, at pace " + pace);
            assertEquals(-10.25, guns.guns().getFirst().bore(MachinePose.of(machine, run.at(machine, moves, fired, now))).start().z, 1e-4, "at pace " + pace);
        }
        MachineRun late = new MachineRun();      // one tick that takes in both marks and the end
        assertTrue(late.start(moves, "fire", 0));
        var both = late.tick(moves, 50).fires();
        assertEquals(2, both.size());
        assertEquals(-10.25, guns.guns().getFirst().bore(MachinePose.of(machine, late.at(machine, moves, both.getFirst(), 50))).start().z, 1e-4);
        assertEquals(4, late.at(machine, moves, 50).get(machine.part("left")), 1e-6, "though it is long back by now");
    }

    private void refusedMoves(String part, String sequence, String mark, String wait) {
        JsonObject json = json(MOVES);
        JsonObject step = json.getAsJsonObject("sequences").getAsJsonObject(sequence).getAsJsonArray("steps").get(0).getAsJsonObject();
        if (mark != null) {
            step.getAsJsonArray("marks").add(json("{\"name\": \"" + mark + "\", \"at\": 9, \"node\": \"base\", \"server\": true}"));
        }
        if (wait != null) {
            step.addProperty("wait", wait);
        }
        MachineMoves changed = MachineMoves.read(machine, json);
        String said = assertThrows(JsonParseException.class, () -> MachineGuns.read(machine, changed, json(GUNS))).getMessage();
        assertTrue(said.contains(part), said);
    }

    /** A shell that goes into a full gun, or into one whose shot has not left yet, would be lost. */
    @Test
    void inOneRunAGunIsLoadedOrFiredOnce() {
        refusedMoves("left would be loaded or fired more than once while fire runs", "fire", "shells in", null);
        refusedMoves("left would be loaded or fired more than once while load runs", "load", "left off", null);
        refusedMoves("left would be loaded or fired more than once while load runs", "fire", null, "load");
    }
}
