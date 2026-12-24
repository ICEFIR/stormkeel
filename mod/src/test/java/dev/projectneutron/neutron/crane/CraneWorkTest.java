package dev.projectneutron.neutron.crane;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.crane.CraneShells.Shell;
import dev.projectneutron.neutron.crane.CraneTrip.Hang;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import dev.projectneutron.neutron.crane.CraneWork.Order;
import dev.projectneutron.neutron.crane.CraneWork.Seen;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

/** The invented crane of {@link CranePlannerTest}, with three trays. */
class CraneWorkTest {
    static final CraneKind KIND = new CraneKind(CranePlannerTest.SHAPE, 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0));

    /** What a reload may bring: longer shells, other ammunition, fewer grabs, a shorter crane. */
    static final List<CraneKind> KINDS = List.of(KIND, new CraneKind(CranePlannerTest.SHAPE, 3, 1.4, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0)),
        new CraneKind(CranePlannerTest.SHAPE, 2.5, 1, "powder", 8, 17, 11, List.of(-8.0, 0.0, 8.0)),
        new CraneKind(new CraneShape(2, 8, 50, 15, 7, 26, -9, 27, 19, 23, 3, 2, 3, 3, .3, .25, .4, 12, 13), 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 8.0)),
        new CraneKind(new CraneShape(3, 8, 30, 15, 8, 20, -9, 27, 19, 23, 3, 2, 3, 3, .5, .5, .5, 12, 5), 2.5, 1, "iron", 10, 15, 11, List.of(-9.0, 0.0, 9.0)),
        new CraneKind(CranePlannerTest.SHAPE, 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0), spots(3, 24, 30), new CraneKind.Store(spots(-6, 38), 5)));

    /** With twelve cradles and a store for ten, whose hatch is at x 38. */
    static final CraneKind STORE = new CraneKind(CranePlannerTest.SHAPE, 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0), spots(3, 20, 26, 32, 46), new CraneKind.Store(spots(-6, 38), 10));

    private final CraneField field = new CraneField(0, -28, 60, 28);
    private CraneWork crane = new CraneWork(KIND);

    private static List<CraneKind.Spot> spots(double z, double... xs) {
        return Arrays.stream(xs).boxed().flatMap(x -> Stream.of(-8.0, 0.0, 8.0).map(y -> new CraneKind.Spot(x, y, z))).toList();
    }

    private static void hatch(CraneField field, double[][] columns) {
        for (int x = 35; x < 41; x++) {
            for (int y = -11; y < 11; y++) {
                field.set(x, y, columns[x][y + 28] = -9);
            }
        }
    }

    /** A crane with a store and as many shells in it. */
    private void store(int shells, Order order) {
        hatch(field, new double[60][56]);
        crane = new CraneWork(STORE);
        crane.order(order);
        for (int i = 0; i < shells; i++) {
            assertTrue(crane.stock("iron") > 0);
        }
    }

    private long onDeck() {
        return crane.deck().all().stream().filter(shell -> shell.z() > 0).count();
    }

    private long below() {
        return crane.stored().size() + crane.deck().all().size() - onDeck();
    }

    /** Lets the guns take all three. */
    private void salvo() {
        for (int g = 0; g < 3; g++) {
            assertTrue(crane.feed(g) != null, "tray " + g + " is empty");
        }
    }

    @Test
    void readyLaysTheDeckFullAndFeedsFromThere() {
        store(10, Order.READY);
        long now = run(0, true);
        assertEquals(List.of(3, 7L, 0L), List.of(crane.trays().size(), onDeck(), below()), "first the guns, then the deck");
        for (Shell shell : crane.deck().all()) {
            assertTrue(STORE.cradles().contains(new CraneKind.Spot(shell.x(), shell.y(), shell.z())), "it lies in a cradle: " + shell);
        }
        while (crane.stock("iron") > 0) { }
        salvo();
        crane.next(field, true, now);
        assertTrue(crane.wanted(now).stream().allMatch(id -> crane.deck().get(id).z() > 0), "the guns are fed from the deck");
        run(now, true);
        assertEquals(List.of(3, 12L, 2L), List.of(crane.trays().size(), onDeck(), below()), "and the deck is filled again");
    }

    @Test
    void clearFeedsFromTheStoreAndStowsTheDeck() {
        store(4, Order.CLEAR);
        for (double x : new double[] {20, 32}) {
            for (int y = -8; y <= 8; y += 8) {
                crane.put("iron", x, y, 3);
            }
        }
        crane.next(field, true, 0);
        assertTrue(crane.wanted(0).stream().allMatch(id -> crane.deck().get(id).z() < 0), "the guns are fed from the store");
        run(0, true);
        assertEquals(List.of(3, 0L, 7L), List.of(crane.trays().size(), onDeck(), below()));
    }

    @Test
    void whateverTheLeverSaysNoTrayStaysEmptyWhileThereIsAShell() {
        store(3, Order.READY);
        run(0, true);
        assertEquals(3, crane.trays().size(), "out of the store, with an empty deck");
        store(0, Order.CLEAR);
        crane.put("iron", 20, -8, 3);
        crane.put("iron", 26, 0, 3);
        crane.put("iron", 32, 8, 3);
        run(0, true);
        assertEquals(3, crane.trays().size(), "off the deck, with an empty store");
    }

    @Test
    void aFullStoreTakesNoMore() {
        store(10, Order.CLEAR);
        assertEquals(0, crane.stock("iron"));
        assertEquals(0, new CraneWork(KIND).stock("iron"));
        for (int y = -8; y <= 8; y += 8) {
            crane.put("iron", 20, y, 3);
            crane.put("iron", 26, y, 3);
        }
        long now = run(0, true);
        assertEquals(List.of(3, 3L, 10L), List.of(crane.trays().size(), onDeck(), below()), "three went to the guns, so there was room for three");
        salvo();
        run(now, true);
        assertEquals(List.of(3, 0L, 10L), List.of(crane.trays().size(), onDeck(), below()));
    }

    /** What it holds when the trays are full already: somebody turned the lever, or loaded a gun by hand. */
    @Test
    void whatItHoldsAndNobodyNeedsIsPutDown() {
        for (Order order : List.of(Order.READY, Order.CLEAR)) {
            store(6, order);
            long now = run(0, false);
            assertEquals(3, crane.held().size());
            CompoundTag tag = crane.save(now);
            tag.put("trays", tag.getCompound("held").copy());
            for (int g = 0; g < 3; g++) {
                tag.getCompound("trays").getCompound(String.valueOf(g)).putInt("id", 100 + g);
            }
            crane = CraneWork.read(STORE, tag);
            crane.wake(now);
            run(now, true);
            assertTrue(crane.held().isEmpty(), order + " leaves shells in the grabs");
            assertEquals(6, onDeck() + below());
            assertEquals(order == Order.READY ? 6 : 0, onDeck());
        }
    }

    /** Full trays, these grabs still holding a shell, and only these cradles: how many come to lie on deck. */
    private int putsDown(List<CraneKind.Spot> cradles, int... holding) {
        CompoundTag tag = new CraneWork(KIND).save(0), held = new CompoundTag(), trays = new CompoundTag();
        for (int g = 0; g < 3; g++) {
            CompoundTag one = new CompoundTag();
            one.putInt("id", 1 + g);
            one.putString("kind", "iron");
            trays.put(String.valueOf(g), one);
        }
        for (int g : holding) {
            CompoundTag one = new CompoundTag();
            one.putInt("id", 11 + g);
            one.putString("kind", "iron");
            held.put(String.valueOf(g), one);
        }
        tag.put("held", held);
        tag.put("trays", trays);
        crane = CraneWork.read(new CraneKind(KIND.shape(), 2.5, 1, "iron", 8, 17, 11, KIND.trays(), cradles, null), tag);
        crane.wake(0);
        run(0, true);
        assertEquals(holding.length, crane.held().size() + crane.deck().all().size());
        return crane.deck().all().size();
    }

    /** The grabs cannot pass each other, so one without work needs its room too, and one that holds a shell comes before it. */
    @Test
    void fewPlacesGoToTheGrabsThatHoldSomething() {
        List<CraneKind.Spot> one = List.of(new CraneKind.Spot(26, 0, 3)), two = List.of(new CraneKind.Spot(26, -8, 3), new CraneKind.Spot(26, 0, 3));
        for (int g = 0; g < 3; g++) {
            assertEquals(1, putsDown(one, g), "grab " + g);
        }
        assertEquals(2, putsDown(two, 0, 1));
        assertEquals(0, putsDown(two, 0, 2), "between them there is no room for the empty one");
    }

    /** Nothing can be reached: then it stands still, and says nothing to the players again and again. */
    @Test
    void whereNothingCanBeDoneItRests() {
        for (Order order : List.of(Order.READY, Order.CLEAR)) {
            store(5, order);
            crane.put("iron", 26, 0, 3);
            for (int y = -20; y < 20; y++) {
                field.set(16, y, 30);
            }
            crane.next(field, true, 0);
            for (int now = 1; now < 2000; now++) {
                crane.tick(now);
                crane.next(field, true, now);
            }
            assertFalse(crane.next(field, true, 2000), order + " finds something to say each tick");
            assertEquals(6, crane.trays().size() + crane.held().size() + onDeck() + below());
            for (int y = -20; y < 20; y++) {
                field.set(16, y, 0);
            }
        }
    }

    /** The trip was planned for another file: its shells are not set down where this one has neither tray nor cradle. */
    @Test
    void aTripOfAnotherFileSetsNothingDownHere() {
        crane = new CraneWork(KINDS.get(4));
        for (int y = -9; y <= 9; y += 9) {
            crane.put("iron", 20, y, 3);
        }
        long now = 0;
        while (crane.held().size() < 3 || !crane.busy()) {
            crane.tick(now);
            crane.next(field, true, now++);
        }
        crane = CraneWork.read(KIND, crane.save(now));
        assertFalse(crane.busy());
        assertEquals(3, crane.held().size());
        run(now, true);
        assertEquals(3, crane.trays().size());
    }

    @Test
    void aSmallerStoreLosesNothing() {
        store(10, Order.STOP);
        CraneKind small = new CraneKind(STORE.shape(), 2.5, 1, "iron", 8, 17, 11, STORE.trays(), List.of(), new CraneKind.Store(spots(-6, 38), 4));
        CraneWork other = CraneWork.read(small, crane.save(0));
        assertEquals(List.of(4, 6), List.of(other.stored().size(), other.left().size()));
        assertEquals(10, CraneWork.read(KIND, crane.save(0)).left().size(), "and without a store all are left over");
        assertEquals(all(crane, 0), all(other, 0));
    }

    @Test
    void placesThatNoShellFitsAreRefused() {
        for (CraneKind.Spot wrong : List.of(new CraneKind.Spot(8, 0, 3), new CraneKind.Spot(60, 0, 3), new CraneKind.Spot(20, 16, 3), new CraneKind.Spot(20, 1, 3), new CraneKind.Spot(30, 0, Double.NaN))) {
            List<CraneKind.Spot> two = List.of(new CraneKind.Spot(20, 0, 3), wrong);
            assertThrows(IllegalArgumentException.class, () -> new CraneKind(STORE.shape(), 2.5, 1, "iron", 8, 17, 11, STORE.trays(), two, null), wrong.toString());
            assertThrows(IllegalArgumentException.class, () -> new CraneKind(STORE.shape(), 2.5, 1, "iron", 8, 17, 11, STORE.trays(), List.of(), new CraneKind.Store(two, 5)), wrong.toString());
        }
        for (int holds : new int[] {0, 257}) {
            assertThrows(IllegalArgumentException.class, () -> new CraneKind(STORE.shape(), 2.5, 1, "iron", 8, 17, 11, STORE.trays(), List.of(), new CraneKind.Store(spots(-6, 38), holds)));
        }
    }

    /** Runs until it has nothing to do, and returns the tick. */
    private long run(long now, boolean free) {
        long until = now + 20_000;
        for (int idle = 0; idle < 3; now++) {
            assertTrue(now < until, "it never comes to an end");
            crane.tick(now);
            idle = crane.next(field, free, now) || crane.busy() ? 0 : idle + 1;
        }
        return now;
    }

    @Test
    void fromTheDeckIntoTheTraysAndTheGuns() {
        int a = crane.put("iron", 44, -15, 3), b = crane.put("iron", 20, 1, 3), c = crane.put("iron", 32, 15, 3), powder = crane.put("powder", 20, 10, 3);
        long now = run(0, false);
        assertEquals(Set.of(0, 1, 2), crane.held().keySet());       // they hang ready over the trays until the way down is free
        crane.at(now).grabs().forEach(grab -> assertEquals(17, grab.z()));
        now = run(now, true);
        assertEquals(List.of(a, b, c), crane.trays().values().stream().map(Shell::id).toList());
        assertTrue(crane.held().isEmpty());
        assertEquals(a, crane.feed(0).id());
        assertEquals(null, crane.feed(0));
        int d = crane.put("iron", 40, -5, 3);
        run(now, true);
        assertEquals(d, crane.trays().get(0).id());
        assertEquals(powder, crane.deck().all().iterator().next().id());
    }

    @Test
    void nothingIsLaidIntoTheWayDownToTheTrays() {
        assertEquals(0, crane.put("iron", 13, 0, 3));
        assertEquals(0, crane.put("iron", 8, 11.5, 3));
        assertEquals(1, crane.put("iron", 13.5, 0, 3));
        assertEquals(2, crane.put("iron", 8, 12, 3));
    }

    @Test
    void theNumberOfAShellInATrayIsNotGivenAgain() {
        crane.put("iron", 20, 0, 3);
        run(0, true);
        CompoundTag tag = crane.save(5000);
        tag.putInt("next", 1);
        assertEquals(2, CraneWork.read(KIND, tag).put("iron", 20, 0, 3));
    }

    @Test
    void stopMeansStop() {
        crane.put("iron", 44, 0, 3);
        assertTrue(crane.order(Order.STOP));
        assertFalse(crane.order(Order.STOP));
        assertFalse(crane.next(field, true, 0));
        crane.order(Order.READY);
        assertTrue(crane.next(field, true, 0));
        assertTrue(crane.busy());
        assertThrows(IllegalStateException.class, () -> crane.put("iron", 20, 0, 3));
    }

    /** Whoever turns the lever is obeyed at the next moment at which a shell is held or not, and need not turn it twice. */
    @Test
    void theLeverIsObeyedAtOnce() {
        for (int at = 0; at < 330; at++) {
            crane = new CraneWork(KIND);
            crane.put("iron", 44, 0, 3);
            crane.next(field, true, 0);
            long now = 0;
            for (; now < at; now++) {
                crane.tick(now);
                crane.next(field, true, now);
            }
            crane.order(Order.STOP);
            for (int more = 0; more < 13 + 30; more++, now++) {       // the jaws, and at the trays the way up
                crane.tick(now);
                crane.next(field, true, now);
            }
            assertFalse(crane.busy() && !crane.inTrays(now), "stopped at " + at + " it still moves");
            Pose stands = crane.at(now);
            for (int more = 0; more < 200; more++, now++) {
                crane.tick(now);
                crane.next(field, true, now);
            }
            assertFalse(crane.busy() || crane.inTrays(now), "stopped at " + at);
            assertTrue(stands.equals(crane.at(now)) || crane.at(now).grabs().stream().allMatch(grab -> grab.z() == 17), "only out of the trays");
        }
    }

    @Test
    void anotherOrderBeginsWithAnotherTrip() {
        store(7, Order.READY);
        long now = 0;
        while (crane.trays().size() < 3 || !crane.busy() || crane.inTrays(now)) {
            crane.tick(now);
            crane.next(field, true, now++);
        }
        Set<Integer> wanted = crane.wanted(now);
        assertFalse(wanted.isEmpty(), "it lays shells on deck");
        crane.order(Order.CLEAR);
        crane.tick(now);
        assertFalse(crane.busy());
        assertFalse(crane.next(field, true, now), "all lie in the store already");
    }

    @Test
    void aBrokenTripLosesNothing() {
        int id = crane.put("iron", 44, 0, 3);
        crane.next(field, true, 0);
        long now = 0;
        while (crane.at(now).grabs().get(1).shut() == 0) {
            now++;
        }
        Pose jaws = crane.at(now);
        assertFalse(crane.cut(now), "a shell is held or it is not");
        assertEquals(jaws, crane.at(now));
        while (!crane.cut(now)) {
            now++;
        }
        assertEquals(id, crane.held().get(1).id());
        assertEquals(1, crane.at(now).grabs().get(1).shut());
        assertEquals(44, crane.at(now).x());
        run(now, true);
        assertEquals(id, crane.trays().get(1).id());
    }

    private static Set<Integer> all(CraneWork crane, long now) {
        Set<Integer> out = new TreeSet<>();
        crane.seen(now).forEach(one -> assertTrue(out.add(one.shell().id()), "shell " + one.shell().id() + " is in two places"));
        crane.left().forEach(shell -> assertTrue(out.add(shell.id()), "shell " + shell.id() + " is left over and yet there"));
        crane.stored().forEach(shell -> assertTrue(out.add(shell.id()), "shell " + shell.id() + " is in the store and yet there"));
        return out;
    }

    /** At every tick, with the lever at both places, also saved and read there: it comes back to where the guns may move, and goes on to the end. */
    @Test
    void brokenOffAtEveryTick() {
        for (Order order : Order.values()) {
            for (boolean saved : new boolean[] {false, true}) {
                for (long at = 0; ; at++) {
                    crane = new CraneWork(KIND);
                    for (int y = -8; y <= 8; y += 8) {
                        crane.put("iron", 32, y, 3);
                    }
                    long now = 0;
                    boolean busy = true;
                    for (; now < at && busy; now++) {
                        crane.tick(now);
                        crane.next(field, true, now);
                        busy = crane.busy();
                    }
                    if (!busy) {
                        assertTrue(at > 300, "the whole way is " + at);
                        break;
                    }
                    if (saved) {
                        crane = CraneWork.read(KIND, crane.save(now));
                        crane.wake(now);
                    }
                    while (!crane.cut(now)) {
                        now++;
                    }
                    crane.order(order);
                    long until = now + 100;
                    while (crane.inTrays(now)) {
                        crane.tick(now);
                        crane.next(field, true, now);
                        assertTrue(++now < until, "broken off at " + at + " it stays in the trays");
                        if (order == Order.READY && !crane.inTrays(now)) {
                            break;
                        }
                    }
                    assertEquals(Set.of(1, 2, 3), all(crane, now));
                    crane.order(Order.READY);
                    for (long end = now + 700; now < end; now++) {
                        crane.tick(now);
                        crane.next(field, true, now);
                    }
                    assertEquals(3, crane.trays().size(), "broken off at " + at);
                    assertFalse(crane.inTrays(now));
                }
            }
        }
    }

    @Test
    void anotherFileDeletesNothing() {
        crane.put("iron", 20, 0, 3);
        crane.put("iron", 25, 0, 3);
        CraneWork other = CraneWork.read(KINDS.get(1), crane.save(0));
        assertEquals(Set.of(1, 2), all(other, 0));
        assertEquals(1, other.left().size());
        assertEquals(Set.of(1, 2), all(CraneWork.read(KIND, other.save(0)), 0), "also after another save");
        other.next(field, true, 0);
        assertTrue(other.left().isEmpty(), "there is room elsewhere");
        for (int y = -14; y <= 14; y += 14) {
            crane.put("iron", 34, y, 3);
        }
        run(0, true);
        CraneWork two = CraneWork.read(KINDS.get(3), crane.save(9000));
        assertEquals(all(crane, 9000), all(two, 9000));
        assertEquals(2, two.trays().size());
        assertEquals(1, two.left().size());
    }

    /**
     * Whole lives by chance. A second crane knows only what the players are told, a third one is what the world would read. No shell is ever lost,
     * doubled or renamed, nothing is touched, and all three agree at every moment.
     */
    @Test
    void livesByChance() {
        int[] did = new int[3];
        for (int life = 1; life <= 30; life++) {
            live(new Random(life * 101L), life % 3 == 0 ? KIND : STORE, 5000, did);
        }
        assertTrue(did[0] > 60 && did[1] > 10 && did[2] > 5, "to the guns, onto a cradle and into the store came only " + Arrays.toString(did));
    }

    static void live(Random chance, CraneKind kind, int ticks, int[] did) {
        CraneField field = new CraneField(0, -28, 60, 28);
        double[][] columns = new double[60][56];
        hatch(field, columns);
        for (int i = Math.max(0, chance.nextInt(16) - 8); i > 0; i--) {
            int x = 12 + chance.nextInt(38), y = -17 + chance.nextInt(34);
            field.set(x, y, columns[x][y + 28] = 1 + chance.nextInt(8));
        }
        CraneWork crane = new CraneWork(kind);
        Set<Integer> all = new TreeSet<>();
        long now = chance.nextInt(1000);
        for (int i = chance.nextInt(12); i > 0; i--) {
            int id = crane.stock("iron");
            assertTrue(id == 0 || all.add(id));
        }
        CraneWork told = CraneWork.read(kind, crane.tell());
        boolean free = true;
        int calm = List.of(1, 4, 16).get(chance.nextInt(3));      // where something happens all the time, no long work is ever done
        for (int i = 0; i < ticks; i++, now++) {
            Set<Shell> lay = Set.copyOf(crane.deck().all());
            boolean change = crane.tick(now);
            crane.deck().all().stream().filter(shell -> !lay.contains(shell)).forEach(shell -> did[shell.z() < 0 ? 2 : 1]++);
            if (chance.nextInt(40) == 0) {
                free = chance.nextInt(3) != 0;
            }
            if (chance.nextInt(60 * calm) == 0 && crane.cut(now)) {                 // something was built, or somebody laid a shell there
                change = true;
                double x = 8 + chance.nextInt(43), y = -15 + chance.nextInt(31);
                Pose at = crane.at(now);
                if (at.grabs().stream().noneMatch(grab -> Math.abs(x - at.x()) < 7 && Math.abs(y - grab.y()) < 5)) {
                    int id = columns[(int) x][(int) y + 28] > 0 ? 0 : crane.put(chance.nextInt(4) == 0 ? "powder" : "iron", x, y, 10);
                    assertTrue(id == 0 || all.add(id), "a number was given twice");
                }
            }
            if (chance.nextInt(200 * calm) == 0) {
                change |= crane.order(Order.values()[chance.nextInt(3)]);
            }
            if (chance.nextInt(150 * calm) == 0) {
                int id = crane.stock("iron");
                assertTrue(id == 0 || all.add(id), "a number was given twice");
                change = true;
            }
            if (chance.nextInt(100 * calm) == 0) {
                Shell shell = crane.feed(chance.nextInt(3));
                if (shell != null) {
                    change = true;
                    did[0]++;
                    assertTrue(all.remove(shell.id()), "the guns got a shell that is not there");
                }
            }
            if (chance.nextInt(80 * calm) == 0) {                                   // somebody stood in the way
                int waits = 1 + chance.nextInt(20);
                Pose before = crane.at(now);
                crane.shift(waits);
                now += waits;
                assertEquals(before, crane.at(now));
                change = true;
            }
            if (chance.nextInt(150 * calm) == 0) {                                  // saved, and read much later
                Pose before = crane.at(now);
                crane = CraneWork.read(kind, crane.save(now));
                assertEquals(before, crane.at(now + 12345), "it moves although nobody is there");
                now += chance.nextInt(5000);
                crane.wake(now);
                assertEquals(before, crane.at(now));
                change = true;
            }
            if (chance.nextInt(400 * calm) == 0) {                                  // the save is damaged, but for its shells, or another file has come
                CompoundTag tag = crane.save(now);
                if (chance.nextBoolean()) {
                    for (int k = 1 + chance.nextInt(3); k > 0; k--) {
                        damage(tag, chance);
                    }
                } else {
                    kind = KINDS.get(chance.nextInt(KINDS.size()));
                }
                crane = CraneWork.read(kind, tag);
                crane.wake(now);
                change = true;
                for (int more = 0; more < 20 && !crane.cut(now); more++) {   // as in the world: a trip out of a save is planned anew
                    now++;
                }
                if (!clear(crane, columns, now)) {                           // it stands parked where now something else is: nobody can help that
                    return;
                }
            }
            change |= crane.next(field, free, now);
            if (change) {
                told = CraneWork.read(kind, crane.tell());
            }
            for (double tick : new double[] {now, now + chance.nextDouble()}) {
                assertEquals(crane.at(tick), told.at(tick));
                assertEquals(crane.seen(tick), told.seen(tick));
                assertEquals(crane.stored(), told.stored());
            }
            assertEquals(all, all(crane, now));
            assertTrue(kind.shape().holds(crane.at(now)), crane.at(now).toString());
            assertTrue(clear(crane, columns, now), "it touches something at " + crane.at(now));
        }
    }

    /** Whether no grab touches what stands or lies there; and a shell hangs only in a grab that is shut. */
    private static boolean clear(CraneWork crane, double[][] columns, long now) {
        CraneKind kind = crane.kind();
        List<Seen> seen = crane.seen(now);
        Pose at = crane.at(now);
        List<Shell> lying = seen.stream().filter(one -> one.grab() < 0 && one.tray() < 0).map(Seen::shell).toList();
        for (int g = 0; g < at.grabs().size(); g++) {
            Hang grab = at.grabs().get(g);
            int mine = g;
            assertTrue(grab.shut() > 0 || seen.stream().noneMatch(one -> one.grab() == mine), "a shell hangs in an open grab");
            List<Shell> others = lying.stream().filter(shell -> shell.x() != at.x() || shell.y() != grab.y()).toList();      // it is right above that one
            double top = CraneSearchTest.highest(columns, others, kind.shellLong(), kind.shellRound(), at.x() - 3, at.x() + 3, grab.y() - 3, grab.y() + 3);
            if (top > grab.z() - 2 + 1e-6) {
                return false;
            }
        }
        return true;
    }

    @Test
    void aSaveThatDoesNotFitKeepsEveryShell() {
        for (int i = 0; i < 5; i++) {
            crane.put("iron", 20 + 6 * i, 0, 3);
        }
        run(0, true);
        crane.put("iron", 14, 12, 3);
        crane.feed(1);
        assertTrue(crane.next(field, true, 5000));
        Set<Integer> all = all(crane, 5000);
        assertEquals(5, all.size());
        Random chance = new Random(6);
        for (int i = 0; i < 3000; i++) {
            CompoundTag tag = crane.save(5000 + chance.nextInt(200));
            damage(tag, chance);
            if (chance.nextBoolean()) {
                tag.putInt("next", 1);
            }
            CraneWork read = CraneWork.read(KIND, tag);
            read.wake(9000);
            Set<Integer> left = all(read, 9100);
            assertEquals(all, left);
            assertTrue(KIND.shape().holds(read.at(9100)));
            read.tick(9100);
            read.inTrays(9100);
            read.next(field, true, 9100);
            read = CraneWork.read(KIND, tag);
            read.wake(9000);
            if (!read.busy()) {
                assertFalse(all.contains(read.put("iron", 50, 15, 3)), "a number was given twice");
            }
        }
    }

    @Test
    void aTripWithoutStopsIsNone() {
        crane.put("iron", 20, 0, 3);
        CompoundTag tag = crane.save(0);
        tag.put("stops", new ListTag());
        CraneWork read = CraneWork.read(KIND, tag);
        assertFalse(read.busy() || read.inTrays(0));
        tag.putString("stops", "none");
        assertFalse(CraneWork.read(KIND, tag).inTrays(0));
        assertEquals(Set.of(1), all(read, 0));
    }

    /** Something in a save, but not what says which shells there are: gone, of another kind, or nonsense. */
    private static void damage(CompoundTag tag, Random chance) {
        List<CompoundTag> all = new ArrayList<>();
        collect(tag, all);
        CompoundTag one = all.get(chance.nextInt(all.size()));
        List<String> keys = one.getAllKeys().stream().filter(key -> !(one == tag && Set.of("shells", "held", "trays", "left", "stored").contains(key))).sorted().toList();
        if (keys.isEmpty()) {
            return;
        }
        String key = keys.get(chance.nextInt(keys.size()));
        switch (chance.nextInt(9)) {
            case 0, 1 -> one.remove(key);
            case 2 -> one.putString(key, "SET");
            case 3 -> one.putDouble(key, List.of(Double.NaN, Double.POSITIVE_INFINITY, -1e300, 0.0, 8.0).get(chance.nextInt(5)));
            case 4 -> one.put(key, new ListTag());
            case 5 -> one.put(key, new CompoundTag());
            case 6 -> one.putLong(key, chance.nextBoolean() ? Long.MIN_VALUE : Long.MAX_VALUE);
            case 7 -> one.putInt(key, chance.nextInt(60) - 10);
            default -> {
                if (one.get(key) instanceof ListTag list && !list.isEmpty()) {
                    list.remove(chance.nextInt(list.size()));
                }
            }
        }
    }

    private static void collect(CompoundTag tag, List<CompoundTag> out) {
        out.add(tag);
        for (String key : tag.getAllKeys().stream().sorted().toList()) {
            if (Set.of("shells", "held", "trays", "left", "stored").contains(key)) {
                continue;
            }
            if (tag.get(key) instanceof CompoundTag in) {
                collect(in, out);
            } else if (tag.get(key) instanceof ListTag list) {
                list.stream().filter(CompoundTag.class::isInstance).forEach(in -> collect((CompoundTag) in, out));
            }
        }
    }
}
