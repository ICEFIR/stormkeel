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
    private final BreakQueue<Integer> queue = new BreakQueue<>();
    private final List<Integer> gone = new ArrayList<>();

    private List<Integer> tick(int most) {
        gone.clear();
        queue.work(most, gone::add);
        return List.copyOf(gone);
    }

    private static List<Integer> numbers(int from, int count) {
        return IntStream.range(from, from + count).boxed().toList();
    }

    @Test
    void whatStoodInTheWayComesFirstAndTheRestWaits() {
        queue.addHole(numbers(100, 5), 10);
        numbers(0, 7).forEach(queue::add);
        assertTrue(queue.awaits(6));
        assertEquals(List.of(0, 1, 2, 3), tick(4));
        assertFalse(queue.awaits(3));
        assertTrue(queue.awaits(6), "it still stands");
        assertEquals(List.of(4, 5, 6, 100), tick(4));
        assertEquals(List.of(101, 102, 103, 104), tick(4));
        assertTrue(queue.isEmpty());
        assertEquals(List.of(), tick(4));
    }

    /** Two shells through one block in the same tick break it once. After that it may stand and break again. */
    @Test
    void aBlockIsAwaitedOnce() {
        queue.add(1);
        queue.add(1);
        assertEquals(List.of(1), tick(5));
        queue.add(1);
        assertEquals(List.of(1), tick(5));
    }

    @Test
    void aSmallHoleDoesNotWaitForALargeOneAndEachKeepsItsOrder() {
        queue.addHole(numbers(0, 1000), 60);
        queue.addHole(numbers(5000, 10), 60);
        assertEquals(60, tick(500).size() - 10, "no more than its share, though there is room");
        assertEquals(numbers(60, 60), tick(500));
        queue.addHole(numbers(7000, 100), 60);
        List<Integer> both = tick(40);
        assertEquals(40, both.size());
        assertEquals(20, both.stream().filter(b -> b >= 7000).count());
    }

    /** With more holes than blocks for a tick everyone has a turn all the same, one after the other. */
    @Test
    void manyHolesTakeTurns() {
        for (int hole = 0; hole < 10; hole++) {
            queue.addHole(numbers(hole * 100, 3), 5);
        }
        List<Integer> all = new ArrayList<>();
        int ticks = 0;
        for (; !queue.isEmpty(); ticks++) {
            List<Integer> now = tick(4);
            assertTrue(now.size() <= 4);
            all.addAll(now);
        }
        assertEquals(30, all.size());
        assertEquals(8, ticks);
        assertEquals(10, all.subList(0, 12).stream().map(b -> b / 100).distinct().count(), "all have begun: " + all);
    }

    /** What is gone already or may not break costs nothing, so it holds up nobody. */
    @Test
    void nothingToDoDoesNotCount() {
        numbers(0, 100).forEach(queue::add);
        queue.addHole(numbers(200, 100), 2);
        queue.work(3, block -> block % 50 == 0 && gone.add(block));
        assertEquals(List.of(0, 50, 200), gone);
        assertThrows(IllegalArgumentException.class, () -> queue.addHole(numbers(0, 1), 0));
        queue.clear();
        assertTrue(queue.isEmpty() && !queue.awaits(99));
    }
}
