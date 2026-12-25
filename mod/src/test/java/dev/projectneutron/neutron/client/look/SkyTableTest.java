package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.util.Mth;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class SkyTableTest {
    private static SkyTable at(double degrees, boolean isMorning) {
        return SkyTable.at((float) Math.sin(Math.toRadians(degrees)), isMorning);
    }

    @Test
    void aRowOfTheTableIsMetExactly() {
        SkyTable now = at(7, false);
        assertEquals(0.0f, now.towards().distance(0.949f, 0.694f, 0.396f), 1e-3f);
        assertEquals(0.0f, now.high().distance(0.3f, 0.36f, 0.6f), 1e-3f);
        assertEquals(1.0f, now.belt(), 1e-3f);
        assertEquals(Mth.sin(33 * Mth.DEG_TO_RAD), now.reaches(), 1e-3f);
    }

    /** Through a whole day and night, also where morning and evening take turns: noon and midnight. */
    @Test
    void nothingJumps() {
        SkyTable before = null;
        for (int i = 0; i <= 4800; i++) {
            Vector3f sun = SkyNow.sun(i * Mth.TWO_PI / 4800);
            SkyTable now = SkyTable.at(sun.y, sun.x > 0.0f);
            if (before != null) {
                float most = Math.max(now.high().distance(before.high()), Math.max(now.towards().distance(before.towards()), now.opposite().distance(before.opposite())));
                assertTrue(most < 0.012f && Math.abs(now.belt() - before.belt()) < 0.02f && Math.abs(now.reaches() - before.reaches()) < 0.01f, "at step " + i);
            }
            before = now;
        }
    }

    @Test
    void dawnIsPalerAndCoolerThanDusk() {
        for (int height : new int[] {-2, 2, 7}) {
            Vector3f dawn = at(height, true).towards(), dusk = at(height, false).towards();
            assertTrue(dawn.z > dusk.z + 0.2f, "at " + height);
        }
    }

    /** The light and the sky have to agree on where the sun stands. */
    @Test
    void theSunIsWhereItsLightComesFrom() {
        for (int i = 0; i < 48; i++) {
            float angle = i * Mth.TWO_PI / 48;
            Vector3f way = SunHour.of(angle).way();
            assertEquals(0.0f, SkyNow.sun(angle).distance(Mth.cos(angle) >= 0.0f ? way : way.negate()), 2e-3f, "at step " + i);
        }
    }
}
