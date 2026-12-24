package dev.projectneutron.neutron.crane;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.crane.CraneFetch.Goal;
import dev.projectneutron.neutron.crane.CranePlanner.Task;
import dev.projectneutron.neutron.crane.CraneShells.Shell;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import dev.projectneutron.neutron.crane.CraneTrip.Stop;
import dev.projectneutron.neutron.crane.CraneTrip.Work;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

/** Shells of 5 by 2 blocks under the invented crane of {@link CranePlannerTest}. */
class CraneFetchTest {
    private static final CraneShape SHAPE = CranePlannerTest.SHAPE;
    private static final Goal TRAYS = new Goal(8, 17, Map.of(0, -8.0, 1, 0.0, 2, 8.0));

    private final CraneShells shells = new CraneShells(2.5, 1);
    private final CraneField field = new CraneField(0, -28, 60, 28);
    private final Pose parked = CranePlanner.parked(SHAPE, 8);

    private CraneFetch fetch() {
        return CraneFetch.plan(SHAPE, field, shells, parked, Set.of(), TRAYS, "iron");
    }

    /** Nothing is touched, by the boxes of the shells themselves; and every shell is taken where it lies. */
    private void clean(CraneFetch fetch) {
        CraneTrip trip = fetch.trip();
        Set<Integer> gone = new HashSet<>();
        int from = 0;
        for (int i = 0; i < trip.stops().size(); i++) {
            Stop stop = trip.stops().get(i);
            Set<Integer> mine = new HashSet<>();
            for (int g = 0; g < SHAPE.grabs(); g++) {
                if (stop.grabs().get(g).work() == Work.TAKE) {
                    int id = fetch.took().get(g);
                    Shell shell = shells.all().stream().filter(s -> s.id() == id).findFirst().orElseThrow();
                    assertEquals(List.of(shell.x(), shell.y(), shell.z()), List.of(stop.x(), stop.grabs().get(g).y(), stop.grabs().get(g).z()));
                    assertTrue(mine.add(shell.id()) && !gone.contains(shell.id()), "a shell was taken twice");
                }
            }
            for (double tick = from; tick <= trip.done(i); tick += .5) {
                Pose pose = trip.at(tick);
                boolean there = pose.x() == stop.x() && pose.grabs().stream().map(CraneTrip.Hang::y).toList().equals(stop.grabs().stream().map(CraneTrip.Grab::y).toList());
                for (Shell shell : shells.all()) {
                    if (gone.contains(shell.id()) || there && mine.contains(shell.id())) {      // on the way there its own shell counts as well
                        continue;
                    }
                    pose.grabs().forEach(grab -> assertTrue(Math.abs(shell.x() - pose.x()) >= SHAPE.longHalf() + 2.5 - 1e-6 || Math.abs(shell.y() - grab.y()) >= SHAPE.wideHalf() + 1 - 1e-6
                        || shell.z() + 1 <= grab.z() - SHAPE.feet() + 1e-6, grab + " touches " + shell));
                }
            }
            from = trip.done(i);
            gone.addAll(mine);
        }
        assertEquals(new HashSet<>(fetch.took().values()), gone);
        Pose end = trip.at(trip.length());
        fetch.took().keySet().forEach(g -> assertEquals(new CraneTrip.Hang(TRAYS.y().get(g), 17, 1), end.grabs().get(g)));
        assertEquals(8, end.x());
    }

    @Test
    void everyGrabFetchesFromAnotherPlace() {
        shells.put("iron", 44, -15, 3);
        shells.put("iron", 20, 1, 3);
        shells.put("iron", 32, 15, 3);
        CraneFetch fetch = fetch();
        assertEquals(Map.of(0, 1, 1, 2, 2, 3), fetch.took());
        assertEquals(4, fetch.trip().stops().size());
        clean(fetch);
    }

    @Test
    void threeInOneLineNeedOneStop() {
        shells.put("iron", 14, 0, 3);       // nearer, but alone
        for (int y = -15; y <= 15; y += 5) {
            shells.put("iron", 32, y, 3);
        }
        CraneFetch fetch = fetch();
        assertEquals(2, fetch.trip().stops().size());
        assertEquals(3, fetch.took().size());
        clean(fetch);
    }

    @Test
    void aFullLineIsClearedWithoutARest() {
        CraneShape wider = new CraneShape(3, 8, 50, 16, 7, 26, 27, 19, 23, 3, 2, 3, 3, .3, .25, .4, 12, 13);
        for (int y = -16; y <= 16; y += 4) {
            shells.put("iron", 32, y, 3);
        }
        for (int trip = 0; trip < 3; trip++) {
            CraneFetch fetch = CraneFetch.plan(wider, field, shells, parked, Set.of(), TRAYS, "iron");
            assertEquals(3, fetch.took().size());
            fetch.took().values().forEach(shells::take);
        }
        assertTrue(shells.all().isEmpty());
    }

    @Test
    void ofTwoLikePlacesItTakesTheOneItReachesSooner() {
        shells.put("iron", 40, 0, 3);
        int near = shells.put("iron", 22, 0, 3);
        CraneFetch fetch = CraneFetch.plan(SHAPE, field, shells, parked, Set.of(), new Goal(8, 17, Map.of(1, 0.0)), "iron");
        assertEquals(Map.of(1, near), fetch.took());
    }

    @Test
    void whatItCannotTakeStaysAndIsNoReasonToStop() {
        shells.put("powder", 20, 0, 3);
        assertNull(fetch());
        int left = shells.put("iron", 30, -15, 3);
        shells.put("iron", 38, 8, 3);
        field.set(38, 8, 6);                // something was built over it
        CraneFetch fetch = fetch();
        assertEquals(Map.of(0, left), fetch.took());
        clean(fetch);
    }

    @Test
    void aBlockedWayToOneDoesNotCostTheOther() {
        int free = shells.put("iron", 32, -15, 3);
        shells.put("iron", 32, 15, 3);
        field.set(20, 12, 24);              // a mast, too high to pass over
        CraneFetch fetch = fetch();
        assertEquals(Map.of(0, free), fetch.took());
        clean(fetch);
    }

    @Test
    void aThirdOneThatIsBlockedDoesNotSplitTheOthers() {
        shells.put("iron", 32, -15, 3);
        shells.put("iron", 32, 0, 3);
        shells.put("iron", 32, 15, 3);
        field.set(20, 12, 24);
        CraneFetch fetch = fetch();
        assertEquals(Map.of(0, 1, 1, 2), fetch.took());
        assertEquals(2, fetch.trip().stops().size());
        clean(fetch);
    }

    /** Against all choices there are, one by one, on small decks full of masts. */
    @Test
    void nobodyFindsMoreForOneStop() {
        Random chance = new Random(109);
        int mattered = 0;
        for (int deck = 0; deck < 400; deck++) {
            CraneField masts = new CraneField(0, -28, 60, 28);
            CraneShells row = new CraneShells(2.5, 1);
            for (int i = chance.nextInt(3); i >= 0; i--) {
                masts.set(12 + chance.nextInt(14), -17 + chance.nextInt(34), 24);
            }
            for (int y = -15 + chance.nextInt(4); y <= 15; y += 4 + chance.nextInt(6)) {
                row.put("iron", 32, y, 3);
            }
            Pose from = CranePlanner.parked(SHAPE, deck % 2 == 0 ? 8 : 45);
            int most = 0, without = 0;
            List<Shell> all = new ArrayList<>(row.all());
            all.add(null);
            for (Shell a : all) {
                for (Shell b : all) {
                    for (Shell c : all) {
                        Map<Integer, Shell> each = new HashMap<>();
                        put(each, 0, a);
                        put(each, 1, b);
                        put(each, 2, c);
                        if (new HashSet<>(each.values()).size() == each.size()) {
                            most = each.size() > most && goes(masts, row, from, each) ? each.size() : most;
                            without = each.size() > without && goes(field, row, from, each) ? each.size() : without;
                        }
                    }
                }
            }
            CraneFetch fetch = CraneFetch.plan(SHAPE, masts, row, from, Set.of(), TRAYS, "iron");
            assertEquals(most, fetch == null ? 0 : fetch.trip().stops().getFirst().grabs().stream().filter(grab -> grab.work() == Work.TAKE).count(), "deck " + deck);
            mattered += most > 0 && most < without ? 1 : 0;
        }
        assertTrue(mattered > 40, "the masts changed the answer on " + mattered + " decks only");
    }

    private static void put(Map<Integer, Shell> each, int grab, Shell shell) {
        if (shell != null) {
            each.put(grab, shell);
        }
    }

    private boolean goes(CraneField masts, CraneShells row, Pose from, Map<Integer, Shell> each) {
        Map<Integer, Task> take = new HashMap<>(), bring = new HashMap<>();
        Set<Integer> ids = new HashSet<>();
        each.forEach((grab, shell) -> {
            take.put(grab, new Task(shell.y(), shell.z(), Work.TAKE));
            bring.put(grab, new Task(TRAYS.y().get(grab), TRAYS.z(), Work.WAIT));
            ids.add(shell.id());
        });
        CraneGround rest = row.on(masts, ids);
        Stop there = CranePlanner.stop(SHAPE, row.on(masts, Set.of()), rest, from, 32, take).stop();
        return there != null && CranePlanner.stop(SHAPE, rest, rest, new CraneTrip(SHAPE, from, List.of(there)).at(10_000), TRAYS.x(), bring).stop() != null;
    }

    @Test
    void afterABreakItBringsWhatItHoldsAndFetchesTheRest() {
        shells.put("iron", 20, 1, 3);
        shells.put("iron", 44, -15, 3);
        Pose broken = new Pose(30, List.of(new CraneTrip.Hang(-10, 9, 0), new CraneTrip.Hang(0, 9, 0), new CraneTrip.Hang(12, 9, 1)));
        CraneFetch fetch = CraneFetch.plan(SHAPE, field, shells, broken, Set.of(2), TRAYS, "iron");
        assertEquals(Map.of(0, 2, 1, 1), fetch.took());
        Pose end = fetch.trip().at(fetch.trip().length());
        end.grabs().forEach(grab -> assertEquals(1, grab.shut()));
        assertEquals(8, end.grabs().get(2).y());
        fetch.took().values().forEach(shells::take);
        assertEquals(1, CraneFetch.plan(SHAPE, field, shells, broken, Set.of(2), TRAYS, "iron").trip().stops().size());
    }

    @Test
    void decksByChance() {
        Random chance = new Random(1606);
        int brought = 0;
        for (int deck = 0; deck < 60; deck++) {
            shells.all().stream().map(Shell::id).toList().forEach(shells::take);
            for (int i = 0; i < 18; i++) {
                shells.put(chance.nextInt(4) == 0 ? "powder" : "iron", 14 + chance.nextInt(36), -15 + chance.nextInt(31), 3);
            }
            for (CraneFetch fetch = fetch(); fetch != null; fetch = fetch()) {       // until nothing is left that it can take
                clean(fetch);
                brought += fetch.took().size();
                fetch.took().values().forEach(id -> assertNotNull(shells.take(id)));
            }
        }
        assertTrue(brought > 200, "only " + brought);
    }

    @Test
    void noTwoShellsInOnePlace() {
        assertEquals(1, shells.put("iron", 20, 0, 3));
        assertEquals(0, shells.put("iron", 24, 1, 3));
        assertEquals(0, shells.put("", 40, 1, 3));
        assertEquals(0, shells.put("iron", Double.NaN, 1, 3));
        assertEquals(2, shells.put("iron", 25, 0, 3));
        assertEquals(3, shells.put("iron", 20, 2, 3));
        assertNotNull(shells.take(3));
        assertNull(shells.take(3));
        assertEquals(4, shells.put("iron", 20, 2, 3), "a number is given only once");
    }

    @Test
    void theWorldKeepsThem() {
        shells.put("iron", 20, 0, 3);
        shells.put("powder", 30, 4.5, -7);
        shells.take(shells.put("iron", 40, 0, 3));
        CraneShells again = new CraneShells(2.5, 1);
        again.load(shells.save());
        assertEquals(List.copyOf(shells.all()), List.copyOf(again.all()));
        assertEquals(4, again.put("iron", 40, 0, 3));
    }

    @Test
    void aDamagedFileLosesNoOtherShellAndGivesNoNumberTwice() {
        shells.put("iron", 20, 0, 3);
        shells.put("iron", 0, 0, 0);
        CompoundTag saved = shells.save();
        saved.getList("shells", Tag.TAG_COMPOUND).getCompound(0).remove("x");
        saved.getList("shells", Tag.TAG_COMPOUND).getCompound(0).putString("y", "left");
        saved.getList("shells", Tag.TAG_COMPOUND).getCompound(0).putDouble("z", 0);
        shells.load(saved);
        assertEquals(List.of(2), shells.all().stream().map(Shell::id).toList());
        saved.putInt("next", Integer.MAX_VALUE - 1);
        shells.load(saved);
        assertEquals(Integer.MAX_VALUE - 1, shells.put("iron", 20, 0, 3));
        assertEquals(0, shells.put("iron", 40, 0, 3), "all numbers are given");
        CraneShells again = new CraneShells(2.5, 1);
        again.load(shells.save());
        assertEquals(List.copyOf(shells.all()), List.copyOf(again.all()));
        assertEquals(0, again.put("iron", 40, 0, 3));
    }
}
