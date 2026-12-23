package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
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

    /** Strokes at one border end all over its room, not in a line. */
    @Test
    void strokesEndAtManyPlaces() {
        for (int room : new int[] {8, 16}) {
            for (int column = -40; column < 40; column++) {
                Set<Integer> ends = new HashSet<>();
                for (int row = -64; row < 64; row += 2) {
                    int end = StillWaterModel.end(column, row, room);
                    assertTrue(end >= 0 && end < room);
                    ends.add(end);
                }
                assertTrue(ends.size() > room / 2, "border " + column + " has its ends only at " + ends);
            }
        }
    }
}
