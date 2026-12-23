package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MachineDriveTest {
    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    @Test
    void aControlTakesThreeSecondsFromNothingToAllAndAsLongBack() {
        int eased = 0;
        for (int tick = 1; tick <= 60; tick++) {
            eased = DriveControlEntity.next(eased, 15);
            assertEquals(tick, eased);
        }
        assertEquals(60, DriveControlEntity.next(60, 15), "and stays there");
        assertEquals(59, DriveControlEntity.next(60, 7));
        assertEquals(28, DriveControlEntity.next(28, 7), "at the half it stays too");
        assertEquals(0, DriveControlEntity.next(0, 0));
    }

    @Test
    void machinesHearOfItInTwelveSteps() {
        Set<Double> steps = new HashSet<>();
        for (int eased = 0; eased <= 60; eased++) {
            steps.add(Drives.step(eased));
        }
        assertEquals(13, steps.size());
        assertEquals(0, Drives.step(0));
        assertEquals(1 / 12.0, Drives.step(1), "the least drive turns something");
        assertEquals(1, Drives.step(60));
    }

    @Test
    void itNamesALoopOfItsMachineAndNothingElse() {
        Machine machine = Machine.read("m", json("{\"foot\": [0, 0, 0], \"parts\": [{\"name\": \"base\", \"parent\": null, \"mesh\": \"base\", \"hinge\": [0, 0, 0]}, {\"name\": \"wheel\", \"parent\": \"base\", \"mesh\": \"base\", \"hinge\": [0, 0, 0], \"axis\": [1, 0, 0], \"turn\": [-180, 180]}]}"));
        String turn = "\"length\": 20, \"steps\": [{\"name\": \"s\", \"start\": 0, \"length\": 20, \"moves\": [{\"joint\": \"wheel\", \"from\": 0, \"to\": 360, \"start\": 0, \"length\": 20, \"curve\": \"even\"}]}]";
        MachineMoves moves = MachineMoves.read(machine, json("{\"format\": 1, \"machine\": \"m\", \"rest\": {\"wheel\": 0}, \"sequences\": {\"turn\": {\"loop\": true, " + turn + "}, \"once\": {" + turn + "}}}"));
        assertEquals("turn", MachineDrive.read(machine, moves, json("{\"loop\": \"turn\"}")).loop());
        for (String wrong : new String[] {"{\"loop\": \"once\"}", "{\"loop\": \"spin\"}", "{}", "{\"loop\": \"turn\", \"pace\": 1}"}) {
            assertThrows(JsonParseException.class, () -> MachineDrive.read(machine, moves, json(wrong)), wrong);
        }
        assertTrue(assertThrows(JsonParseException.class, () -> MachineDrive.read(machine, null, json("{\"loop\": \"turn\"}"))).getMessage().contains("no loop turn"));
    }
}
