package dev.projectneutron.neutron.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class WorldClockTest {
    private static int hours(WorldClock clock, long ticks, int speedPercent) {
        int hours = 0;
        for (long tick = 0; tick < ticks; tick++) {
            if (clock.tick(speedPercent)) {
                hours++;
            }
        }
        return hours;
    }

    @Test
    void anHourPlayedIsAnHourOfTheWorld() {
        WorldClock clock = new WorldClock();
        assertEquals(0, hours(clock, 71_999, 100));
        assertEquals(1, hours(clock, 1, 100));
        assertEquals(24, hours(clock, 24 * 72_000, 100));
        assertEquals(0, clock.progress());
    }

    @Test
    void theSpeedIsExactAndZeroStandsStill() {
        assertEquals(1, hours(new WorldClock(), 144_000, 50));
        assertEquals(3, hours(new WorldClock(), 72_000, 300));
        assertEquals(37, hours(new WorldClock(), 100 * 72_000, 37), "nothing is rounded away");
        assertEquals(100, hours(new WorldClock(), 72_000, WorldClock.MAX_SPEED_PERCENT));
        WorldClock clock = new WorldClock();
        hours(clock, 500, 100);
        assertEquals(0, hours(clock, 1_000_000, 0));
        assertEquals(50_000, clock.progress(), "it goes on where it stood");
    }

    @Test
    void aChangedSpeedKeepsWhatWasPlayed() {
        WorldClock clock = new WorldClock();
        hours(clock, 36_000, 100);
        assertEquals(0, hours(clock, 17_999, 200));
        assertEquals(1, hours(clock, 1, 200));
    }

    @Test
    void onlyATimeWithinAnHourCanBeSet() {
        WorldClock clock = new WorldClock();
        clock.set(WorldClock.FULL_HOUR - 1);
        assertTrue(clock.tick(100));
        assertEquals(99, clock.progress());
        assertThrows(IllegalArgumentException.class, () -> clock.set(-1));
        assertThrows(IllegalArgumentException.class, () -> clock.set(WorldClock.FULL_HOUR));
    }
}
