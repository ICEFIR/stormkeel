package dev.projectneutron.neutron.sim;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** With a clock that only goes on when somebody works. */
class ExplosionMeterTest {
    private long nanos;
    private ExplosionMeter.Work done = new ExplosionMeter.Work(7, 7, 7, 7);
    private final ExplosionMeter meter = new ExplosionMeter(() -> nanos, () -> done);

    private void shields(long micros, int asked) {
        long begun = meter.now();
        nanos += micros * 1000L;
        done = new ExplosionMeter.Work(done.looks() + 4, done.asked() + asked, done.calls() + 1, done.blocks() + 1000);
        meter.add(begun);
    }

    @Test
    void onlyWhatHappensAtTheExplosionsCounts() {
        shields(12_000, 4);
        ExplosionMeter.Result result = meter.measure(() -> {
            shields(3, 0);
            nanos += 400_000L; // Minecraft
            shields(1_500, 2);
            nanos += 600_000L;
        });
        shields(12_000, 4);
        assertEquals(new ExplosionMeter.Result(2_503, 1_503, new ExplosionMeter.Work(8, 2, 2, 2000), Map.of(1, 1_500L)), result);
    }
}
