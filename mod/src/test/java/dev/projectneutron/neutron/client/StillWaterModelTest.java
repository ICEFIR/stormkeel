package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class StillWaterModelTest {
    /** Faint in the dark, never less in more light, and all of it in any room lit well enough to live in. */
    @Test
    void aPondFadesWhereNoLightFallsOnIt() {
        assertEquals(5, StillWaterModel.least(13, 0));
        for (int falls = 1; falls <= 15; falls++) {
            assertTrue(StillWaterModel.least(13, falls) >= StillWaterModel.least(13, falls - 1));
        }
        for (int falls = 8; falls <= 15; falls++) {
            assertEquals(13, StillWaterModel.least(13, falls));
        }
    }
}
