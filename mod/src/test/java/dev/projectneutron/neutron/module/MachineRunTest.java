package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * On the invented machine of {@link MachineMovesTest}: `load` lasts 90 ticks, has server marks at 36, 42, 48 and 90, and waits at 60 for `vent`,
 * which lasts 14. It begins only with the turret at 0. Every change made through `change` proves that nothing jumps.
 */
class MachineRunTest {
    private static final long T = 5000;

    private final Machine machine = machine(json -> {});
    private final MachineMoves works = MachineMoves.read(machine, MachineMovesTest.file("works.moves.json"));
    private final List<String> fired = new ArrayList<>();
    private MachineRun run;
    private long now;

    MachineRunTest() throws IOException {}

    private static Machine machine(Consumer<JsonObject> change) {
        StringBuilder rows = new StringBuilder("{\"name\": \"base\", \"parent\": null, \"mesh\": \"base\", \"hinge\": [0, 0, 0]}");
        Map.of("lid a", "\"slide\": [0, 3]", "lid b", "\"slide\": [0, 3]", "lid c", "\"slide\": [0, 3]", "ladle", "\"slide\": [0, 14.4]", "tap", "\"slide\": [0, 5]", "tip", "\"turn\": [0, 90]",
            "wheel", "\"turn\": [-180, 180]", "turret", "\"turn\": [-180, 180]", "hand", "\"turn\": [-180, 180]", "rod", "\"slide\": [0, 2]")
            .forEach((name, way) -> rows.append(", {\"name\": \"" + name + "\", \"parent\": \"base\", \"mesh\": \"base\", \"hinge\": [0, 0, 0], \"axis\": [0, 1, 0], " + way + "}"));
        JsonObject json = JsonParser.parseString("{\"foot\": [0, 0, 0], \"parts\": [" + rows + "], \"geared\": {\"hand\": [\"wheel\", 2], \"rod\": [\"wheel\", [[0, 0], [90, 2], [360, 0]]]}, \"things\": [{\"name\": \"shell\", \"mesh\": \"base\", \"at\": [0, 0, 0]}]}").getAsJsonObject();
        change.accept(json);
        return Machine.read("works", json);
    }

    @BeforeEach
    void fresh() {
        run = new MachineRun();
        now = T;
        fired.clear();
    }

    private double at(String joint, double tick) {
        return MachinePose.value(machine, machine.part(joint), run.at(machine, works, tick));
    }

    /** Where every part that can move stands, those that follow included. */
    private List<Double> all(double tick) {
        return machine.parts().stream().filter(p -> p.axis() != null).map(p -> at(p.name(), tick)).toList();
    }

    private void change(BooleanSupplier how) {
        List<Double> before = all(now);
        assertTrue(how.getAsBoolean());
        List<Double> after = all(now);
        for (int i = 0; i < before.size(); i++) {
            assertEquals(before.get(i), after.get(i), 1e-3, "a jump at " + now);
        }
    }

    private void start(String sequence) {
        assertNull(run.hinders(works, sequence, now));
        change(() -> run.start(works, sequence, now));
    }

    /** The server ticks until then; what ends in between may not jump either. */
    private void until(long tick) {
        while (now < tick) {
            now++;
            List<Double> before = all(now);
            fired.addAll(names(run.tick(works, now).fires()));
            assertEquals(before, all(now));
        }
    }

    private static List<String> names(List<MachineClock.Fired> marks) {
        return marks.stream().map(fired -> fired.mark().name()).toList();
    }

    @Test
    void aSequenceTakesItsJointsAndGivesThemBackWhereItLeftThem() {
        assertEquals(14.4, at("ladle", now), 1e-6);                             // nobody has moved it: it rests where the file says
        start("load");
        assertEquals(Set.of("ladle", "tip", "lid a", "lid b", "lid c", "turret"), run.clock().holds(works));
        until(T + 20);
        assertFalse(run.to(works, "ladle", 3, 1, now));
        assertFalse(run.free(works, "turret"));                          // it does not move, but has to stand
        change(() -> run.to(works, "wheel", 30, 1, now));                // free
        until(T + 60);
        assertEquals("vent", run.clock().awaits(works, now));
        assertTrue(run.free(works, "tap"));
        until(T + 75);
        start("vent");
        assertFalse(run.free(works, "tap") || run.free(works, "ladle"));
        until(T + 89);
        assertEquals("load", run.clock().sequence());
        assertTrue(run.free(works, "tap"));
        until(T + 118);
        assertFalse(run.clock().idle());
        until(T + 119);
        assertTrue(run.clock().idle());
        assertEquals(List.of("clack a", "clack b", "clack c", "done"), fired);
        assertEquals(List.of(2.0, 0.0, 3.0, 30.0), List.of(at("ladle", now + 500), at("tip", now), at("lid b", now), at("wheel", now)));
        change(() -> run.to(works, "ladle", 14.4, 1, now));              // and a goal may move it on from there
        assertEquals(4, at("ladle", now + 2));
    }

    @Test
    void itStartsOnlyWhereItsJointsStand() {
        run.to(works, "ladle", 10, 1, now);
        assertEquals("ladle does not stand at 14.4", run.hinders(works, "load", now + 50));
        run.to(works, "ladle", 14.4, 0.1, now + 50);
        assertEquals("ladle does not stand at 14.4", run.hinders(works, "load", now + 60));
        assertNull(run.hinders(works, "load", now + 100));
        run.to(works, "turret", 5, 1, now);
        assertEquals("turret does not stand at 0.0", run.hinders(works, "load", now + 100));
        assertEquals("vent runs only while another sequence waits for it", run.hinders(works, "vent", now));
        assertEquals("there is no sequence dance", run.hinders(works, "dance", now));
        assertFalse(run.start(works, "load", now + 100));
        assertTrue(run.clock().idle());
    }

    @Test
    void nothingRunsPastAWait() {
        start("load");
        assertEquals(12.25, run.clock().at(works, T + 12.25));
        assertEquals(0, run.clock().at(works, T - 3));                    // a client that draws a little behind
        assertEquals(60, run.clock().at(works, T + 400));                 // also for a client that nobody has told
        assertFalse(run.release(works, "vent", T + 400));                 // that one ends by itself
        assertFalse(run.release(works, "steam", T + 400));
        assertEquals("load is running", run.hinders(works, "start", T + 400));
    }

    @Test
    void aChangeOfPaceKeepsTheExactPlace() {
        start("load");
        now = T + 7;
        change(() -> run.pace(works, 0.3, now));
        assertEquals(7 + 0.3 * 10, run.clock().at(works, T + 17));
        now = T + 17;
        change(() -> run.pace(works, 0, now));
        double here = run.clock().at(works, now);
        now = T + 9000;
        change(() -> run.pace(works, -1, now));
        assertEquals(here - 2, run.clock().at(works, now + 2));
        for (double wrong : new double[] {1.5, -2, Double.NaN}) {
            assertFalse(run.pace(works, wrong, now));
        }
    }

    @Test
    void backAllTheWayItIsOver() {
        start("load");
        until(T + 30);
        change(() -> run.pace(works, -1, now));
        until(T + 59);
        assertFalse(run.clock().idle());
        until(T + 60);
        assertTrue(run.clock().idle());
        assertEquals(14.4, at("ladle", now), 1e-6);
        start("load");                                                    // and may begin anew
        assertEquals(2, run.clock().run());
    }

    @Test
    void itGoesBackOnlyToTheLastServerMarkAndFiresNothingThere() {
        start("load");
        until(T + 45);
        change(() -> run.pace(works, -1, now));
        until(T + 60);
        assertEquals(42, run.clock().at(works, now));
        assertEquals(2, fired.size());
        change(() -> run.pace(works, 1, now));
        until(T + 70);
        assertEquals(List.of("clack a", "clack b", "clack c"), fired);
    }

    @Test
    void aSequenceThatIsTakenBackAtAWaitLeavesTheOtherOneWaiting() {
        start("load");
        until(T + 60);
        start("vent");
        until(T + 65);
        change(() -> run.pace(works, -1, now));
        until(T + 70);
        assertEquals("load", run.clock().sequence());
        assertEquals("vent", run.clock().awaits(works, now + 100));
        assertEquals(60, run.clock().at(works, now + 100));
    }

    @Test
    void aServerMarkFiresOnceHoweverLongATickIsAndAlsoAfterSaving() {
        start("load");
        for (long t : new long[] {T, T + 50, T + 100}) {
            fired.addAll(names(run.tick(works, t).fires()));
        }
        assertEquals(List.of("clack a", "clack b", "clack c"), fired);

        fresh();
        start("load");
        until(T + 60);
        start("vent");
        for (int k = 0; k < 50; k++) {                                   // saved and opened again after every tick, a long time later
            CompoundTag saved = run.save(works, now);
            List<Double> before = all(now);
            now += 777;
            run = new MachineRun();
            run.load(saved);
            assertEquals(before, all(now + 5));                          // asleep: nobody has woken it
            run.wake(now);
            assertEquals(before, all(now));
            until(now + 1);
        }
        assertEquals(List.of("clack a", "clack b", "clack c", "done"), fired);
        assertTrue(run.clock().idle());
    }

    @Test
    void aPlayerWhoComesLateSeesTheSame() {
        start("load");
        run.to(works, "wheel", 200, 1.5, now);
        until(T + 60);
        start("vent");
        MachineRun other = new MachineRun(), mine = run;
        other.load(run.tell(works, now));
        for (double t = now; t < now + 14; t += 0.3) {
            List<Double> here = all(t);
            run = other;
            assertEquals(here, all(t));
            run = mine;
        }
    }

    @Test
    void aLoopRunsUntilItIsLeft() {
        start("load");
        until(T + 60);
        start("vent");
        until(T + 200);
        start("start");
        until(T + 220);
        start("round");
        long begun = now;
        assertEquals(90.0 + 9 * 5, at("wheel", begun + 40 * 1000 + 5), 1e-6);
        assertEquals("round is running", run.hinders(works, "load", begun + 100_000));
        assertFalse(run.pace(works, -1, begun + 5));
        until(begun + 50);
        change(() -> run.leave(works, now));
        assertEquals(180, at("wheel", now + 90));
        assertEquals("wheel does not stand at 0.0", run.hinders(works, "start", now));
        assertFalse(run.leave(works, now));
    }

    @Test
    void aClientHearsEachMarkOnceAndNothingOld() {
        MachineClock round = MachineClock.IDLE.start(works, "round", null, T), load = MachineClock.IDLE.start(works, "load", null, T);
        List<String> heard = new ArrayList<>();
        for (double t = T - 2; t < T + 85; t += 0.4) {
            heard.addAll(round.heard(works, t - 0.4, t).stream().map(MachineMoves.Mark::name).toList());
        }
        assertEquals(List.of("first", "click", "last", "first", "click", "last", "first"), heard);
        assertEquals(List.of(), round.heard(works, T, T + 2024));         // it was away: 2013 is more than half a second ago
        assertEquals(List.of("click"), round.heard(works, T, T + 2013).stream().map(MachineMoves.Mark::name).toList());
        assertEquals(List.of(), load.paced(works, -1, T + 50).heard(works, T + 50, T + 60));
        assertEquals(List.of(), load.paced(works, 0.5, T + 50).heard(works, T + 20, T + 50.5));      // what the change jumps over was played before
    }

    @Test
    void whatNoLongerFitsTheFileIsDropped() {
        start("load");
        until(T + 20);
        CompoundTag good = run.save(works, now);
        List<Double> before = all(now);
        List<Consumer<CompoundTag>> damage = List.of(t -> t.putString("sequence", "gone"), t -> t.putDouble("value", 1e9), t -> t.putDouble("value", Double.NaN), t -> t.putDouble("pace", 7),
            t -> t.putInt("fired", 99), t -> t.putInt("released", -1), t -> t.put("under", t.copy()));
        for (var d : damage) {
            CompoundTag tag = good.copy();
            d.accept(tag.getCompound("clock"));
            run = new MachineRun();
            run.load(tag);
            run.wake(now);
            all(now + 3);
            run.moved();
            run.tick(works, now);
            assertTrue(run.clock().idle());
            assertEquals(before, all(now), "all stay where the world had them");
            for (String joint : List.of("ladle", "tip")) {
                run.to(works, joint, works.rest().get(joint), 100, now);  // and goals bring them home
            }
            assertNull(run.hinders(works, "load", now + 1));
        }
        run.load(good);
        run.wake(now);
        assertEquals(20, run.clock().at(works, now));
    }

    @Test
    void whenTheFileChangesNothingJumps() throws IOException {
        JsonObject less = MachineMovesTest.file("works.moves.json");
        for (String gone : List.of("load", "vent", "start", "round")) {
            less.getAsJsonObject("sequences").remove(gone);
        }
        MachineMoves other = MachineMoves.read(machine, less);
        for (MachineMoves next : new MachineMoves[] {null, other}) {
            fresh();
            start("load");
            until(T + 20);
            CompoundTag saved = run.save(works, now);
            double ladle = at("ladle", now), tip = at("tip", now);
            assertTrue(ladle > 1 && ladle < 14);
            assertTrue(run.tick(next, now).told());                       // reloaded while it runs
            assertTrue(run.clock().idle());
            assertEquals(ladle, run.at(machine, next, now + 50).get(machine.part("ladle")), 1e-9);

            run = new MachineRun();                                       // or opened again with that file
            run.load(saved);
            run.wake(now);
            run.tick(next, now);
            assertEquals(ladle, run.at(machine, next, now + 50).get(machine.part("ladle")), 1e-9);
            assertEquals(tip, run.at(machine, next, now + 50).get(machine.part("tip")), 1e-9);
        }
    }

    @Test
    void aMarkAtTheVeryEndIsNotLostWhenItStopsThere() {
        for (double pace : new double[] {0, -1}) {
            fresh();
            start("load");
            until(T + 60);
            start("vent");
            until(T + 103);
            now++;                                                        // the last tick, and the pace changes before the foot is ticked
            change(() -> run.pace(works, pace, now));
            fired.addAll(names(run.tick(works, now).fires()));
            assertTrue(fired.contains("done"));
            assertEquals(pace < 0, run.clock().idle());                   // past the last mark there is no way back
            until(T + 110);
            run.pace(works, 1, now);
            until(T + 130);
            assertEquals(1, fired.stream().filter("done"::equals).count());
            assertTrue(run.clock().idle());
        }
    }

    @Test
    void aClickAfterASequenceSendsNothingOffWithoutEnd() {
        run.to(works, "ladle", 10, 0.5, now);
        run.to(works, "ladle", 14.4, 0.5, now + 50);
        now = T + 100;
        start("load");
        until(now + 60);
        start("vent");
        until(now + 60);
        assertTrue(run.clock().idle());
        assertFalse(run.joints().again("ladle", now));
        assertEquals(2, at("ladle", now + 2000));
        run.joints().on("wheel", 3, now);                                 // a wheel runs on as before
        run.joints().rest("wheel", 30, now + 5);
        assertTrue(run.joints().again("wheel", now + 9));
        assertEquals(36, at("wheel", now + 11));
    }

    @Test
    void theWorldHearsOnceMoreOfWhatHasGoneOnByItself() {
        assertFalse(run.moved());
        start("load");
        until(T + 61);
        assertTrue(run.moved());                                          // it waits now, but the world has last heard of the start
        change(() -> run.pace(works, 0, now));
        assertFalse(run.moved());
        run.to(works, "wheel", 30, 1, now);
        assertTrue(run.moved());
    }

    @Test
    void aMarkThatIsPassedFiresAlsoIfItTurnsBackBeforeTheTick() {
        start("load");
        until(T + 35);
        now++;                                                            // the very tick of the first mark, and the order comes first
        change(() -> run.pace(works, -1, now));
        fired.addAll(names(run.tick(works, now).fires()));
        until(T + 90);
        assertEquals(List.of("clack a"), fired);
        assertEquals(36, run.clock().at(works, now));

        fresh();                                                          // and before it lets another one run at a wait
        start("load");
        now = T + 60;
        start("vent");
        fired.addAll(names(run.tick(works, now).fires()));
        assertEquals(List.of("clack a", "clack b", "clack c"), fired);
        until(T + 74);
        assertEquals("load", run.clock().sequence());
        until(T + 104);
        assertEquals(List.of("clack a", "clack b", "clack c", "done"), fired);

        fresh();                                                          // saved between the order and the tick
        start("load");
        now = T + 40;
        change(() -> run.pace(works, 0, now));
        CompoundTag saved = run.save(works, now);
        run = new MachineRun();
        run.load(saved);
        run.wake(now + 9);
        assertEquals(List.of("clack a"), names(run.tick(works, now + 9).fires()));
    }

    @Test
    void itIsNeverPlayedFromAnotherFile() throws IOException {
        JsonObject more = MachineMovesTest.file("works.moves.json");
        JsonObject early = JsonParser.parseString("{\"name\": \"early\", \"at\": 1, \"node\": \"tap\", \"server\": true}").getAsJsonObject();
        more.getAsJsonObject("sequences").getAsJsonObject("load").getAsJsonArray("steps").get(0).getAsJsonObject().add("marks", JsonParser.parseString("[" + early + "]"));
        MachineMoves other = MachineMoves.read(machine, more);
        start("load");
        until(T + 36);
        List<Double> before = all(now);
        assertFalse(run.pace(other, 0.5, now) || run.start(other, "vent", now) || run.release(other, "vent", now));
        assertEquals("the file of load has changed", run.hinders(other, "load", now));
        assertEquals(before.toString(), machine.parts().stream().filter(q -> q.axis() != null).map(q -> MachinePose.value(machine, machine.part(q.name()), run.at(machine, other, now))).toList().toString());
        MachineRun.Ticked ticked = run.tick(other, now + 1);
        assertEquals(List.of(), ticked.fires());
        assertTrue(ticked.told() && run.clock().idle() && run.clock().run() == 1);
        assertEquals(works.print(), MachineMoves.read(machine, MachineMovesTest.file("works.moves.json")).print());
    }

    @Test
    void savedNumbersMustGoTogether() {
        start("load");
        until(T + 20);
        CompoundTag good = run.save(works, now);
        for (String[] damage : new String[][] {{"fired", "3"}, {"released", "2"}}) {
            CompoundTag tag = good.copy();
            tag.getCompound("clock").putInt(damage[0], Integer.parseInt(damage[1]));
            run = new MachineRun();
            run.load(tag);
            run.wake(now);
            assertEquals(20, clockOf(run.at(machine, works, now).get(machine.part("ladle"))), 1e-6);     // not at the third mark
            run.tick(works, now);
            assertTrue(run.clock().idle());
        }
        fresh();                                                          // but a player is told of marks that fired since the start
        start("load");
        until(T + 43);
        MachineRun other = new MachineRun();
        other.load(run.tell(works, now));
        assertEquals(run.at(machine, works, now), other.at(machine, works, now));
        assertEquals(43, other.clock().at(works, now));
    }

    @Test
    void aWaitThatWasLetGoStaysSoWhenItGoesBackPastIt() {
        for (int how = 0; how < 3; how++) {
            fresh();
            start("load");
            until(T + 60);
            start("vent");
            until(T + 79);
            change(() -> run.pace(works, -1, now));
            until(T + 89);
            assertEquals(55, run.clock().at(works, now));                 // below the wait at 60
            if (how == 0) {
                change(() -> run.pace(works, 0, now));
            } else if (how == 1) {
                CompoundTag saved = run.save(works, now);
                now += 500;
                run = new MachineRun();
                run.load(saved);
                run.wake(now);
            }
            until(now + 3);
            assertEquals("load", run.clock().sequence());
            change(() -> run.pace(works, 1, now));
            until(now + 50);
            assertTrue(run.clock().idle(), "it does not wait a second time");
            assertEquals(List.of("clack a", "clack b", "clack c", "done"), fired);
        }
    }

    @Test
    void playersAreNotToldAClockThatTheServerWillNotTake() {
        start("load");
        until(T + 40);
        CompoundTag tag = run.save(works, now);
        List<Double> before = all(now);
        for (int fired : new int[] {1, 3}) {
            tag.getCompound("clock").putInt("fired", fired);
            MachineRun server = new MachineRun(), player = new MachineRun();
            server.load(tag);
            server.wake(T + 100);
            now = T + 100;
            player.load(server.tell(works, now));                         // before the server's first tick
            run = player;
            assertEquals(before, all(now));
            assertEquals(fired == 1 ? "load" : "", player.clock().sequence());
            assertEquals(1, player.clock().run());
            server.tick(works, now);
            assertEquals(server.clock().sequence(), player.clock().sequence());
        }
    }

    /** At which tick of its rise the ladle stands there. */
    private double clockOf(double ladle) {
        double tick = 5;
        while (works.sequences().get("load").pose(tick).get("ladle") > ladle + 1e-9) {
            tick += 0.25;
        }
        return tick;
    }

    @Test
    void whatAMoveNeedsMayNotBeMovedByAGoal() throws IOException {
        JsonObject json = JsonParser.parseString("""
            {"format": 1, "machine": "m", "rest": {"ladle": 0, "tap": 0}, "needs": [{"to move": "ladle", "joint": "tap", "at": 0}], "sequences": {"s": {"length": 9, "steps": [
              {"name": "a", "start": 0, "length": 9, "moves": [{"joint": "ladle", "from": 0, "to": 5, "start": 0, "length": 9, "curve": "even"}]}]}}}""").getAsJsonObject();
        MachineMoves moves = MachineMoves.read(machine, json);
        assertTrue(run.to(moves, "tap", 1, 1, now));
        assertEquals("tap does not stand at 0.0", run.hinders(moves, "s", now + 5));
        run.to(moves, "tap", 0, 1, now + 5);
        assertTrue(run.start(moves, "s", now + 9));
        assertFalse(run.to(moves, "tap", 1, 1, now + 10));
        run.tick(moves, now + 18);
        assertTrue(run.to(moves, "tap", 1, 1, now + 18));
    }

    @Test
    void theRunsAreCountedOnWhileNothingRuns() {
        start("load");
        change(() -> run.pace(works, -1, now));
        until(T + 1);
        assertTrue(run.clock().idle());
        for (CompoundTag tag : List.of(run.save(works, now), run.tell(works, now))) {
            run = new MachineRun();
            run.load(tag);
            run.wake(now);
            assertEquals(1, run.clock().run());
        }
        start("load");
        assertEquals(2, run.clock().run());
    }

    @Test
    void whatItAcceptsCanBeSaved() throws IOException {
        JsonObject json = MachineMovesTest.file("works.moves.json");
        JsonObject all = json.getAsJsonObject("sequences");
        for (String name : new String[] {"", "x".repeat(65)}) {
            all.add(name, all.get("start"));
            assertThrows(JsonParseException.class, () -> MachineMoves.read(machine, json));
            all.remove(name);
        }
        for (int deep : new int[] {MachineMoves.MOST_HOSTS, MachineMoves.MOST_HOSTS + 1}) {
            JsonObject nest = JsonParser.parseString("{\"format\": 1, \"machine\": \"m\", \"rest\": {}, \"sequences\": {}}").getAsJsonObject();
            for (int k = 0; k <= deep; k++) {
                nest.getAsJsonObject("sequences").add("s" + k, JsonParser.parseString("{\"length\": 1, \"steps\": [{\"name\": \"a\", \"start\": 0, \"length\": 1" + (k < deep ? ", \"wait\": \"s" + (k + 1) + "\"" : "") + "}]}"));
            }
            if (deep > MachineMoves.MOST_HOSTS) {
                assertTrue(assertThrows(JsonParseException.class, () -> MachineMoves.read(machine, nest)).getMessage().contains("wait for each other"));
                continue;
            }
            MachineMoves moves = MachineMoves.read(machine, nest);
            for (int k = 0; k <= deep; k++) {
                assertTrue(run.start(moves, "s" + k, now));
            }
            CompoundTag saved = run.save(moves, now);
            run = new MachineRun();
            run.load(saved);
            run.wake(now);
            for (int k = 0; k <= 2 * deep + 2; k++) {
                run.tick(moves, ++now);
            }
            assertTrue(run.clock().idle(), "all of them have come to their end");
        }
    }

    /** The file with a ladle that begins there. */
    private static JsonObject to(double ladle) throws IOException {
        JsonObject json = MachineMovesTest.file("works.moves.json");
        json.getAsJsonObject("rest").addProperty("ladle", ladle);
        json.getAsJsonObject("sequences").getAsJsonObject("load").getAsJsonArray("steps").get(0).getAsJsonObject().getAsJsonArray("moves").get(0).getAsJsonObject().addProperty("from", ladle);
        return json;
    }

    private void refused(String why, Consumer<JsonObject> part) throws IOException {
        refused(why, part, MachineMovesTest.file("works.moves.json"));
    }

    private void refused(String why, Consumer<JsonObject> part, JsonObject json) {
        Machine other = machine(part);
        String said = assertThrows(JsonParseException.class, () -> MachineMoves.read(other, json)).getMessage();
        assertTrue(said.contains(why), said);
    }

    @Test
    void theWayOfAFollowerShowsEveryCornerThatItsLeaderPasses() {
        Machine.Follow ramp = new Machine.Follow(0, 0, new double[] {0, 360}, new double[] {0, 2}), two = new Machine.Follow(0, 0, new double[] {0, 360, 720}, new double[] {0, 1, 0}),
            hill = new Machine.Follow(0, 0, new double[] {-0.1, 90, 359.9}, new double[] {0, 2, 0}), times = new Machine.Follow(0, -2, null, null);
        assertEquals(List.of(0.0, 2.0), way(ramp, 0, 360));                // one full turn that does not close: it does not begin again
        assertEquals(List.of(0.0, 2.0), way(ramp, -500, 900));
        assertEquals(List.of(0.0, 1.0), way(two, 0, 1080));
        assertEquals(List.of(0.0, 2.0), way(hill, 350, 460));              // past the seam, up and over the second hill
        assertEquals(List.of(0.0, 2.0), way(hill, -300, 10));
        assertEquals(2, way(hill, 80, 100).get(1));
        assertEquals(List.of(-20.0, 10.0), way(times, -5, 10));
    }

    private static List<Double> way(Machine.Follow follow, double low, double high) {
        double[] way = follow.over(low, high);
        return List.of(way[0] + 0.0, way[1] + 0.0);
    }

    private static JsonObject row(JsonObject json, String name) {
        for (var e : json.getAsJsonArray("parts")) {
            if (e.getAsJsonObject().get("name").getAsString().equals(name)) {
                return e.getAsJsonObject();
            }
        }
        throw new AssertionError(name);
    }

    @Test
    void jointsThatFollowKeepToTheirWayAndCloseALoop() throws IOException {
        refused("round does not close: hand", json -> json.getAsJsonObject("geared").add("hand", JsonParser.parseString("[\"wheel\", 0.5]")));
        refused("takes rod from 0.0 to 2.0", json -> row(json, "rod").add("slide", JsonParser.parseString("[0, 1]")));     // both ends of the round are fine
        refused("takes hand", json -> row(json, "hand").add("turn", JsonParser.parseString("[-90, 90]")));
        MachineMoves.read(machine(json -> row(json, "ladle").add("slide", JsonParser.parseString("[0, 47.3]"))), to(47.3));      // no float has this number
        refused("ladle cannot go to 47.4", json -> row(json, "ladle").add("slide", JsonParser.parseString("[0, 47.3]")), to(47.4));
        refused("there is no joint tap", json -> json.getAsJsonObject("geared").add("tap", JsonParser.parseString("[\"wheel\", 1]")));
    }

    /** Somebody has no room: goals and the sequence wait at one moment and go on from there as if nothing had been, with every mark in its turn. */
    @Test
    void allThatMovesWaitsTogetherAndGoesOn() {
        MachineRun never = new MachineRun();
        for (MachineRun one : new MachineRun[] {run, never}) {
            assertTrue(one.start(works, "load", T) && one.to(works, "wheel", 90, 1, T));
        }
        List<String> marks = new ArrayList<>(), waited = new ArrayList<>();
        long stands = T + 41, on = T + 71;   // between the marks at 36 and 42
        Map<Integer, Double> there = Map.of();
        for (long t = T + 1; t <= T + 59; t++) {
            marks.addAll(names(never.tick(works, t).fires()));
            there = t == stands ? never.at(machine, works, t) : there;
        }
        for (long t = T + 1; t <= T + 59 + on - stands; t++) {
            if (t > stands && t <= on) {
                run.goOn(t - 1);             // as the server does it: every tick it tries, and waits again
                run.waitAt(t - 1);
                assertEquals(there, run.at(machine, works, t + 0.5), "at " + t);
            } else {
                run.goOn(t - 1);
            }
            waited.addAll(names(run.tick(works, t).fires()));
            if (t == T + 50) {
                MachineRun late = new MachineRun(), stored = new MachineRun();
                late.load(run.tell(works, t));
                assertEquals(run.at(machine, works, t + 5), late.at(machine, works, t + 5), "one who comes late sees it wait");
                stored.load(run.save(works, t));
                stored.wake(t);
                assertFalse(stored.waiting(), "the world does not keep a wait");
                assertEquals(run.at(machine, works, t), stored.at(machine, works, t));
            }
            if (t == on) {
                assertTrue(run.to(works, "tap", 3, 1, t));     // an order meanwhile begins afterwards
            }
        }
        assertEquals(marks, waited);
        assertEquals(3, at("tap", on + 3), 1e-9);
        Map<Integer, Double> is = run.at(machine, works, T + 59 + on - stands), would = never.at(machine, works, T + 59);
        is.remove(machine.part("tap"));
        would.remove(machine.part("tap"));
        assertEquals(would.keySet(), is.keySet());
        would.forEach((part, value) -> assertEquals(value, is.get(part), 1e-9, machine.parts().get(part).name()));
    }

    /** One calls for the loading and another for the venting that it waits for. Each mark belongs to whoever started its own run, also after the world was saved in between. */
    @Test
    void aMarkBelongsToWhoeverStartedItsRun() {
        UUID one = new UUID(1, 1), other = new UUID(2, 2);
        assertTrue(run.start(works, "load", one, now));
        List<MachineClock.Fired> all = new ArrayList<>();
        for (int k = 1; k <= 140; k++) {
            now++;
            if ("vent".equals(run.clock().awaits(works, now))) {
                assertTrue(run.start(works, "vent", other, now));
                assertEquals(other, run.clock().who());
                CompoundTag saved = run.save(works, now);
                assertFalse(run.tell(works, now).toString().contains("who"), "players need not know");
                run = new MachineRun();
                run.load(saved);
                run.wake(now);
            }
            all.addAll(run.tick(works, now).fires());
        }
        assertEquals(List.of("clack a", "clack b", "clack c", "done"), names(all));
        assertTrue(all.stream().allMatch(fired -> one.equals(fired.who())), all.toString());
        assertTrue(run.clock().idle() && run.clock().who() == null, "nobody is kept once it is over");
        assertTrue(run.to(works, "ladle", 14.4, 100, now) && run.to(works, "tip", 90, 100, now), "home again");
    }
}
