package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.resources.ResourceLocation;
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

    private static final Machine COGS = Machine.read("m", json("{\"foot\": [0, 0, 0], \"parts\": [{\"name\": \"base\", \"parent\": null, \"mesh\": \"base\", \"hinge\": [0, 0, 0]}, {\"name\": \"wheel\", \"parent\": \"base\", \"mesh\": \"base\", \"hinge\": [0, 0, 0], \"axis\": [1, 0, 0], \"turn\": [-180, 180]}]}"));

    private static String loop(String name, int from, int to, String more) {
        return "\"" + name + "\": {" + more + "\"length\": 100, \"steps\": [{\"name\": \"s\", \"start\": 0, \"length\": 100, \"moves\": [{\"joint\": \"wheel\", \"from\": " + from + ", \"to\": " + to + ", \"start\": 0, \"length\": 100, \"curve\": \"even\"}]}]}";
    }

    private static MachineMoves moves(int rest, String... sequences) {
        return MachineMoves.read(COGS, json("{\"format\": 1, \"machine\": \"m\", \"rest\": {\"wheel\": " + rest + "}, \"sequences\": {" + String.join(", ", sequences) + "}}"));
    }

    /** A wheel that rests at 30, and two loops, 10.8 degrees a tick and 3.6 the other way. */
    private final MachineMoves two = moves(30, loop("turn", 30, 1110, "\"loop\": true, "), loop("back", 30, -330, "\"loop\": true, "));
    private MachineRun run = new MachineRun();
    private long now = 1000;

    private double wheel() {
        return run.at(COGS, two, now).getOrDefault(COGS.part("wheel"), Double.NaN);
    }

    private void until(int ticks, String loop, double pace) {
        for (int k = 0; k < ticks; k++) {
            now++;
            run.follow(two, loop, pace, now);
            run.tick(two, now);
        }
    }

    private void reload() {
        var saved = run.save(two, now);
        run = new MachineRun();
        run.load(saved);
        run.wake(now);
    }

    @Test
    void anotherLoopTakesOverFromWhereTheOldOneStood() {
        for (double old : new double[] {1, 0}) {      // also one that stands for want of drive
            run = new MachineRun();
            until(20, "turn", 1);
            until(5, "turn", old);
            double stood = wheel();
            reload();
            assertEquals(stood, wheel(), 1e-6);
            run.follow(two, "back", 1, now);
            assertTrue(run.clock().idle(), "the old one is left");
            assertEquals(stood, wheel(), 1e-6, "where it stood");
            until(110, "back", 1);
            assertEquals("back", run.clock().sequence());
            assertEquals(1, run.clock().pace());
        }
    }

    @Test
    void withoutALoopTheOldOneIsLeftAndStands() {
        until(20, "turn", 1);
        reload();
        until(1, null, 0);
        double stood = wheel();
        assertTrue(run.clock().idle() && stood > 200, "at " + stood);
        until(50, null, 0);
        assertEquals(stood, wheel(), 1e-6);
    }

    /** The machine is held for somebody while its wheel is not where the loop begins. The drive goes on asking; the wheel stays, and then does what it was about to do. */
    @Test
    void whileItIsHeldNothingGoesHome() {
        for (boolean rests : new boolean[] {true, false}) {
            run = new MachineRun();
            assertTrue(run.to(two, "wheel", 80, rests ? 100 : 1, now));
            until(49, null, 0);
            double stood = rests ? 80 : 79;     // one tick before it is there, so that a drive which asks for a later moment would take it for resting
            assertEquals(stood, wheel(), 1e-6);
            long held = now;
            for (int k = 0; k < 200; k++) {     // as the server does it: every tick it tries, and is held again
                now++;
                run.goOn(now - 1);
                run.waitAt(now - 1);
                run.follow(two, "turn", 1, now);
                run.tick(two, now);
                assertEquals(stood, wheel(), 1e-6, "held since " + held + ", at " + now);
                assertTrue(run.clock().idle(), "no loop begins from there");
            }
            run.goOn(now);
            double most = wheel();
            for (int k = 0; k < 250 && run.clock().idle(); k++) {
                until(1, "turn", 1);
                most = Math.max(most, wheel());
            }
            assertEquals(80, most, 0.1, "it first ends the way it was on");
            assertEquals("turn", run.clock().sequence(), "then it goes home, and the loop begins");
            assertEquals(30, wheel(), 1e-6);
        }
    }

    @Test
    void whatSomebodyElseStartedIsLeftAlone() {
        assertTrue(run.start(two, "back", now));
        until(20, null, 0);
        assertEquals("back", run.clock().sequence());
        until(20, "turn", 1);
        assertEquals("back", run.clock().sequence());
        assertEquals(1, run.clock().pace());
    }

    @Test
    void aNewMachineStartsFromWhereItRests() {
        until(1, "turn", 1);
        assertEquals("turn", run.clock().sequence());
        assertEquals(30, wheel(), 1e-6);
        until(1, "turn", 1);
        assertTrue(wheel() > 35);
        MachineMoves later = moves(0, loop("setup", 0, 90, ""), loop("turn", 90, 450, "\"after\": \"setup\", \"loop\": true, "));
        String said = assertThrows(JsonParseException.class, () -> MachineDrive.read(COGS, later, json("{\"loop\": \"turn\"}"))).getMessage();
        assertEquals("turn must begin at rest, but wheel rests at 0.0 and the loop begins at 90.0", said);
        assertEquals("back", MachineDrive.read(COGS, two, json("{\"loop\": \"back\"}")).loop());
    }

    /** As a reload does it, with files that are wrong in every way beside one that is good. */
    @Test
    void aFileThatIsNoGoodDoesNotStopTheOthers() {
        String machine = "{\"foot\": [0, 0, 0], \"parts\": [{\"name\": \"base\", \"parent\": null, \"mesh\": \"base\", \"hinge\": [0, 0, 0]}, {\"name\": \"wheel\", \"parent\": \"base\", \"mesh\": \"base\", \"hinge\": [0, 0, 0], \"axis\": [1, 0, 0], \"turn\": [-180, 180]}]}";
        String moves = "{\"format\": 1, \"machine\": \"m\", \"rest\": {\"wheel\": 0}, \"sequences\": {" + loop("turn", 0, 360, "\"loop\": true, ") + "}}";
        Map<ResourceLocation, String> files = new TreeMap<>();
        Map<ResourceLocation, Machine> machines = new TreeMap<>();
        Map<ResourceLocation, MachineMoves> does = new TreeMap<>();
        List<String> wrong = List.of("{\"loop\": \"turn\"}", "[]", "", "null", "3", "{", "\"turn\"", "{\"loop\": []}", "{\"loop\": null}", "{\"loop\": {\"a\": 1}}", "{\"loop\": \"spin\"}");
        for (int k = 0; k <= wrong.size(); k++) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("drivetest", "m" + k);
            if (k > 0) {      // the first one belongs to no machine
                machines.put(id, Machine.read(id.toString(), json(machine)));
                does.put(id, MachineMoves.read(machines.get(id), json(moves)));
            }
            files.put(id, k < wrong.size() ? wrong.get(k) : "{\"loop\": \"turn\"}");
        }
        for (var kind : List.of(new ServerFiles<Object>("machine_drives", MachineDrive::read, "none"), new ServerFiles<Object>("machine_guns", MachineGuns::read, "none"))) {
            kind.take(kind.check(new Machines.Texts(files, Map.of()), machines, does));
            for (int k = 0; k < wrong.size(); k++) {
                assertEquals("none", kind.of(ResourceLocation.fromNamespaceAndPath("drivetest", "m" + k)), wrong.get(k));
            }
        }
        ServerFiles<MachineDrive> drives = new ServerFiles<>("machine_drives", MachineDrive::read, MachineDrive.NONE);
        drives.take(drives.check(new Machines.Texts(files, Map.of()), machines, does));
        assertEquals("turn", drives.of(ResourceLocation.fromNamespaceAndPath("drivetest", "m" + wrong.size())).loop());
    }
}
