package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.module.MachineMoves.Mark;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

/** On the invented machine: `load` has server marks at 36, 42, 48 and 90, and waits at 60 for `vent`, which lasts 14 ticks. */
class MachineClockTest {
    private static final long T = 5000;

    private final MachineMoves works = MachineMovesTest.works();

    MachineClockTest() throws IOException {}

    private static List<String> names(List<Mark> marks) {
        return marks.stream().map(Mark::name).toList();
    }

    /** Ticks the server from one time to another and gathers what fires. */
    private MachineClock run(MachineClock clock, long from, long to, int step, List<String> fired) {
        for (long t = from; t <= to; t += step) {
            var ticked = clock.tick(works, t);
            fired.addAll(names(ticked.fires()));
            clock = ticked.clock();
        }
        return clock;
    }

    private MachineClock loading() {
        return MachineClock.REST.start(works, "load", T);
    }

    @Test
    void itRunsFromTheServersTimeAndStopsAtAWait() {
        MachineClock clock = loading();
        assertEquals(12.25, clock.at(works, T + 12.25));
        assertEquals(0, clock.at(works, T - 3));                       // a client that draws a little behind
        assertNull(clock.awaits(works, T + 59));
        assertEquals(60, clock.at(works, T + 400));                    // also for a client that nobody has told
        assertEquals("vent", clock.awaits(works, T + 400));
        assertEquals(clock.pose(works, T + 60), clock.pose(works, T + 400));
        assertEquals(works.rest(), MachineClock.REST.pose(works, T));
        assertThrows(IllegalStateException.class, () -> clock.release(works, T + 30));
        assertEquals(70, clock.release(works, T + 100).at(works, T + 110));
    }

    @Test
    void aChangeKeepsTheExactPlace() {
        MachineClock clock = loading().paced(works, 0.3, T + 7);
        assertEquals(7 + 0.3 * 10, clock.at(works, T + 17));
        MachineClock still = clock.paced(works, 0, T + 17);
        assertEquals(clock.at(works, T + 17), still.at(works, T + 9000));
        assertEquals(clock.at(works, T + 17) - 2, still.paced(works, -1, T + 9000).at(works, T + 9002));
        for (double wrong : new double[] {1.5, -2, Double.NaN}) {
            assertThrows(IllegalArgumentException.class, () -> clock.paced(works, wrong, T + 17));
        }
    }

    @Test
    void aServerMarkFiresOnceHoweverLongATickIsAndAlsoAfterSaving() {
        List<String> each = new ArrayList<>(), rare = new ArrayList<>(), saved = new ArrayList<>();
        run(loading(), T, T + 60, 1, each);
        assertEquals(List.of("clack a", "clack b", "clack c"), each);
        run(loading(), T, T + 100, 50, rare);
        assertEquals(each, rare);

        MachineClock clock = loading();
        long now = T;
        for (int k = 0; k < 60; k++) {   // saved and opened again after every tick, a long time later
            clock = run(clock, now, now, 1, saved);
            clock = MachineClock.load(works, clock.save(works, now), now += 777);
            clock = run(clock, now, ++now, 1, saved);
        }
        assertEquals(each, saved);
    }

    @Test
    void itGoesBackOnlyToTheLastServerMarkAndFiresNothingThere() {
        List<String> fired = new ArrayList<>();
        MachineClock clock = run(loading(), T, T + 45, 1, fired).paced(works, -1, T + 45);
        assertEquals(42, clock.at(works, T + 500));
        clock = run(clock, T + 46, T + 60, 1, fired);
        assertEquals(2, fired.size());
        clock = run(clock.paced(works, 1, T + 60), T + 60, T + 70, 1, fired);
        assertEquals(List.of("clack a", "clack b", "clack c"), fired);
        assertEquals(0, loading().paced(works, -1, T + 20).at(works, T + 90));      // before the first mark all the way
    }

    @Test
    void anotherSequenceRunsWhileThisOneWaitsForIt() {
        MachineClock clock = loading();
        assertFalse(clock.mayStart(works, "vent", T + 59));
        assertFalse(clock.mayStart(works, "start", T + 60));
        List<String> fired = new ArrayList<>();
        MachineClock vent = run(clock, T, T + 60, 1, fired).start(works, "vent", T + 70);
        assertEquals(10, vent.at(works, T + 80));
        assertEquals(clock.pose(works, T + 60).get("ladle"), vent.pose(works, T + 75).get("ladle"));
        MachineClock saved = MachineClock.load(works, vent.save(works, T + 75), T + 900);
        assertEquals(5, saved.at(works, T + 900));
        assertFalse(saved.mayStart(works, "start", T + 2000));                      // the first one is not done yet
        MachineClock on = run(saved, T + 900, T + 909, 1, fired);
        assertEquals("load", on.sequence());
        assertNull(on.under());
        on = run(on, T + 910, T + 960, 1, fired);
        assertEquals(List.of("clack a", "clack b", "clack c", "done"), fired);
        assertTrue(on.ended(works, T + 960) && on.mayStart(works, "start", T + 960));
        assertThrows(IllegalStateException.class, () -> loading().start(works, "start", T + 5));
    }

    @Test
    void aLoopRunsUntilItIsLeft() {
        MachineClock round = MachineClock.REST.start(works, "round", T);
        assertEquals(90.0 + 9 * 5, round.pose(works, T + 40 * 1000 + 5).get("wheel"), 1e-6);
        assertFalse(round.ended(works, T + 100_000));
        assertFalse(round.mayStart(works, "load", T + 100_000));
        assertThrows(IllegalArgumentException.class, () -> round.paced(works, -1, T + 5));
        assertTrue(round.leave(works).mayStart(works, "load", T + 41));
        assertThrows(IllegalStateException.class, () -> loading().leave(works));
    }

    @Test
    void aClientHearsEachMarkOnceAndNothingOld() {
        MachineClock round = MachineClock.REST.start(works, "round", T);
        List<String> heard = new ArrayList<>();
        for (double t = T - 2; t < T + 85; t += 0.4) {
            heard.addAll(names(round.heard(works, t - 0.4, t)));
        }
        assertEquals(List.of("first", "click", "last", "first", "click", "last", "first"), heard);
        assertEquals(List.of(), names(round.heard(works, T, T + 2024)));       // it was away: 2013 is more than half a second ago
        assertEquals(List.of("click"), names(round.heard(works, T, T + 2013)));
        MachineClock back = loading().paced(works, -1, T + 50);
        assertEquals(List.of(), back.heard(works, T + 50, T + 60));
        assertEquals(List.of(), loading().paced(works, 1, T + 50).heard(works, T + 20, T + 50.5));     // what the change jumps over was played before
    }

    @Test
    void whatNoLongerFitsStandsAtRest() {
        CompoundTag good = loading().save(works, T + 20);
        assertEquals(20, MachineClock.load(works, good, 3).value());
        assertEquals(loading(), MachineClock.read(loading().write()));
        List<java.util.function.Consumer<CompoundTag>> damage = List.of(t -> t.putString("sequence", "gone"), t -> t.putDouble("value", 1e9), t -> t.putDouble("value", Double.NaN), t -> t.putDouble("pace", 7),
            t -> t.putInt("fired", 99), t -> t.putInt("released", -1), t -> t.put("under", loading().write()));
        for (var d : damage) {
            CompoundTag tag = good.copy();
            d.accept(tag);
            MachineClock clock = MachineClock.load(works, tag, 3);
            assertEquals(works.rest(), clock.pose(works, 50));
            assertTrue(clock.mayStart(works, "load", 50));
        }
    }
}
