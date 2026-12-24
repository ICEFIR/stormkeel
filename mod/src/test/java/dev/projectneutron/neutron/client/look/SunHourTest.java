package dev.projectneutron.neutron.client.look;

import net.minecraft.util.Mth;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class SunHourTest {
    private static final int STEPS = 2400;

    @Test
    void noonIsPlainDay() {
        SunHour noon = SunHour.of(0.0f);
        assertEquals(0.0f, noon.low(), 1e-4f);
        assertEquals(0.0f, noon.night(), 1e-4f);
        assertTrue(noon.glow() < 0.5f, "lamps are weak against the sun");
        assertStandsInTheSouth(noon);
    }

    @Test
    void duskIsEveningAndNotNight() {
        SunHour dusk = SunHour.of((float) Math.acos(0.11));
        assertTrue(dusk.low() > 0.95f);
        assertTrue(dusk.night() < 0.05f);
        assertTrue(dusk.glow() > 0.95f);
        assertTrue(dusk.way().x < 0.0f, "the sun goes down in the west");
    }

    @Test
    void midnightHasTheMoonAbove() {
        SunHour midnight = SunHour.of(Mth.PI);
        assertEquals(0.0f, midnight.low(), 1e-4f);
        assertEquals(1.0f, midnight.night(), 1e-4f);
        assertEquals(1.0f, midnight.glow(), 1e-4f);
        assertStandsInTheSouth(midnight);
    }

    private static void assertStandsInTheSouth(SunHour hour) {
        assertEquals(0.0f, hour.way().x, 1e-3f);
        assertEquals((float) Math.cos(Math.toRadians(30.0)), hour.way().y, 1e-3f);
        assertTrue(hour.way().z > 0.0f, "south is where z grows");
    }

    @Test
    void theTiltLeavesTheHorizonAlone() {
        SunHour set = SunHour.of(Mth.HALF_PI);
        assertEquals(-1.0f, set.way().x, 1e-3f);
        assertEquals(0.0f, set.way().z, 1e-3f);
    }

    @Test
    void nothingJumpsThroughTheDay() {
        SunHour before = SunHour.of(0.0f);
        for (int i = 1; i <= STEPS; i++) {
            SunHour now = SunHour.of(i * Mth.TWO_PI / STEPS);
            assertEquals(before.low(), now.low(), 0.03f, "low at step " + i);
            assertEquals(before.night(), now.night(), 0.03f, "night at step " + i);
            assertEquals(before.glow(), now.glow(), 0.03f, "glow at step " + i);
            if (now.way().dot(before.way()) < 0.0f) {
                assertEquals(0.5f, now.night(), 0.03f, "sun and moon may change places only while neither shines");
            }
            before = now;
        }
    }

    @Test
    void theLightComesFromAboveAtEveryHour() {
        for (int i = 0; i < STEPS; i++) {
            SunHour now = SunHour.of(i * Mth.TWO_PI / STEPS);
            assertEquals(1.0f, now.way().length(), 1e-3f);
            assertTrue(now.way().y >= 0.0f);
        }
    }

    @Test
    void everyCallGivesItsOwnDirection() {
        assertNotSame(SunHour.of(1.0f).way(), SunHour.of(1.0f).way(), "the caller turns it in place");
    }
}
