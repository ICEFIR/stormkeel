package dev.projectneutron.neutron.client.module;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class BakedLightTest {
    private final int[] there = new int[333];
    private final BakedLight light = new BakedLight(there.length);
    private long time = 1000;

    private int[] made() {
        return light.get(i -> there[i]);
    }

    private boolean tick() {
        return light.tick(time++, i -> there[i]);
    }

    private int untilItGoes() {
        for (int i = 1; i <= 100; i++) {
            if (tick()) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void whatChangesBeforeTheFirstLookIsFound() {
        Arrays.fill(there, 15);
        assertEquals(15, made()[0]);
        Arrays.fill(there, 0);
        assertEquals(1, untilItGoes());
        assertEquals(0, made()[0]);
    }

    @Test
    void aMeshMadeInAShortDarkIsNotKeptWhenTheLightIsBackBeforeTheNextLook() {
        Arrays.fill(there, 15);
        made();
        assertFalse(tick());
        Arrays.fill(there, 0);
        assertTrue(tick());
        made();   // made in the dark
        Arrays.fill(there, 15);   // and light again before anybody looked
        assertTrue(untilItGoes() > 0);
        assertEquals(15, made()[7]);
    }

    @Test
    void oneSinglePlaceIsFoundWithinARound() {
        for (int one = 0; one < there.length; one += 41) {
            made();
            time += BakedLight.APART;
            there[one]++;
            int took = untilItGoes();
            assertTrue(took > 0 && took <= BakedLight.ROUND, "place " + one + " after " + took);
            assertArrayEquals(there, made());
        }
    }

    @Test
    void lightThatChangesAllTheTimeMakesItGoSeldomButIsNotForgotten() {
        int gone = 0;
        for (int i = 0; i < 200; i++) {
            made();
            Arrays.fill(there, i);
            gone += tick() ? 1 : 0;
        }
        assertTrue(gone >= 200 / BakedLight.APART - 1 && gone <= 200 / BakedLight.APART + 1, "went " + gone + " times");
        made();
        untilItGoes();
        assertArrayEquals(there, made());
    }

    @Test
    void withoutPlacesOrWithoutAMeshNothingHappens() {
        assertFalse(tick());
        BakedLight none = new BakedLight(0);
        assertEquals(0, none.get(i -> 1).length);
        assertFalse(none.tick(5, i -> 1));
    }

    @Test
    void aClockThatIsSetBackDoesNotStopIt() {
        made();
        there[0] = 1;
        assertTrue(untilItGoes() > 0);
        made();
        Arrays.fill(there, 9);
        time = 0;
        assertEquals(1, untilItGoes());
    }
}
