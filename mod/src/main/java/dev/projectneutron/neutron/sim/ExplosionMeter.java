package dev.projectneutron.neutron.sim;

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/** Measures some explosions, and what shields take of that: with one clock, and nothing from before or after them. */
public final class ExplosionMeter {
    /** An explosion at which shields take longer than this is told by itself. Usual are a few microseconds. */
    private static final long SLOW_NANOS = 1_000_000L;

    /**
     * What the explosions took, in microseconds.
     *
     * @param all     everything, shields included
     * @param shields what shields took of it, also at explosions that had nothing to ask
     * @param asked   how many explosions asked a shield
     * @param slow    those at which shields took over a millisecond, by their number
     */
    public record Result(long all, long shields, int asked, Map<Integer, Long> slow) {}

    private final LongSupplier clock;
    private final Map<Integer, Long> slow = new HashMap<>();
    private boolean on;
    private long shields;
    private int asked;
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
        return new Result((clock.getAsLong() - start) / 1000L, shields / 1000L, asked, Map.copyOf(slow));
    }

    long now() {
        return clock.getAsLong();
    }

    /** Shields are done with one explosion. */
    void add(long begun, boolean asks) {
        if (!on) {
            return;
        }
        long took = clock.getAsLong() - begun;
        shields += took;
        if (asks) {
            asked++;
        }
        if (took > SLOW_NANOS) {
            slow.put(number, took / 1000L);
        }
        number++;
    }
}
