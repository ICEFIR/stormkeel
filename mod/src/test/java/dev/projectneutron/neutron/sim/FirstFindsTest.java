package dev.projectneutron.neutron.sim;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a round meets first, whichever ship is searched first. */
class FirstFindsTest {
    private static final int MOST = 16;

    /** @param hard nothing gets past it */
    private record Thing(double share, int ship, boolean hard) {}

    private static final Comparator<Thing> IN_TIME = Comparator.comparingDouble(Thing::share).thenComparingInt(Thing::ship);

    /** As a round does it: each ship in its order, and no farther than anything can still count. */
    private static FirstFinds<Thing> search(List<List<Thing>> ships) {
        FirstFinds<Thing> finds = new FirstFinds<>(MOST, IN_TIME, Thing::share);
        for (List<Thing> ship : ships) {
            finds.beginSearch();
            for (Thing thing : ship) {
                if (thing.share > finds.seenTo() || !finds.add(thing, !thing.hard)) {
                    break;
                }
            }
        }
        finds.sort();
        return finds;
    }

    /** The reviewer's case: a crossing ship fills the list, and the second layer of a nearer one, which nothing breaks, must not be passed over. */
    @Test
    void aFullListHidesNoLayerOfANearerShip() {
        List<Thing> far = IntStream.range(0, 16).mapToObj(i -> new Thing(0.40 + 0.03 * i, 1, false)).toList();
        List<Thing> near = List.of(new Thing(0.05, 2, false), new Thing(0.20, 2, true));
        for (List<List<Thing>> order : List.of(List.of(far, near), List.of(near, far))) {
            FirstFinds<Thing> finds = search(order);
            assertEquals(near, finds.all(), "the round ends at the second layer");
            assertEquals(0.20, finds.seenTo());
        }
    }

    /** Against the plain way: put everything in one row and look at it from the front. */
    @Test
    void nothingIsLeftOutAndTheOrderOfShipsDoesNotMatter() {
        Random random = new Random(5);
        for (int run = 0; run < 3000; run++) {
            List<List<Thing>> ships = new ArrayList<>();
            for (int ship = 0; ship < 1 + random.nextInt(5); ship++) {
                int number = ship;
                double begin = random.nextDouble();
                ships.add(random.doubles(random.nextInt(30), begin, 1.0).sorted().mapToObj(share -> new Thing(share, number, random.nextInt(20) == 0)).toList());
            }
            List<Thing> row = ships.stream().flatMap(List::stream).sorted(IN_TIME).toList();
            FirstFinds<Thing> finds = search(ships);
            assertEquals(row.stream().filter(t -> t.share <= finds.seenTo()).toList(), finds.all(), "up to where it has looked it knows everything");
            int hard = IntStream.range(0, row.size()).filter(i -> row.get(i).hard).findFirst().orElse(row.size());
            assertTrue(finds.all().size() >= Math.min(MOST, Math.min(hard + 1, row.size())) || finds.all().size() == MOST, "and it looks as far as it can");
            Collections.shuffle(ships, random);
            FirstFinds<Thing> other = search(ships);
            assertEquals(finds.all(), other.all());
            assertEquals(finds.seenTo(), other.seenTo());
        }
    }
}
