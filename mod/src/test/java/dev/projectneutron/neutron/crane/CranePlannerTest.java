package dev.projectneutron.neutron.crane;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.crane.CranePlanner.Found;
import dev.projectneutron.neutron.crane.CranePlanner.Place;
import dev.projectneutron.neutron.crane.CraneTrip.Hang;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import dev.projectneutron.neutron.crane.CraneTrip.Stop;
import dev.projectneutron.neutron.crane.CraneTrip.Work;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** An invented crane with three grabs over a deck with a hatch, a house and whatever chance puts there. */
class CranePlannerTest {
    private static final int LONG = 60, WIDE = 28;
    static final CraneShape SHAPE = new CraneShape(3, 8, 50, 15, 7, 26, -9, 27, 19, 23, 3, 2, 3, 3, .3, .25, .4, 12, 13);

    /** The same deck twice: once for the planner, once as plain columns for the check, which shares no code with it. */
    private static final class Deck {
        final CraneField field = new CraneField(0, -WIDE, LONG, WIDE);
        final CraneShells shells = new CraneShells(2.5, 1);
        final double[][] columns = new double[LONG][2 * WIDE];

        CraneDeck deck() {
            return new CraneDeck(SHAPE, field, shells);
        }

        void set(int x, int y, double top) {
            field.set(x, y, top);
            columns[x][y + WIDE] = top;
        }

        void block(int x0, int x1, int y0, int y1, double top) {
            for (int x = x0; x < x1; x++) {
                for (int y = y0; y < y1; y++) {
                    set(x, y, top);
                }
            }
        }
    }

    /** What is touched in this pose; null if nothing. */
    private static String touched(CraneShape shape, Deck deck, Pose pose) {
        for (int g = 0; g < shape.grabs(); g++) {
            Hang grab = pose.grabs().get(g);
            if (g > 0 && grab.y() - pose.grabs().get(g - 1).y() < shape.apart() - 1e-6) {
                return "grab " + g + " touches its neighbour";
            }
            if (Math.abs(grab.y()) > shape.side() + 1e-6 || grab.z() > shape.high() + 1e-6) {
                return "grab " + g + " leaves the crane";
            }
        }
        for (int x = 0; x < LONG; x++) {
            for (int i = 0; i < 2 * WIDE; i++) {
                double y = i - WIDE, top = deck.columns[x][i];
                for (Hang grab : pose.grabs()) {
                    if (over(x, pose.x(), shape.longHalf()) && over(y, grab.y(), shape.wideHalf()) && top > grab.z() - shape.feet() + 1e-6) {
                        return "a grab at " + pose.x() + " " + grab + " touches the column " + x + " " + y + ", " + top + " high";
                    }
                }
                boolean leg = y + 1 > shape.legFrom() + 1e-6 && y < shape.legTo() - 1e-6 || y < -shape.legFrom() - 1e-6 && y + 1 > -shape.legTo() + 1e-6;
                if (over(x, pose.x(), shape.legLong()) && (leg && top > shape.rail() + 1e-6 || Math.abs(y) < shape.legTo() && top > shape.beam() + 1e-6)) {
                    return "the portal at " + pose.x() + " touches the column " + x + " " + y;
                }
            }
        }
        return null;
    }

    private static boolean over(double column, double middle, double half) {
        return column + 1 > middle - half + 1e-6 && column < middle + half - 1e-6;
    }

    private static void clean(Deck deck, CraneTrip trip) {
        Pose before = trip.at(0);
        assertEquals(trip.start(), before);
        for (double tick = 0; tick <= trip.length() + 1; tick += .5) {
            Pose now = trip.at(tick);
            assertNull(touched(trip.shape(), deck, now), "at tick " + tick);
            assertTrue(Math.abs(now.x() - before.x()) <= .5 * SHAPE.roll() + 1e-6, "the portal jumps at " + tick);
            for (int g = 0; g < SHAPE.grabs(); g++) {
                Hang a = before.grabs().get(g), b = now.grabs().get(g);
                assertTrue(Math.abs(a.y() - b.y()) <= .5 * SHAPE.glide() + 1e-6 && Math.abs(a.z() - b.z()) <= .5 * SHAPE.lift() + 1e-6, "a grab jumps at " + tick);
            }
            before = now;
        }
    }

    private static CraneTrip trip(Pose from, Stop... stops) {
        return new CraneTrip(SHAPE, from, List.of(stops));
    }

    private static Found one(Deck deck, Pose from, double x, int grab, double y, double z) {
        return CranePlanner.go(deck.deck(), Set.of(), from, x, Map.of(grab, new Place(y, z, false)));
    }

    @Test
    void twoHundredPlacesByChanceAndNeverATouch() {
        Random chance = new Random(24_12);
        int went = 0, tries = 0, broken = 0, together = 0;
        while (went < 200) {
            assertTrue(++tries < 5000, "only " + went + " places were reached");
            Deck deck = new Deck();
            for (int i = chance.nextInt(12); i > 0; i--) {
                int x = 5 + chance.nextInt(45), y = -17 + chance.nextInt(30);
                deck.block(x, x + 1 + chance.nextInt(5), y, y + 1 + chance.nextInt(4), chance.nextInt(6) == 0 ? 8 + chance.nextInt(16) : .5 * (1 + chance.nextInt(12)));
            }
            deck.block(36, 44, -16, 16, -9);        // an open store
            Pose pose = CranePlanner.parked(SHAPE, 8 + chance.nextInt(43));
            for (int stop = 0; stop < 3; stop++) {   // from place to place, now and then from the middle of a way
                Map<Integer, Place> tasks = new HashMap<>();
                double x = 8 + chance.nextInt(43);
                for (int g = 0; g < 3; g++) {
                    if (chance.nextInt(2) == 0) {
                        tasks.put(g, new Place(-15 + 7 * g + chance.nextInt(17), chance.nextInt(3) == 0 ? -7 : 2 + chance.nextInt(8), chance.nextInt(2) == 0));
                    }
                }
                Found found = CranePlanner.go(deck.deck(), Set.of(), pose, x, tasks);
                if (found.stop() == null || tasks.isEmpty()) {
                    continue;
                }
                CraneTrip trip = trip(pose, found.stop());
                clean(deck, trip);
                pose = trip.at(trip.length());
                assertEquals(x, pose.x());
                for (Map.Entry<Integer, Place> task : tasks.entrySet()) {
                    assertEquals(task.getValue().y(), pose.grabs().get(task.getKey()).y());
                    assertEquals(task.getValue().z(), pose.grabs().get(task.getKey()).z());
                }
                went += tasks.size();
                together += tasks.size() > 1 ? 1 : 0;
                if (chance.nextInt(3) == 0) {
                    pose = trip.at(chance.nextInt(trip.length() + 1));
                    broken++;
                }
            }
        }
        assertTrue(broken > 20 && together > 20, "chance left out broken trips or grabs that work together: " + broken + ", " + together);
    }

    @Test
    void anEmptyDeckIsReachedEverywhere() {
        Deck deck = new Deck();
        Pose from = CranePlanner.parked(SHAPE, 8);
        for (int x = 8; x <= 50; x += 3) {
            for (int y = -15; y <= 15; y++) {
                int grab = y < -5 ? 0 : y > 5 ? 2 : 1;
                Found found = one(deck, from, x, grab, y, 3);
                assertNotNull(found.stop(), x + " " + y + ": " + found.wrong());
                assertEquals(CraneShape.PEOPLE + SHAPE.feet(), found.stop().clear());
            }
        }
    }

    @Test
    void itSaysWhyNot() {
        Deck deck = new Deck();
        deck.block(20, 22, 8, 10, 5);
        Pose from = CranePlanner.parked(SHAPE, 8);
        assertEquals(CranePlanner.OUT_OF_REACH, one(deck, from, 7, 1, 0, 3).wrong());
        assertEquals(CranePlanner.OUT_OF_REACH, one(deck, from, 20, 0, 2, 3).wrong());
        assertEquals(CranePlanner.OUT_OF_REACH, one(deck, from, 20, -1, 0, 3).wrong());
        assertEquals(CranePlanner.OUT_OF_REACH, one(deck, from, 20, 3, 0, 3).wrong());
        assertEquals(CranePlanner.OUT_OF_REACH, one(deck, from, Double.NaN, 1, 0, 3).wrong());
        assertEquals(CranePlanner.COVERED, one(deck, from, 20, 2, 9, 3).wrong());
        assertEquals(CranePlanner.COVERED, one(deck, from, 30, 1, 0, -7).wrong());      // no hatch there
        assertEquals(CranePlanner.TOO_CLOSE,
            CranePlanner.go(deck.deck(), Set.of(), from, 30, Map.of(0, new Place(-2, 3, false), 1, new Place(4, 3, false))).wrong());
        assertEquals(CranePlanner.TOO_CLOSE,
            CranePlanner.go(deck.deck(), Set.of(), from, 30, Map.of(0, new Place(-1, 3, false), 2, new Place(12, 3, false))).wrong());      // no room for the one between
        deck.set(14, 0, 24);
        assertEquals(CranePlanner.BLOCKED, one(deck, from, 30, 1, 0, 3).wrong());
        deck.set(14, 0, 0);
        assertNull(one(deck, from, 30, 1, 0, 3).wrong());
        deck.set(14, 20, 1);        // on the rail
        assertEquals(CranePlanner.BLOCKED, one(deck, from, 30, 1, 0, 3).wrong());
    }

    @Test
    void itGoesAsLowAsTheDeckAllows() {
        Deck deck = new Deck();
        Pose from = CranePlanner.parked(SHAPE, 8);
        deck.block(20, 24, -2, 2, 9);
        assertEquals(9 + CraneShape.GAP + SHAPE.feet(), one(deck, from, 40, 1, 0, 3).stop().clear());
        assertEquals(CraneShape.PEOPLE + SHAPE.feet(), one(deck, new Pose(8, List.of(new Hang(-15, 26, 0), new Hang(-8, 26, 0), new Hang(13, 26, 0))), 40, 0, -15, 3).stop().clear());
    }

    @Test
    void whatIsToBeTakenIsPassedOverToo() {
        Deck deck = new Deck();
        deck.shells.put("iron", 32, 0, 3);
        Pose low = new Pose(8, List.of(new Hang(-7, 26, 0), new Hang(0, 3, 0), new Hang(7, 26, 0)));
        Stop stop = CranePlanner.take(deck.deck(), Set.of(), low, Map.of(1, 1)).stop();
        assertEquals(4 + CraneShape.GAP + SHAPE.feet(), stop.clear());
    }

    @Test
    void whatOnlyRoundingPutsTooNearIsStillAllowed() {
        Deck deck = new Deck();
        Pose from = CranePlanner.parked(SHAPE, 8);
        Found found = CranePlanner.go(deck.deck(), Set.of(), from, 22, Map.of(0, new Place(-7.1, 3, false), 1, new Place(-.1, 3, false)));
        assertEquals(-7.1, found.stop().grabs().get(0).y());
        assertEquals(-.1, found.stop().grabs().get(1).y());
        clean(deck, trip(from, found.stop()));
        assertEquals(CranePlanner.TOO_CLOSE,
            CranePlanner.go(deck.deck(), Set.of(), from, 22, Map.of(0, new Place(-7.1, 3, false), 1, new Place(-.101, 3, false))).wrong());
    }

    @Test
    void itDoesNotStartFromWhereNoCraneCanStand() {
        Deck deck = new Deck();
        Hang left = new Hang(-7, 26, 0), middle = new Hang(0, 26, 0), right = new Hang(7, 26, 0);
        for (Pose wrong : List.of(new Pose(7, List.of(left, middle, right)), new Pose(8, List.of(left, middle)), new Pose(8, List.of(middle, left, right)),
            new Pose(8, List.of(left, middle, new Hang(6, 26, 0))), new Pose(8, List.of(left, middle, new Hang(7, Double.NaN, 0))))) {
            assertThrows(IllegalArgumentException.class, () -> one(deck, wrong, 20, 1, 0, 3), wrong.toString());
            assertThrows(IllegalArgumentException.class, () -> trip(wrong), wrong.toString());
        }
        deck.shells.put("iron", 20, 0, 3);
        assertThrows(IllegalArgumentException.class, () -> CranePlanner.take(deck.deck(), Set.of(), new Pose(8, List.of(left, new Hang(0, 26, .5), right)), Map.of(1, 1)));
    }

    @Test
    void whereAShellLiesOnlyTheDeckSays() {
        Deck deck = new Deck();
        Pose from = CranePlanner.parked(SHAPE, 8);
        deck.shells.put("iron", 32, 0, 3);
        deck.shells.put("iron", 34, 12, 3);
        Stop stop = CranePlanner.take(deck.deck(), Set.of(), from, Map.of(1, 1)).stop();
        assertEquals(32, stop.x());
        assertEquals(new CraneTrip.Grab(0, 3, Work.TAKE), stop.grabs().get(1));
        assertEquals(CranePlanner.COVERED, one(deck, from, 32, 1, 2, 3).wrong());                                      // nobody can come down beside it
        assertEquals(CranePlanner.OUT_OF_REACH, CranePlanner.take(deck.deck(), Set.of(), from, Map.of(1, 7)).wrong());          // there is no such shell
        assertEquals(CranePlanner.OUT_OF_REACH, CranePlanner.take(deck.deck(), Set.of(1), from, Map.of(1, 1)).wrong());         // it hangs in a grab
        assertEquals(CranePlanner.OUT_OF_REACH, CranePlanner.take(deck.deck(), Set.of(), from, Map.of(0, 2)).wrong());          // that is another grab's
        assertEquals(CranePlanner.OUT_OF_REACH, CranePlanner.take(deck.deck(), Set.of(), from, Map.of(1, 1, 2, 2)).wrong());    // not in one line
        assertEquals(CranePlanner.TOO_CLOSE, CranePlanner.take(deck.deck(), Set.of(), from, Map.of(0, 1, 1, 1)).wrong());       // one shell for two
        assertEquals(CranePlanner.OUT_OF_REACH, CranePlanner.take(deck.deck(), Set.of(), from, Map.of(-1, 1)).wrong());
    }

    @Test
    void theClockStartsAndEndsSoftly() {
        assertEquals(0, CraneTrip.curve(0, .3));
        assertEquals(1, CraneTrip.curve(1, .3));
        assertEquals(.5, CraneTrip.curve(.5, .3), 1e-12);
        assertEquals(.5, CraneTrip.curve(.5, .5), 1e-12);
        assertTrue(CraneTrip.curve(.01, .3) < .001 && CraneTrip.curve(.99, .3) > .999);
    }

    @Test
    void aCraneThatWouldTouchItselfIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new CraneShape(3, 8, 50, 15, 5, 26, -9, 27, 19, 23, 3, 2, 3, 3, .3, .25, .4, 12, 13));
        assertThrows(IllegalArgumentException.class, () -> new CraneShape(6, 8, 50, 15, 7, 26, -9, 27, 19, 23, 3, 2, 3, 3, .3, .25, .4, 12, 13));
        assertThrows(IllegalArgumentException.class, () -> new CraneShape(3, 8, 50, 17, 7, 26, -9, 27, 19, 23, 3, 2, 3, 3, .3, .25, .4, 12, 13));
        assertThrows(IllegalArgumentException.class, () -> new CraneShape(3, 8, Double.NaN, 15, 7, 26, -9, 27, 19, 23, 3, 2, 3, 3, .3, .25, .4, 12, 13));
    }
}
