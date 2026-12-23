package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.gametest.ShieldGameTests.Timing;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Which times of the thousand explosions pass, D-062. */
class ShieldTimingTest {
    /** A run in which these explosions were slow, by their number. */
    private static Timing run(long micros, Map<Integer, Long> slow) {
        return new Timing(micros, slow, 400_000);
    }

    private static List<Timing> runs(Timing... special) {
        List<Timing> runs = new ArrayList<>(List.of(special));
        while (runs.size() < 15) {
            runs.add(run(2_500, Map.of()));
        }
        return runs;
    }

    private static void passes(Timing... special) {
        assertNull(ShieldGameTests.tooSlow(runs(special)));
    }

    private static void fails(String why, Timing... special) {
        assertNotNull(ShieldGameTests.tooSlow(runs(special)), why);
    }

    @Test
    void onlyOutliersAtPlacesOfTheirOwnExcludeARun() {
        passes();
        passes(run(9_900, Map.of()));
        fails("slow all over is no outlier", run(10_100, Map.of()));
        fails("nor is it one if the rest is too slow as well", run(13_000, Map.of(512, 1_500L)));
        Timing outlier = run(14_404, Map.of(947, 9_881L));
        passes(outlier);
        assertEquals(List.of(outlier), ShieldGameTests.excluded(runs(outlier, run(4_000, Map.of(9, 1_500L)))), "below the limit there is nothing to exclude");
        passes(run(14_000, Map.of(3, 5_000L, 700, 6_000L)));
        fails("twice at one place is our work", outlier, run(12_000, Map.of(947, 9_000L)));
        fails("also if the other run stayed below the limit", outlier, run(4_000, Map.of(947, 1_100L)));
        passes(outlier, run(12_000, Map.of(948, 9_000L)), run(12_000, Map.of(7, 9_000L)));
        fails("three are the most", outlier, run(12_000, Map.of(1, 9_000L)), run(12_000, Map.of(2, 9_000L)), run(12_000, Map.of(3, 9_000L)));
    }

    /** Explosion 500 is slow by our own work in several runs, and each time a bigger outlier elsewhere would hide it. */
    @Test
    void slowWorkOfOursCannotHideBehindABiggerOutlier() {
        fails("the same place in three runs", run(14_000, Map.of(500, 3_000L, 20, 9_000L)), run(13_000, Map.of(500, 3_000L, 801, 8_000L)), run(15_000, Map.of(500, 3_000L, 333, 9_500L)));
        fails("in two are enough", run(14_000, Map.of(500, 1_200L, 20, 9_000L)), run(13_000, Map.of(500, 1_100L, 801, 9_000L)));
    }

    /** Shields take 4.2 us for 1000 of Minecraft's. In a few runs Minecraft takes half as long again, and that hides nothing. */
    @Test
    void aSlowMinecraftInSomeRunsDoesNotHideSlowShields() {
        List<Timing> runs = new ArrayList<>();
        for (int run = 0; run < 15; run++) {
            runs.add(new Timing(4_200, Map.of(), run < 4 ? 1_500_000 : 1_000_000));
        }
        assertEquals(4.2, ShieldGameTests.middleShare(runs), 1.0e-9);
    }

    @Test
    void theMiddleHasNoExcuse() {
        Timing[] slow = new Timing[8];
        for (int i = 0; i < slow.length; i++) {
            slow[i] = run(5_100, Map.of(i, 3_000L));
        }
        fails("eight of fifteen", slow);
    }
}
