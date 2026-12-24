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
import java.util.Map;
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

    /** The hatch as high as the deck, with cradles so close that shells lie in each other's way. */
    static final CraneKind BESIDE = new CraneKind(CranePlannerTest.SHAPE, 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0),
        List.of(new CraneKind.Spot(30, -15, 3), new CraneKind.Spot(30, -4, 3), new CraneKind.Spot(30, 15, 3), new CraneKind.Spot(46, 0, 3)), new CraneKind.Store(35, 3, List.of(-15.0, 0.0, 15.0)));

    /** What a reload may bring: longer shells, other ammunition, fewer grabs, a shorter crane. */
    static final List<CraneKind> KINDS = List.of(KIND, new CraneKind(CranePlannerTest.SHAPE, 3, 1.4, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0)),
        new CraneKind(CranePlannerTest.SHAPE, 2.5, 1, "powder", 8, 17, 11, List.of(-8.0, 0.0, 8.0)),
        new CraneKind(new CraneShape(2, 8, 50, 15, 7, 26, -9, 27, 19, 23, 3, 2, 3, 3, .3, .25, .4, 12, 13), 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 8.0)),
        new CraneKind(new CraneShape(3, 8, 30, 15, 8, 20, -9, 27, 19, 23, 3, 2, 3, 3, .5, .5, .5, 12, 5), 2.5, 1, "iron", 10, 15, 11, List.of(-9.0, 0.0, 9.0)),
        new CraneKind(CranePlannerTest.SHAPE, 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0), spots(3, 24, 30), new CraneKind.Store(38, -6, List.of(-8.0, 0.0, 8.0))), BESIDE);

    /** With twelve cradles and a store, whose hatch is at x 38. */
    static final CraneKind STORE = new CraneKind(CranePlannerTest.SHAPE, 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0), spots(3, 20, 26, 32, 46), new CraneKind.Store(38, -6, List.of(-8.0, 0.0, 8.0)));

    /** The same with a hatch that shuts, and no place to rest at. */
    static final CraneKind LID = new CraneKind(STORE.shape(), 2.5, 1, "iron", 8, 17, 11, STORE.trays(), STORE.cradles(), new CraneKind.Store(38, -6, List.of(-8.0, 0.0, 8.0), 9));

    /** Its legs run so close by the outer cradles that a timber there can reach into their way. */
    static final CraneKind NARROW = new CraneKind(new CraneShape(3, 8, 50, 15, 7, 26, -9, 27, 16.25, 20, 3, 2, 3, 1.25, .3, .25, .4, 12, 13), 2.5, 1.25, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0),
        Stream.of(20.0, 26.0, 32.0, 46.0).flatMap(x -> Stream.of(-15.0, 0.0, 15.0).map(y -> new CraneKind.Spot(x, y, 3))).toList(), new CraneKind.Store(38, -6, List.of(-8.0, 0.0, 8.0), 60));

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
        for (int i = 0; i < 10; i++) {
            crane.stock("iron");
        }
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
        assertEquals(2, putsDown(two, 0, 2), "one after the other, for between them there is no room for the empty grab");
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
    void withoutItsStoreAllAreLeftOver() {
        store(10, Order.STOP);
        assertEquals(0, new CraneWork(KIND).stock("iron"));
        CraneWork other = CraneWork.read(KIND, crane.save(0));
        assertEquals(10, other.left().size());
        assertEquals(all(crane, 0), all(other, 0));
        assertEquals(10, CraneWork.read(STORE, other.save(0)).left().size());
        other = CraneWork.read(STORE, other.save(0));
        other.next(field, true, 0);
        assertEquals(10, other.stored().size(), "and they go back when it is there again");
    }

    /** The hatch at the height of the deck, right beside the shells there. */
    /** One grab goes down in a cradle, or a little beside it, onto timbers by chance: it may, just when every column under it is low enough or carries the shell of that very cradle. */
    @Test
    void theGapInACradleIsForItsOwnGrabAlone() {
        Random chance = new Random(11);
        int[] seen = new int[4];
        for (int i = 0; i < 40_000; i++) {
            CraneKind kind = chance.nextBoolean() ? STORE : NARROW;
            CraneKind.Spot spot = kind.cradles().get(chance.nextInt(kind.cradles().size()));
            CraneField deck = new CraneField(0, -28, 60, 28);
            double[][] columns = new double[60][56];
            for (int k = chance.nextInt(5); k > 0; k--) {
                int x = (int) spot.x() - 4 + chance.nextInt(8), y = (int) spot.y() - 3 + chance.nextInt(6);
                deck.set(x, y, columns[x][y + 28] = .5 * (1 + chance.nextInt(5)));
            }
            double x = spot.x() + (chance.nextInt(4) == 0 ? .5 * (chance.nextInt(5) - 2) : 0), z = chance.nextInt(6) == 0 ? spot.z() + .5 * (chance.nextInt(3) - 1) : spot.z();
            double y = Math.clamp(spot.y() + (chance.nextInt(2) == 0 ? .25 * (chance.nextInt(17) - 8) : 0), -15, 15);
            boolean free = true, own = x == spot.x() && y == spot.y() && z == spot.z(), gap = false;
            for (int cx = 0; cx < 60; cx++) {
                for (int cy = -28; cy < 28; cy++) {
                    double top = columns[cx][cy + 28];
                    if (top > z - 2 && cx + 1 > x - 3 && cx < x + 3 && cy + 1 > y - kind.shape().wideHalf() && cy < y + kind.shape().wideHalf()) {
                        boolean carries = own && carries(kind, x, y, cx, cy, top);
                        free &= carries;
                        gap |= carries;
                    }
                }
            }
            int grab = y < -4 ? 0 : y > 4 ? 2 : 1;
            assertEquals(free, new CraneDeck(kind.shape(), deck, new CraneShells(kind.shellLong(), kind.shellRound()), kind.cradles()).hinders(grab, x, y, z, List.of()) == null,
                "at " + x + " " + y + " " + z + " by " + spot);
            seen[(free ? 2 : 0) + (gap ? 1 : 0)]++;
        }
        assertTrue(Arrays.stream(seen).allMatch(n -> n > 500), "too few of one kind: " + Arrays.toString(seen));
    }

    /** The crane with the store, which rests at x 50, far from the trays. */
    private static final CraneKind HOME = home(50);

    private static CraneKind home(double x) {
        return new CraneKind(STORE.shape(), 2.5, 1, "iron", 8, 17, 11, STORE.trays(), STORE.cradles(), new CraneKind.Store(38, -6, List.of(-8.0, 0.0, 8.0), 27), x);
    }

    /** With nothing left to do it goes home. Anything else comes first, also when it is on its way; and at the stop it stays where it is. */
    @Test
    void itRestsAtHome() {
        crane = new CraneWork(HOME);
        hatch(field, new double[60][56]);
        Pose home = crane.at(0);
        assertEquals(new Pose(50, STORE.trays().stream().map(y -> new Hang(y, 26, 0)).toList()), home);
        assertFalse(crane.wants(), "it begins there and wants nothing");
        for (double y : STORE.trays()) {
            crane.put("iron", 20, y, 3);
        }
        long now = run(0, true);
        assertEquals(3, crane.trays().size());
        assertEquals(home, crane.at(now), "it has fed the guns and is home again");
        assertFalse(crane.wants());

        crane.put("iron", 26, 0, 3);
        crane.put("iron", 26, 8, 3);
        crane.feed(1);
        for (long until = now + 5000; crane.trays().size() < 3 || crane.busy() || crane.at(now).x() < 20; now++) {      // the tray is full, and it is on its way home again
            assertTrue(now < until, "it never sets out for home: " + crane.at(now));
            crane.tick(now);
            crane.next(field, true, now);
            if (crane.trays().size() == 3 && crane.busy() && crane.at(now).x() > 20) {
                break;
            }
        }
        crane.feed(2);
        crane.tick(now);
        assertFalse(crane.busy(), "a tray is empty, so it stops at once");
        assertTrue(crane.at(now).x() > 8 && crane.at(now).x() < 50, "on the way: " + crane.at(now));
        now = run(now, true);
        assertEquals(3, crane.trays().size());
        assertEquals(home, crane.at(now));

        crane.put("iron", 32, 0, 3);
        crane.feed(0);
        for (int i = 0; i < 60; i++, now++) {
            crane.tick(now);
            crane.next(field, true, now);
        }
        crane.order(Order.STOP);
        now = run(now, true);
        assertTrue(crane.at(now).x() < 50 && !crane.wants(), "at the stop it stays: " + crane.at(now));
        assertThrows(IllegalArgumentException.class, () -> home(51));
        assertThrows(IllegalArgumentException.class, () -> home(Double.NaN));
    }

    /** Right over the hatch and low, with the hatch shut: it waits until that is open. Afterwards the hatch is shut again. */
    @Test
    void itWaitsForTheHatch() {
        hatch(field, new double[60][56]);
        crane = new CraneWork(home(38));
        crane.stock("iron");
        long now = 0, first = -1, low = -1, last = -1, shut = -1;
        for (; now < 2000 && crane.trays().isEmpty(); now++) {
            crane.tick(now);
            crane.next(field, true, now);
            boolean open = crane.opensHatch(now), below = crane.at(now).grabs().stream().anyMatch(grab -> grab.z() < 2);
            first = open && first < 0 ? now : first;
            low = below && low < 0 ? now : low;
            last = below ? now : last;
            shut = first >= 0 && !open && shut < 0 ? now : shut;
        }
        assertTrue(first >= 0 && low - first >= 28 && low - first <= 29, "it opens at " + first + ", and the first grab is below deck at " + low);
        assertEquals(last + 1, shut, "it shuts as soon as all are up");
        assertFalse(new CraneWork(STORE).opensHatch(0), "a hatch that cannot move has nothing to do");
    }

    /** With the last shell stowed it does not stay in the hatch, or that would never shut. At the stop it stays where it is. */
    @Test
    void itLeavesTheHatchWhenAllIsDone() {
        hatch(field, new double[60][56]);
        crane = new CraneWork(LID);
        crane.put("powder", 26, 0, 3);
        crane.order(Order.CLEAR);
        long now = run(0, true);
        assertEquals(1, crane.stored().size() + (int) crane.deck().all().stream().filter(shell -> shell.z() < 0).count(), "it is stowed");
        assertFalse(crane.opensHatch(now), "it hangs in the hatch: " + crane.at(now));
        crane.put("powder", 26, 0, 3);
        for (; !crane.inHatch(now); crane.tick(++now)) {
            crane.next(field, true, now);
        }
        crane.order(Order.STOP);
        now = run(now + 40, true);
        assertTrue(crane.opensHatch(now), "it stands still in it, and the hatch stays open");
    }

    /** Between two ticks as well: at any speed of the grabs the hatch is open before the first of them crosses the deck. */
    @Test
    void theHatchIsOpenBetweenTicksToo() {
        for (double lift : new double[] {.25, .39, .4, 1.7}) {
            for (int opens : new int[] {1, 2, 27}) {
                hatch(field, new double[60][56]);
                crane = new CraneWork(new CraneKind(new CraneShape(3, 8, 50, 15, 7, 26, -9, 27, 19, 23, 3, 2, 3, 3, .3, .25, lift, 12, 13), 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0), List.of(),
                    new CraneKind.Store(38, -6, List.of(-8.0, 0.0, 8.0), opens), 38.0));
                crane.stock("iron");
                double hatch = 0;
                int in = 0;
                for (long now = 0; now < 2000 && crane.trays().isEmpty(); now++) {
                    crane.tick(now);
                    crane.next(field, true, now);
                    double way = (crane.opensHatch(now) ? 1.0 : -1.0) / opens;
                    for (double part = 0; part < 1; part += 1.0 / 16) {
                        in += crane.inHatch(now + part) ? 1 : 0;
                        assertTrue(!crane.inHatch(now + part) || Math.clamp(hatch + part * way, 0, 1) > 1 - 1e-9, "lift " + lift + ", " + opens + " ticks: a grab is in it at " + (now + part) + " and it is open to " + (hatch + part * way));
                    }
                    hatch = Math.clamp(hatch + way, 0, 1);
                }
                assertTrue(in > 100 && crane.trays().size() == 1, "it was never below deck");
            }
        }
    }

    /** Something stands in the way home: it stays, and goes when the way is free. */
    @Test
    void itGoesHomeOnlyWhereItCan() {
        crane = new CraneWork(HOME);
        crane.put("iron", 20, 0, 3);
        long now = 0;
        for (; crane.trays().isEmpty(); crane.tick(++now)) {
            crane.next(field, true, now);
        }
        field.set(45, 20, 1);       // on the rail
        now = run(now, true);
        assertTrue(crane.at(now).x() < 45 && crane.wants(), "it stays: " + crane.at(now));
        field.set(45, 20, 0);
        assertEquals(50, crane.at(run(now, true)).x());
    }

    private static final CraneKind FLAT = new CraneKind(CranePlannerTest.SHAPE, 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0), List.of(), new CraneKind.Store(35, 3, List.of(-8.0, 0.0, 8.0)));

    /** A shell comes under the hatch only as the deck is on which the trip is planned: it may cover one that lies close by. */
    @Test
    void theTripFitsTheDeckOnWhichItRuns() {
        for (Order order : List.of(Order.READY, Order.CLEAR)) {
            crane = new CraneWork(FLAT);
            crane.order(order);
            int near = crane.put("iron", 30, 0, 3), below = crane.stock("iron");
            for (int now = 0; now < 3000; now++) {
                crane.tick(now);
                crane.next(field, true, now);
                assertTrue(clear(crane, new double[60][56], now), order + ": it touches something at " + crane.at(now));
            }
            assertEquals(Set.of(near, below), all(crane, 3000));
            assertEquals(2, crane.trays().size(), order + " feeds both");
        }
    }

    @Test
    void whatTheGunsCannotFireNeverComesIntoATray() {
        crane = new CraneWork(FLAT);
        for (int y = -8; y <= 8; y += 8) {
            crane.put("iron", 20, y, 3);
        }
        long now = run(0, true);
        crane.order(Order.CLEAR);
        int powder = crane.put("powder", 20, 0, 3);
        while (crane.wanted(now).contains(powder) || !crane.busy()) {
            crane.tick(now);
            crane.next(field, true, now++);
        }
        crane.order(Order.READY);
        salvo();
        run(now, true);
        assertTrue(crane.trays().isEmpty() && crane.held().isEmpty(), "in the trays: " + crane.trays() + ", in the grabs: " + crane.held());
        assertEquals(Set.of(powder), all(crane, now));
        assertEquals(1, crane.stored().size() + crane.deck().all().stream().filter(shell -> shell.x() == 35).count(), "it is in the store");
    }

    /** Also when a file with other guns comes, or the save is wrong: what lies in a tray fits the guns. */
    @Test
    void noOtherFilePutsPowderIntoATray() {
        for (int y = -8; y <= 8; y += 8) {
            crane.put("iron", 20, y, 3);
        }
        long now = run(0, true);
        CraneWork other = CraneWork.read(KINDS.get(2), crane.save(now));
        assertTrue(other.trays().isEmpty(), "these guns fire powder");
        assertEquals(all(crane, now), all(other, now));
    }

    /** At every tick, also where a grab sets its shell down on a deck that is full and it is left over: the save has what there is a moment later. */
    @Test
    void aSaveAtAnyTickHasEveryShell() {
        CraneKind wide = new CraneKind(new CraneShape(3, 8, 150, 15, 7, 26, -9, 27, 19, 23, 3, 2, 3, 3, .3, .25, .4, 12, 13), 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0), List.of(), new CraneKind.Store(35, 3, List.of(-8.0, 0.0, 8.0)));
        CraneField far = new CraneField(0, -28, 160, 28);
        for (int g = 0; g < 3; g++) {
            crane = new CraneWork(wide);
            for (int i = 0; i < 3; i++) {
                crane.stock("iron");
            }
            long now = 0;
            for (; crane.trays().size() < 3 || crane.busy(); now++) {
                crane.tick(now);
                crane.next(far, true, now);
            }
            crane.order(Order.CLEAR);
            crane.put("powder", 20, 8 * g - 8, 3);
            assertTrue(crane.next(far, true, now));
            while (!crane.wanted(now).isEmpty() || !crane.cut(now)) {
                now++;
            }
            assertEquals(1, crane.held().size());
            int laid = 0;
            for (double x = 45; laid < CraneShells.MOST; x += 5) {
                for (double y = -14; y <= 14 && laid < CraneShells.MOST; y += 2) {
                    laid += crane.put("iron", x, y, 3) > 0 ? 1 : 0;
                }
            }
            assertTrue(crane.next(far, true, now));
            Set<Integer> all = all(crane, now);
            assertEquals(CraneShells.MOST + 4, all.size());
            for (; crane.busy(); now++) {
                assertEquals(all, all(CraneWork.read(wide, crane.save(now)), now), "saved at " + now);
                crane.tick(now);
                assertEquals(all, all(crane, now));
            }
            assertEquals(all, all(CraneWork.read(wide, crane.save(now)), now));
            assertEquals(1, crane.left().size(), "the deck is full");
        }
    }

    /** The shell under the hatch covers the cradle beside it until it is lifted. */
    @Test
    void aShellIsNotInItsOwnWay() {
        store(0, Order.READY);
        crane = new CraneWork(new CraneKind(STORE.shape(), 2.5, 1, "iron", 8, 17, 11, STORE.trays(), List.of(new CraneKind.Spot(30, -15, 3)), new CraneKind.Store(35, 3, List.of(-15.0, 0.0, 15.0))));
        CraneField flat = new CraneField(0, -28, 60, 28);
        for (int i = 0; i < 4; i++) {
            crane.stock("iron");
        }
        for (int now = 0; now < 5000; now++) {
            crane.tick(now);
            crane.next(flat, true, now);
        }
        assertEquals(3, crane.trays().size());
        assertTrue(crane.deck().all().stream().anyMatch(shell -> shell.x() == 30), "the cradle is filled: " + crane.deck().all());
    }

    /** Stopped low beside the hatch, and the shell it came for is taken away: it rises before one comes up there from the store. */
    @Test
    void noShellComesUpIntoTheCrane() {
        crane = new CraneWork(new CraneKind(STORE.shape(), 2.5, 1, "iron", 8, 17, 11, STORE.trays(), List.of(), new CraneKind.Store(35, 3, List.of(-15.0, 0.0, 15.0))));
        for (int i = 0; i < 3; i++) {
            crane.stock("iron");
        }
        long now = run(0, true);
        crane.feed(0);       // now only the first grab has work, and only its own place under the hatch serves it
        int id = crane.put("iron", 31, -15, 3);
        assertTrue(crane.next(field, true, now));
        while (crane.at(now).grabs().getFirst().z() > 3.5) {
            crane.tick(++now);
        }
        crane.order(Order.STOP);
        crane.tick(now);
        crane.take(id);
        crane.stock("iron");
        crane.order(Order.READY);
        for (long end = now + 3000; now < end; now++) {
            crane.tick(now);
            crane.next(field, true, now);
            assertTrue(clear(crane, new double[60][56], now), "it touches something at " + crane.at(now));
        }
        assertEquals(3, crane.trays().size());
    }

    @Test
    void stopIsNotForgottenInASave() {
        for (int at = 0; at < 200; at++) {
            crane = new CraneWork(KIND);
            crane.put("iron", 30, 0, 3);
            crane.next(field, true, 0);
            crane.order(Order.STOP);
            crane = CraneWork.read(KIND, crane.save(at));
            Pose stands = crane.at(at);
            crane.tick(at);
            assertFalse(crane.next(field, true, at) || crane.busy());
            assertEquals(stands, crane.at(at + 1000));
        }
    }

    @Test
    void oneShellIsEnoughForTheOneEmptyTray() {
        for (int g = 0; g < 3; g++) {
            crane = new CraneWork(FLAT);
            crane.order(Order.CLEAR);
            for (int i = 0; i < 3; i++) {
                crane.stock("iron");
            }
            long now = run(0, true);
            crane.feed(g);
            int last = crane.stock("iron");
            run(now, true);
            assertEquals(last, crane.trays().get(g).id(), "tray " + g);
        }
    }

    @Test
    void whatLiesOverTheHatchIsStowedToo() {
        store(3, Order.CLEAR);
        long now = run(0, true);
        CompoundTag tag = crane.save(now);
        CompoundTag shell = new CompoundTag();
        shell.putInt("id", 77);
        shell.putString("kind", "iron");
        shell.putDouble("x", 40);
        shell.putDouble("y", 0);
        shell.putDouble("z", 3);
        tag.getList("shells", 10).add(shell);
        crane = CraneWork.read(STORE, tag);
        run(now, true);
        assertEquals(List.of(3, 0L, 1L), List.of(crane.trays().size(), onDeck(), below()));
    }

    @Test
    void whatOnlyAnOuterGrabReachesIsStowedToo() {
        store(3, Order.CLEAR);
        long now = run(0, true);
        for (int y = -15; y <= 15; y += 15) {
            crane.put("iron", 20, y, 3);
        }
        run(now, true);
        assertEquals(List.of(3, 0L, 3L), List.of(crane.trays().size(), onDeck(), below()));
    }

    /** Written by hand and from real trips: what the world says about trips counts for nothing. */
    @Test
    void aTripInASaveIsNoTrip() {
        crane.put("iron", 20, 0, 3);
        crane.next(field, true, 0);
        CompoundTag tag = crane.tell();
        assertTrue(CraneWork.hear(KIND, tag).busy());
        crane = CraneWork.read(KIND, tag);
        assertFalse(crane.busy() || crane.inTrays(0));
        assertEquals(Set.of(1), all(crane, 0));
    }

    @Test
    void placesThatNoShellFitsAreRefused() {
        for (CraneKind.Spot wrong : List.of(new CraneKind.Spot(8, 0, 3), new CraneKind.Spot(60, 0, 3), new CraneKind.Spot(20, 16, 3), new CraneKind.Spot(20, 1, 3), new CraneKind.Spot(30, 0, Double.NaN))) {
            List<CraneKind.Spot> two = List.of(new CraneKind.Spot(20, 0, 3), wrong);
            assertThrows(IllegalArgumentException.class, () -> new CraneKind(STORE.shape(), 2.5, 1, "iron", 8, 17, 11, STORE.trays(), two, null), wrong.toString());
        }
        for (CraneKind.Store wrong : List.of(new CraneKind.Store(38, -6, List.of(0.0)), new CraneKind.Store(38, -6, List.of(-15.0, 15.0)), new CraneKind.Store(38, -6, List.of(-8.0, 0.0, 8.0, 15.0)), new CraneKind.Store(38, -6, List.of(-8.0, -2.0, 8.0)),
            new CraneKind.Store(38, -6, List.of(8.0, 0.0, -8.0)), new CraneKind.Store(38, -10, List.of(-8.0, 0.0, 8.0)), new CraneKind.Store(10, -6, List.of(-8.0, 0.0, 8.0)), new CraneKind.Store(Double.NaN, -6, List.of(-8.0, 0.0, 8.0)))) {
            assertThrows(IllegalArgumentException.class, () -> new CraneKind(STORE.shape(), 2.5, 1, "iron", 8, 17, 11, STORE.trays(), List.of(), wrong), wrong.toString());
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
        assertTrue(crane.put("iron", 13.5, 0, 3) > 0);
        assertTrue(crane.put("iron", 8, 12, 3) > 0);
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
        crane.tick(1);
        assertTrue(crane.busy(), "turned while it stood, the lever breaks nothing off");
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
        for (int life = 1; life <= 48; life++) {
            live(new Random(life * 101L), List.of(KIND, STORE, HOME, BESIDE, NARROW, LID).get(life % 6), 5000, did);
        }
        assertTrue(did[0] > 60 && did[1] > 10 && did[2] > 5, "to the guns, onto a cradle and into the store came only " + Arrays.toString(did));
    }

    /** Under some cradles stand timbers that carry the shell, and some of these are too wide. */
    private static void timbers(Random chance, CraneKind kind, CraneField field, double[][] columns) {
        for (CraneKind.Spot spot : kind.cradles()) {
            for (int i = chance.nextInt(2) * chance.nextInt(7); i > 0; i--) {
                int x = (int) Math.floor(spot.x() - kind.shellLong()) + chance.nextInt((int) Math.ceil(2 * kind.shellLong()) + 1);
                int y = (int) Math.floor(spot.y() - kind.shellRound()) + chance.nextInt((int) Math.ceil(2 * kind.shellRound()) + chance.nextInt(2));
                field.set(x, y, columns[x][y + 28] = .5 * (1 + chance.nextInt((int) (2 * (spot.z() - kind.shellRound())))));
            }
        }
    }

    /** Whether this column lies wholly under a shell in the cradle right under this grab, and carries it: the feet reach in beside that. */
    private static boolean carries(CraneKind kind, double atX, double atY, int x, int y, double top) {
        return kind.cradles().stream().anyMatch(spot -> spot.x() == atX && spot.y() == atY && top <= spot.z() - kind.shellRound() + 1e-9
            && x >= spot.x() - kind.shellLong() - 1e-9 && x + 1 <= spot.x() + kind.shellLong() + 1e-9 && y >= spot.y() - kind.shellRound() - 1e-9 && y + 1 <= spot.y() + kind.shellRound() + 1e-9);
    }

    static void live(Random chance, CraneKind kind, int ticks, int[] did) {
        CraneField field = new CraneField(0, -28, 60, 28);
        double[][] columns = new double[60][56];
        hatch(field, columns);
        for (int i = Math.max(0, chance.nextInt(16) - 8); i > 0; i--) {
            int x = 12 + chance.nextInt(38), y = -17 + chance.nextInt(34);
            field.set(x, y, columns[x][y + 28] = 1 + chance.nextInt(8));
        }
        timbers(chance, kind, field, columns);
        CraneWork crane = new CraneWork(kind);
        Set<Integer> all = new TreeSet<>();
        long now = chance.nextInt(1000);
        for (int i = chance.nextInt(12); i > 0; i--) {
            int id = crane.stock("iron");
            assertTrue(id == 0 || all.add(id));
        }
        CraneWork told = CraneWork.hear(kind, crane.tell());
        boolean free = true;
        double hatch = 0;       // how far it is open: it only does what the crane says, and takes its time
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
                CraneKind.Spot by = kind.cradles().isEmpty() || chance.nextBoolean() ? null : kind.cradles().get(chance.nextInt(kind.cradles().size()));     // in a cradle or right beside it
                double x = by == null ? 8 + chance.nextInt(43) : by.x(), y = by == null ? -15 + chance.nextInt(31) : Math.clamp(by.y() + chance.nextInt(5) - 2, -15, 15);
                Pose at = crane.at(now);
                if (at.grabs().stream().noneMatch(grab -> Math.abs(x - at.x()) < 7 && Math.abs(y - grab.y()) < 5)) {
                    int id = columns[(int) x][(int) y + 28] > 2 ? 0 : crane.put(chance.nextInt(4) == 0 ? "powder" : "iron", x, y, chance.nextInt(3) == 0 ? 10 : 3);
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
                now += chance.nextInt(5000);
                stands(before, crane, now);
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
                change = true;
                hatch = crane.inHatch(now) ? 1 : hatch;                     // only now may it be open at once: the damage may have put a grab right into it
                if (!clear(crane, columns, now)) {                           // it stands parked where now something else is: nobody can help that
                    return;
                }
            }
            boolean idle = !crane.busy(), wants = crane.wants(), goes = crane.next(field, free, now);
            assertTrue(wants || !goes, "it does something and did not want to");
            assertFalse(idle && !goes && i % 5 == 0 && plain(crane, field, free, now), "a plain search finds something to do: " + crane.order() + " " + crane.seen(now) + " " + crane.stored());
            change |= goes;
            if (change) {
                told = CraneWork.hear(kind, crane.tell());
            }
            for (double tick : new double[] {now, now + chance.nextDouble()}) {
                assertEquals(crane.at(tick), told.at(tick));
                assertEquals(crane.seen(tick), told.seen(tick));
            }
            assertEquals(all, all(crane, now));
            assertTrue(kind.shape().holds(crane.at(now)), crane.at(now).toString());
            assertTrue(clear(crane, columns, now), "it touches something at " + crane.at(now));
            int opens = kind.store() == null ? 0 : kind.store().opens();
            if (opens > 0) {
                double way = (crane.opensHatch(now) ? 1.0 : -1.0) / opens;
                for (double part : new double[] {0, chance.nextDouble(), 1 - 1e-9}) {
                    double is = Math.clamp(hatch + part * way, 0, 1);
                    assertTrue(is > 1 - 1e-6 || !crane.inHatch(now + part), "a grab is in a hatch that is open to " + is + ": " + crane.at(now + part));
                }
                hatch = Math.clamp(hatch + way, 0, 1);
            }
        }
    }

    /** Whether any single shell could go where the lever wants it, by any grab, tried one after the other. */
    private static boolean plain(CraneWork crane, CraneField field, boolean free, long now) {
        CraneKind kind = crane.kind();
        CraneKind.Store store = kind.store();
        Pose at = crane.at(now);
        if (crane.order() == Order.STOP || !crane.left().isEmpty()) {
            return false;
        }
        CraneShells bare = new CraneShells(kind.shellLong(), kind.shellRound());      // the deck with an empty hatch
        List<Shell> below = new ArrayList<>(crane.stored());
        bare.given(crane.deck().all().stream().map(Shell::id).toList());
        for (Shell shell : crane.deck().all()) {
            if (store != null && shell.x() == store.x() && shell.z() == store.z() && store.places().contains(shell.y())) {
                below.add(shell);
            } else {
                assertTrue(bare.lay(shell));
            }
        }
        Shell iron = below.stream().filter(shell -> shell.kind().equals(kind.ammunition())).findFirst().orElse(null);
        for (int g = 0; g < kind.trays().size(); g++) {
            boolean empty = !crane.trays().containsKey(g);
            Shell held = crane.held().get(g);
            if (held != null && empty && held.kind().equals(kind.ammunition())) {
                if (at.x() == kind.x() && at.grabs().get(g).y() == kind.trays().get(g) && at.grabs().get(g).z() == kind.above()) {
                    return free;      // it waits until the way down is free
                }
            }
        }
        for (int g = 0; g < kind.trays().size(); g++) {
            Shell held = crane.held().get(g);
            boolean empty = !crane.trays().containsKey(g), fires = held != null && held.kind().equals(kind.ammunition());
            CranePlanner.Place tray = new CranePlanner.Place(kind.trays().get(g), kind.above(), false), hatch = store == null ? null : new CranePlanner.Place(store.places().get(g), store.z(), true);
            if (held != null) {
                if (empty && fires ? goes(bare, field, kind, at, g, null, kind.x(), tray) : store != null && goes(bare, field, kind, at, g, null, store.x(), hatch)) {
                    return true;
                }
                for (CraneKind.Spot spot : empty && fires ? List.<CraneKind.Spot>of() : kind.cradles()) {
                    if (goes(bare, field, kind, at, g, null, spot.x(), new CranePlanner.Place(spot.y(), spot.z(), true))) {
                        return true;
                    }
                }
                continue;
            }
            for (Shell shell : bare.all()) {
                if (empty && shell.kind().equals(kind.ammunition()) && goes(bare, field, kind, at, g, shell, kind.x(), tray) || crane.order() == Order.CLEAR && store != null && goes(bare, field, kind, at, g, shell, store.x(), hatch)) {
                    return true;
                }
            }
            if (iron != null) {
                CraneShells served = new CraneShells(kind.shellLong(), kind.shellRound());
                served.given(List.of(iron.id()));
                bare.all().forEach(shell -> served.given(List.of(shell.id())));
                bare.all().forEach(served::lay);
                Shell ready = new Shell(iron.id(), iron.kind(), store.x(), store.places().get(g), store.z());
                if (!served.lay(ready)) {
                    continue;
                }
                if (empty && goes(served, field, kind, at, g, ready, kind.x(), tray)) {
                    return true;
                }
                for (CraneKind.Spot spot : crane.order() == Order.READY ? kind.cradles() : List.<CraneKind.Spot>of()) {
                    if (goes(served, field, kind, at, g, ready, spot.x(), new CranePlanner.Place(spot.y(), spot.z(), true))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Whether one grab can bring one shell, or what it holds if that is null, to one place. */
    private static boolean goes(CraneShells shells, CraneField field, CraneKind kind, Pose from, int grab, Shell shell, double x, CranePlanner.Place to) {
        CraneDeck deck = new CraneDeck(kind.shape(), field, shells, kind.cradles());
        Set<Integer> gone = Set.of();
        if (shell != null) {
            CranePlanner.Found take = CranePlanner.take(deck, gone, from, Map.of(grab, shell.id()));
            if (take.stop() == null) {
                return false;
            }
            CraneTrip way = new CraneTrip(kind.shape(), from, List.of(take.stop()));
            from = way.at(way.length());
            gone = Set.of(shell.id());
        }
        CraneTrip.Stop stop = CranePlanner.go(deck, gone, from, x, Map.of(grab, to)).stop();
        return stop != null && new CraneTrip(kind.shape(), from, List.of(stop)).length() > 0;
    }

    /** Out of a save it stands where it was, and each grab is shut or open. */
    private static void stands(Pose before, CraneWork crane, long now) {
        Pose at = crane.at(now);
        assertEquals(before.x(), at.x());
        for (int g = 0; g < at.grabs().size(); g++) {
            assertEquals(before.grabs().get(g).y(), at.grabs().get(g).y());
            assertEquals(before.grabs().get(g).z(), at.grabs().get(g).z());
            assertEquals(crane.held().containsKey(g) ? 1 : 0, at.grabs().get(g).shut());
        }
    }

    /** Whether no grab touches what stands or lies there; and a shell hangs only in a grab that is shut. */
    private static final double[][] NOTHING = new double[60][56];

    static {
        Arrays.stream(NOTHING).forEach(row -> Arrays.fill(row, -1000));
    }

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
            CraneShape shape = kind.shape();
            double lies = CraneSearchTest.highest(NOTHING, others, kind.shellLong(), kind.shellRound(), at.x() - 3, at.x() + 3, grab.y() - shape.wideHalf(), grab.y() + shape.wideHalf());
            if (lies > grab.z() - 2 + 1e-6) {
                return false;
            }
            for (int x = 0; x < 60; x++) {
                for (int y = -28; y < 28; y++) {
                    if (columns[x][y + 28] > grab.z() - 2 + 1e-6 && x + 1 > at.x() - 3 + 1e-6 && x < at.x() + 3 - 1e-6 && y + 1 > grab.y() - shape.wideHalf() + 1e-6 && y < grab.y() + shape.wideHalf() - 1e-6
                        && !carries(kind, at.x(), grab.y(), x, y, columns[x][y + 28])) {
                        return false;
                    }
                }
            }
        }
        for (int side = -1; side <= 1; side += 2) {     // the legs
            double from = side > 0 ? kind.shape().legFrom() : -kind.shape().legTo(), to = side > 0 ? kind.shape().legTo() : -kind.shape().legFrom();
            if (CraneSearchTest.highest(columns, lying, kind.shellLong(), kind.shellRound(), at.x() - kind.shape().legLong(), at.x() + kind.shape().legLong(), from, to) > kind.shape().rail() + 1e-6) {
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
            Set<Integer> left = all(read, 9100);
            assertEquals(all, left);
            assertTrue(KIND.shape().holds(read.at(9100)));
            read.tick(9100);
            read.inTrays(9100);
            read.next(field, true, 9100);
            read = CraneWork.read(KIND, tag);
            if (!read.busy()) {
                assertFalse(all.contains(read.put("iron", 50, 15, 3)), "a number was given twice");
            }
        }
    }

    /** Three real trips in one: into the trays, for new shells, and into the same trays again, which nobody has emptied. */
    @Test
    void noTrayTakesASecondShell() {
        List<CompoundTag> trips = new ArrayList<>();
        for (int x = 20; x <= 30; x += 10) {
            for (int y = -8; y <= 8; y += 8) {
                crane.put("iron", x, y, 3);
            }
            if (x == 20) {
                run(0, false);
            }
        }
        for (int i = 0; i < 3; i++) {
            long now = 5000 * (i + 1);
            assertTrue(crane.next(field, true, now));
            trips.add(crane.tell());
            while (crane.busy()) {
                crane.tick(now++);
            }
            for (int g = 0; i == 0 && g < 3; g++) {
                crane.feed(g);
            }
        }
        CompoundTag all = trips.getFirst();
        for (CompoundTag more : trips.subList(1, 3)) {
            all.getList("stops", 10).addAll(more.getList("stops", 10));
        }
        all.put("takes", trips.get(1).getCompound("takes"));
        CraneWork read = CraneWork.hear(KIND, all);
        assertFalse(read.busy(), "there is no such trip");
        for (int now = 0; now < 5000; now++) {
            read.tick(now);
        }
        assertEquals(Set.of(1, 2, 3, 4, 5, 6), all(read, 5000));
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
