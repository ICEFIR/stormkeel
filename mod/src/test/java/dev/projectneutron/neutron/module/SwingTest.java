package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SwingTest {
    private static final double[][] WAYS = {{0, 1}, {1, 0}, {0.3, 1}, {0.7, 0}, {1.02, 0}, {0.5, 0.51}};

    @Test
    void beginsAndEndsWhereItShouldWithoutAJump() {
        for (double[] way : WAYS) {
            Swing swing = new Swing(way[0], way[1]);
            assertEquals(way[0], swing.at(0), 1e-12);
            assertEquals(way[1], swing.at(swing.ticks()), 1e-9);
            for (int t = 0; t < 10 * swing.ticks(); t++) {
                assertTrue(Math.abs(swing.at((t + 1) / 10.0) - swing.at(t / 10.0)) < 0.02, "a jump at tick " + t / 10.0);
            }
        }
    }

    /** What lies behind the blades is not looked at, so they must never go there. */
    @Test
    void shuttingBladesNeverLift() {
        for (double[] way : WAYS) {
            Swing swing = new Swing(way[0], way[1]);
            for (int t = 0; way[1] < way[0] && t <= 10 * swing.ticks(); t++) {
                assertTrue(swing.at(t / 10.0) <= way[0] && swing.at(t / 10.0) >= way[1] - 1e-9, "outside its way at tick " + t / 10.0);
            }
        }
    }
}
