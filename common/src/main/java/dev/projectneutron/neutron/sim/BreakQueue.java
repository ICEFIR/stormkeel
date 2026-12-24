package dev.projectneutron.neutron.sim;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Blocks that rounds have broken and that still have to go, only so many in a tick. What stood in the way of a round comes
 * first. The holes around such ways take turns, so a small one never waits for a large one, and each grows in its own order.
 * Nothing is ever dropped: what does not fit goes in one of the next ticks.
 *
 * @param <T> a block; equal ones are the same one
 */
final class BreakQueue<T> {
    private record Hole<T>(Iterator<T> blocks, int perTick) {}

    private final Deque<T> inTheWay = new ArrayDeque<>();
    private final Set<T> awaited = new HashSet<>();
    private final Deque<Hole<T>> holes = new ArrayDeque<>();

    /** A block that a round went through. */
    void add(T block) {
        if (awaited.add(block)) {
            inTheWay.add(block);
        }
    }

    /** Whether a round went through this block already, though it still stands. */
    boolean awaits(T block) {
        return awaited.contains(block);
    }

    /**
     * Blocks around a way, in the order in which they go.
     *
     * @param perTick most of them in one tick, so that one can see the hole grow
     */
    void addHole(List<T> blocks, int perTick) {
        if (perTick < 1) {
            throw new IllegalArgumentException("A hole has to grow, not by " + perTick);
        }
        if (!blocks.isEmpty()) {
            holes.add(new Hole<>(blocks.iterator(), perTick));
        }
    }

    /** Whether everything is gone that had to go. */
    boolean isEmpty() {
        return inTheWay.isEmpty() && holes.isEmpty();
    }

    void clear() {
        inTheWay.clear();
        awaited.clear();
        holes.clear();
    }

    /**
     * Breaks blocks, but not more than so many.
     *
     * @param breaks breaks one. False if there was nothing to do, which costs nothing and does not count
     */
    void work(int most, Predicate<T> breaks) {
        int left = most;
        while (left > 0 && !inTheWay.isEmpty()) {
            T block = inTheWay.poll();
            awaited.remove(block);
            left -= breaks.test(block) ? 1 : 0;
        }
        for (int turns = holes.size(); left > 0 && turns > 0; turns--) {
            Hole<T> hole = holes.poll();
            // What is left is shared among those that have not had their turn, so each of them gets one.
            int share = Math.min(hole.perTick, Math.max(1, left / turns));
            while (share > 0 && hole.blocks.hasNext()) {
                if (breaks.test(hole.blocks.next())) {
                    share--;
                    left--;
                }
            }
            if (hole.blocks.hasNext()) {
                holes.add(hole); // behind the others, who may have had no turn
            }
        }
    }
}
