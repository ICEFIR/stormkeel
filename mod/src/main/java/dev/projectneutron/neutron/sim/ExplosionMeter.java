package dev.projectneutron.neutron.sim;

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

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
     * @param near   shields within reach that were looked at
     * @param asked  those of them that were asked, as they may stop something
     * @param calls  calls into Rust
     * @param blocks blocks of the explosions that were compared with shields
     */
    public record Work(int near, int asked, int calls, int blocks) {}

    private final LongSupplier clock;
    private final Map<Integer, Long> slow = new HashMap<>();
    private boolean on;
    private long shields;
    private int near;
    private int asked;
    private int calls;
    private int blocks;
    private int number;

    /** @param clock nanoseconds */
    ExplosionMeter(LongSupplier clock) {
        this.clock = clock;
    }

    Result measure(Runnable explosions) {
        on = true;
        long start = clock.getAsLong();
        try {
            explosions.run();
        } finally {
            on = false;
        }
        return new Result((clock.getAsLong() - start) / 1000L, shields / 1000L, new Work(near, asked, calls, blocks), Map.copyOf(slow));
    }

    long now() {
        return clock.getAsLong();
    }

    void count(int near, int asked, int calls, int blocks) {
        if (on) {
            this.near += near;
            this.asked += asked;
            this.calls += calls;
            this.blocks += blocks;
        }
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
