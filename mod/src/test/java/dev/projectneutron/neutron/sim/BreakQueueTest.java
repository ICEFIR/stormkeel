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

    private final BreakQueue<Integer, String> queue = new BreakQueue<>(CAP);
    private final List<Integer> gone = new ArrayList<>();

    private List<Integer> tick(int most) {
        gone.clear();
        queue.work(most, job -> gone.add(Integer.parseInt(job)));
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
        queue.work(1, job -> {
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
            if (!queue.isFull()) {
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
            queue.work(100, job -> looks[0]++);
            assertEquals(100 * tick, looks[0]);
        }
        assertTrue(queue.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> queue.open(0));
        hole(numbers(0, 3), 1);
        queue.clear();
        assertTrue(queue.isEmpty() && tick(9).isEmpty());
    }
}
