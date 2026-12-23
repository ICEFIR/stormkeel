package dev.projectneutron.neutron.sim;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** With a clock that only goes on when somebody works. */
class ExplosionMeterTest {
    private long nanos;
    private final ExplosionMeter meter = new ExplosionMeter(() -> nanos);

    private void shields(long micros, boolean ask) {
        long begun = meter.now();
        nanos += micros * 1000L;
        meter.add(begun, ask);
    }

    @Test
    void onlyWhatHappensAtTheExplosionsCounts() {
        shields(12_000, true);
        ExplosionMeter.Result result = meter.measure(() -> {
            shields(3, false);
            nanos += 400_000L; // Minecraft
            shields(1_500, true);
            nanos += 600_000L;
        });
        shields(12_000, true);
        assertEquals(new ExplosionMeter.Result(2_503, 1_503, 1, Map.of(1, 1_500L)), result);
    }
}
