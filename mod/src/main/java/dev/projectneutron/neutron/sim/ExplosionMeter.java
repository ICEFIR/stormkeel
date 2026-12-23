package dev.projectneutron.neutron.sim;

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Measures some explosions, and what shields take of that: with one clock, and nothing from before or after them. It also counts
 * what shields do. That is the same on every machine, however busy.
 */
public final class ExplosionMeter {
    /** An explosion at which shields take longer than this is told by itself. Usual are a few microseconds. */
    private static final long SLOW_NANOS = 1_000_000L;

    /**
     * What the explosions took, in microseconds.
     *
     * @param all     everything, shields included
     * @param shields what shields took of it, also at explosions that had nothing to ask
     * @param work    what shields did
     * @param slow    those at which shields took over a millisecond, by their number
     */
    public record Result(long all, long shields, Work work, Map<Integer, Long> slow) {}

    /**
     * Each is counted where it is done, so whatever does it twice is found, also if the outcome is the same.
     *
     * @param looks  looks at a shield to see whether it is within reach
     * @param asked  questions to Rust about one shield and one explosion
     * @param calls  calls into Rust
     * @param blocks looks at a block of an explosion to see whether it is behind a shield
     */
    public record Work(int looks, int asked, int calls, int blocks) {
        Work since(Work before) {
            return new Work(looks - before.looks, asked - before.asked, calls - before.calls, blocks - before.blocks);
        }
    }

    private final LongSupplier clock;
    private final Supplier<Work> done;
    private final Map<Integer, Long> slow = new HashMap<>();
    private boolean on;
    private long shields;
    private int number;

    /**
     * @param clock nanoseconds
     * @param done  all that shields have done so far
     */
    ExplosionMeter(LongSupplier clock, Supplier<Work> done) {
        this.clock = clock;
        this.done = done;
    }

    Result measure(Runnable explosions) {
        Work before = done.get();
        on = true;
        long start = clock.getAsLong();
        try {
            explosions.run();
        } finally {
            on = false;
        }
        return new Result((clock.getAsLong() - start) / 1000L, shields / 1000L, done.get().since(before), Map.copyOf(slow));
    }

    long now() {
        return clock.getAsLong();
    }

    /** Shields are done with one explosion. */
    void add(long begun) {
        if (!on) {
            return;
        }
        long took = clock.getAsLong() - begun;
        shields += took;
        if (took > SLOW_NANOS) {
            slow.put(number, took / 1000L);
        }
        number++;
    }
}
