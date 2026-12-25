package dev.projectneutron.neutron.sim;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How many blocks go in a tick, and which come first. */
class BreakQueueTest {
    private static final int CAP = 1000;

    private final BreakQueue<Integer, String> queue = new BreakQueue<>(CAP, CAP, job -> null);
    private final List<Integer> gone = new ArrayList<>();

    private List<Integer> tick(int most) {
        gone.clear();
        queue.work(most, most, job -> gone.add(Integer.parseInt(job)));
        return List.copyOf(gone);
    }

    private static List<Integer> numbers(int from, int count) {
        return IntStream.range(from, from + count).boxed().toList();
    }

    private void pass(int block) {
        queue.addPassed(block, "" + block);
    }

    /** How many of them found room. */
    private int hole(List<Integer> blocks, int perTick) {
        BreakQueue.Hole<Integer, String> hole = queue.open(perTick);
        return (int) blocks.stream().filter(block -> queue.add(hole, block, "" + block)).count();
    }

    @Test
    void theOldestGoFirstAndTheRestWaits() {
        hole(numbers(100, 5), 10);
        numbers(0, 7).forEach(this::pass);
        assertTrue(queue.hasPassed(6) && !queue.hasPassed(100));
        assertEquals(List.of(100, 101, 102, 103), tick(4));
        assertEquals(List.of(104, 0, 1, 2), tick(4));
        assertFalse(queue.hasPassed(2));
        assertTrue(queue.hasPassed(6), "it still stands");
        assertEquals(List.of(3, 4, 5, 6), tick(4));
        assertTrue(queue.isEmpty());
        assertEquals(List.of(), tick(4));
    }

    /** A ship that lost her share waits, others go before her, and the next tick goes on where she was. Here the hundreds are the ship, 0 the ground. */
    @Test
    void oneOwnerGetsOnlySoManyInATick() {
        BreakQueue<Integer, String> queue = ofShips(CAP);
        numbers(100, 5).forEach(block -> queue.addPassed(block, "" + block));
        numbers(200, 3).forEach(block -> queue.addPassed(block, "" + block));
        numbers(0, 4).forEach(block -> queue.addPassed(block, "" + block));
        queue.callOff(100);
        List<List<Integer>> ticks = new ArrayList<>();
        while (!queue.isEmpty()) {
            gone.clear();
            queue.work(6, 2, job -> gone.add(Integer.parseInt(job)));
            ticks.add(List.copyOf(gone));
        }
        assertEquals(List.of(List.of(101, 102, 200, 201, 0, 1), List.of(103, 104, 202, 2, 3)), ticks);
        assertFalse(queue.awaitsAny());
    }

    /** The hundreds are ships, what is below is the ground. */
    private static BreakQueue<Integer, String> ofShips(int capOfOne) {
        return new BreakQueue<>(CAP, capOfOne, job -> job.length() < 3 ? null : job.charAt(0));
    }

    /** All rounds of one tick are let through before the first of them is taken in: they go over the limit by that much, and nothing they went through is lost. */
    @Test
    void whatTheRoundsOfOneTickWentThroughIsTakenInBeyondTheLimit() {
        BreakQueue<Integer, String> queue = ofShips(5);
        List<Integer> all = new ArrayList<>();
        numbers(100, 5).forEach(block -> queue.addPassed(block, "" + block));
        queue.work(9, 1, job -> all.add(Integer.parseInt(job)));
        assertFalse(queue.isFull('1'), "four wait, so all of the next tick are let through");
        numbers(110, 7).forEach(block -> queue.addPassed(block, "" + block));
        assertEquals(11, queue.size());
        queue.work(9, 1, job -> all.add(Integer.parseInt(job)));
        assertTrue(queue.isFull('1') && !queue.isFull(null), "and those of the tick after it get stuck, but only on her");
        while (!queue.isEmpty()) {
            queue.work(9, 2, job -> all.add(Integer.parseInt(job)));
        }
        assertEquals(List.of(100, 101, 102, 103, 104, 110, 111, 112, 113, 114, 115, 116), all);
    }

    /** One ship under steady fire leaves room for the others and for the ground, and has room again as soon as hers have gone or were called off. */
    @Test
    void oneOwnerDoesNotFillTheList() {
        BreakQueue<Integer, String> queue = ofShips(3);
        numbers(100, 4).forEach(block -> queue.addPassed(block, "" + block));
        queue.work(9, 1, job -> { });
        assertTrue(queue.isFull('1') && !queue.isFull('2') && !queue.isFull(null));
        BreakQueue.Hole<Integer, String> hole = queue.open(9);
        assertFalse(queue.add(hole, 110, "110"), "no room for more of her");
        assertTrue(queue.add(hole, 210, "210") && queue.add(hole, 10, "10"));
        queue.callOff(101);
        queue.work(0, 1, job -> { });
        assertFalse(queue.isFull('1'), "one of three was called off");
        queue.work(9, 9, job -> { });
        assertTrue(queue.isEmpty());
        numbers(100, 4).forEach(block -> queue.addPassed(block, "" + block));
        queue.work(9, 1, job -> { });
        assertTrue(queue.isFull('1'));
        queue.clear();
        assertFalse(queue.isFull('1'));
    }

    /** Two shells through one block in the same tick break it once. After that it may stand and break again. */
    @Test
    void aBlockIsAwaitedOnce() {
        pass(1);
        pass(1);
        assertEquals(0, hole(List.of(1), 5));
        assertEquals(List.of(1), tick(5));
        pass(1);
        assertEquals(List.of(1), tick(5));
    }

    /** A round goes through a block that already waits as part of a hole: from then on others pass it too. */
    @Test
    void aRoundMayPassABlockOfAHole() {
        hole(numbers(0, 3), 5);
        pass(1);
        assertTrue(queue.hasPassed(1));
        assertEquals(List.of(0, 2, 1), tick(5));
        assertTrue(queue.isEmpty());
    }

    @Test
    void eachHoleGrowsByItsShareAndASmallOneDoesNotWaitForALargeOne() {
        hole(numbers(0, 500), 60);
        hole(numbers(5000, 10), 60);
        List<Integer> first = new ArrayList<>(numbers(0, 60));
        first.addAll(numbers(5000, 10));
        assertEquals(first, tick(500), "no more than its share, though there is room");
        assertEquals(numbers(60, 60), tick(500));
    }

    /** What was called off does not go, also not when the same place waits again, and costs nobody a turn. */
    @Test
    void whatIsCalledOffStays() {
        hole(numbers(0, 6), 10);
        queue.callOff(0);
        queue.callOff(3);
        assertFalse(queue.awaits(0, "0"));
        assertEquals(1, hole(List.of(3), 10));
        assertEquals(List.of(1, 2, 4, 5), tick(4));
        assertEquals(List.of(3), tick(4), "once, for the later hit");
        hole(numbers(0, 9), 10);
        queue.callOffAll(block -> block > 1);
        assertEquals(List.of(0, 1), tick(9));
        assertTrue(queue.isEmpty());
        // Somebody who is asked about it may change it just then.
        hole(List.of(7), 1);
        queue.work(1, 1, job -> {
            assertTrue(queue.awaitsAny() && queue.awaits(7, job), "also the last one, while it is being done");
            queue.callOff(7);
            assertFalse(queue.awaits(7, job));
        });
        assertTrue(queue.isEmpty());
    }

    /**
     * More comes in for a long time than can go. The list stays short, all that was taken in goes, the oldest first, and new
     * holes find less room and in the end none.
     */
    @Test
    void steadyFireNeitherFillsTheListNorHoldsUpWhatWaits() {
        int next = 0;
        List<Integer> taken = new ArrayList<>();
        List<Integer> all = new ArrayList<>();
        boolean refused = false;
        for (int tick = 0; tick < 500; tick++) {
            if (!queue.isFull(null)) {
                for (int i = 0; i < 41; i++) {
                    taken.add(next);
                    pass(next++);
                }
            }
            int fits = hole(numbers(next, 100), 100);
            refused |= fits < 100;
            taken.addAll(numbers(next, fits));
            next += 100;
            assertTrue(queue.size() < CAP + 41, "waiting: " + queue.size());
            List<Integer> now = tick(40);
            assertEquals(40, now.size());
            all.addAll(now);
        }
        assertTrue(refused);
        while (!queue.isEmpty()) {
            all.addAll(tick(40));
        }
        assertEquals(taken, all);
    }

    /** Each look counts, whatever comes of it, so a list of blocks that may not go costs no more than another. */
    @Test
    void aLookCountsAlsoIfNothingComesOfIt() {
        hole(numbers(0, 900), 900);
        int[] looks = new int[1];
        for (int tick = 1; tick <= 9; tick++) {
            queue.work(100, 100, job -> looks[0]++);
            assertEquals(100 * tick, looks[0]);
        }
        assertTrue(queue.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> queue.open(0));
        hole(numbers(0, 3), 1);
        queue.clear();
        assertTrue(queue.isEmpty() && tick(9).isEmpty());
    }
}
