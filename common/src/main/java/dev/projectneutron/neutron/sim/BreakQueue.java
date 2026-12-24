package dev.projectneutron.neutron.sim;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Blocks that rounds have broken and that still have to go, only so many in a tick and the oldest first. When the list is
 * full, new holes stay smaller; what is in it is never pushed out. It is called off if its block changes before its turn.
 *
 * @param <P> the place of a block; equal ones are the same one
 * @param <J> what is to be done there
 */
final class BreakQueue<P, J> {
    private record Entry<P, J>(P place, J job, boolean passed) {}

    /** Blocks that go together, the first of them first. */
    static final class Hole<P, J> {
        private final Deque<Entry<P, J>> blocks = new ArrayDeque<>();
        private final int perTick;

        private Hole(int perTick) {
            this.perTick = perTick;
        }
    }

    private final int cap;
    private final Deque<Hole<P, J>> holes = new ArrayDeque<>();
    private final Map<P, Entry<P, J>> waiting = new HashMap<>();
    /** With those that were called off and have not been cleared away yet. */
    private int size;

    /** @param cap a hole finds no more room when so many wait */
    BreakQueue(int cap) {
        this.cap = cap;
    }

    boolean isFull() {
        return size >= cap;
    }

    boolean isEmpty() {
        return size == 0;
    }

    int size() {
        return size;
    }

    /**
     * A block that a round went through. It always finds room, as the round is past it; so ask {@link #isFull} before a round
     * may go through more.
     */
    void addPassed(P place, J job) {
        if (!hasPassed(place)) {
            Hole<P, J> hole = new Hole<>(1);
            put(hole, new Entry<>(place, job, true)); // instead of one that waited there as part of a hole
        }
    }

    /** Whether a round went through this block already, though it still stands. */
    boolean hasPassed(P place) {
        Entry<P, J> entry = waiting.get(place);
        return entry != null && entry.passed;
    }

    /** @param perTick most of its blocks in one tick, so that one can see it grow */
    Hole<P, J> open(int perTick) {
        if (perTick < 1) {
            throw new IllegalArgumentException("A hole has to grow, not by " + perTick);
        }
        return new Hole<>(perTick);
    }

    /** One more block of a hole that was just opened. False if there is no room, or if that block waits already. */
    boolean add(Hole<P, J> hole, P place, J job) {
        if (isFull() || waiting.containsKey(place)) {
            return false;
        }
        put(hole, new Entry<>(place, job, false));
        return true;
    }

    private void put(Hole<P, J> hole, Entry<P, J> entry) {
        if (hole.blocks.isEmpty()) {
            holes.add(hole); // only now: one with nothing in it takes no room
        }
        waiting.put(entry.place, entry);
        hole.blocks.add(entry);
        size++;
    }

    /** Whether there is anything to call off, also while the last of it is being done. */
    boolean awaitsAny() {
        return !waiting.isEmpty();
    }

    /** How many are still to be done, without those that were called off. */
    int awaited() {
        return waiting.size();
    }

    /** Whether this is still to be done. */
    boolean awaits(P place, J job) {
        Entry<P, J> entry = waiting.get(place);
        return entry != null && entry.job == job;
    }

    /** The block there is another one now. */
    void callOff(P place) {
        waiting.remove(place);
    }

    void callOffAll(Predicate<P> places) {
        waiting.keySet().removeIf(places);
    }

    void clear() {
        holes.clear();
        waiting.clear();
        size = 0;
    }

    /**
     * Breaks blocks, but not more than so many. Each one that is looked at counts, whatever comes of it; only those called off
     * cost nothing.
     */
    void work(int most, Consumer<J> breaks) {
        int left = most;
        for (Iterator<Hole<P, J>> it = holes.iterator(); it.hasNext() && left > 0; ) {
            Hole<P, J> hole = it.next();
            int share = Math.min(hole.perTick, left);
            while (share > 0 && next(hole) instanceof Entry<P, J> entry) {
                share--;
                left--;
                breaks.accept(entry.job);
                waiting.remove(entry.place, entry);
            }
            if (hole.blocks.isEmpty()) {
                it.remove();
            }
        }
    }

    private @Nullable Entry<P, J> next(Hole<P, J> hole) {
        while (hole.blocks.poll() instanceof Entry<P, J> entry) {
            size--;
            if (waiting.get(entry.place) == entry) {
                return entry;
            }
        }
        return null;
    }
}
