package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class LampLightTest {
    private static Vector3f ours(float strength) {
        return LampLight.lamp(new Vector3f(), strength);
    }

    /** Olive is where red leads green by less than green leads blue. */
    @Test
    void dimWhiteIsAmberAndNeverOlive() {
        for (int i = 1; i < 100; i++) {
            Vector3f light = ours(i / 100.0f);
            assertTrue(light.x > light.y && light.y > light.z, "warm at " + i);
            assertTrue(light.x - light.y > 1.4f * (light.y - light.z), "not towards green at " + i);
        }
    }

    /** Else the squares of the game's light stand red on a white wall. */
    @Test
    void theVeryLastLightHasHardlyAnyColour() {
        assertTrue(ours(0.018f).z > 0.9f * ours(0.018f).x);
        assertTrue(ours(0.18f).z < 0.65f * ours(0.18f).x); // but a cabin is warm
    }

    @Test
    void besideTheLampWhiteIsWhite() {
        for (float strength : new float[] {1.0f, 1.2f, 1.5f}) {
            assertEquals(0.0f, ours(strength).distance(strength, strength, strength), 1e-5f, "at " + strength);
        }
    }

    @Test
    void aRoomHasBrightMiddlesAndDarkCorners() {
        assertTrue(ours(0.4f).x > 1.3f * 0.4f);
        assertTrue(ours(0.05f).x < 1.25f * 0.05f);
    }

    @Test
    void moreLightIsNeverDarker() {
        Vector3f before = new Vector3f();
        float sky = 0.0f;
        for (int i = 0; i <= 150; i++) {
            Vector3f now = ours(i / 100.0f);
            float day = LampLight.daylight(i / 100.0f, 1.0f);
            assertTrue(now.x >= before.x && now.y >= before.y && now.z >= before.z && day >= sky, "at " + i);
            before = now;
            sky = day;
        }
    }

    @Test
    void onlyDimDaylightInARoomIsLifted() {
        assertEquals(0.3f, LampLight.daylight(0.3f, 0.0f));
        assertTrue(LampLight.daylight(0.3f, 1.0f) > 0.38f);
        assertEquals(0.0f, LampLight.daylight(0.0f, 1.0f));
        assertEquals(1.0f, LampLight.daylight(1.0f, 1.0f));
    }
}
