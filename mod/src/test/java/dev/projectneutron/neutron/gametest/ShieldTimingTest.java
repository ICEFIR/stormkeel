package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.gametest.ShieldGameTests.Timing;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    /** Shares as they were measured on 2026-12-22, times so many as shields would work. */
    private static double quickShare(double work, double... shares) {
        return ShieldGameTests.quickShare(java.util.Arrays.stream(shares).mapToObj(share -> new Timing(Math.round(share * work * 1_400), Map.of(), 1_400_000)).toList());
    }

    /** With a load of 60 and of 35 on 24 threads. The limits must hold in both, and notice if shields worked twice as much. */
    @Test
    void theShareOfShieldsNoticesTwiceTheWorkHoweverBusyTheMachineIs() {
        double[][] reachingBehind = {
            {1.89, 1.91, 1.99, 2.03, 2.10, 2.11, 2.25, 2.27, 2.30, 2.46, 2.47, 2.93, 2.98, 3.13, 4.78},
            {1.69, 1.96, 1.98, 2.03, 2.05, 2.08, 2.09, 2.10, 2.12, 2.24, 2.40, 2.71, 2.77, 3.19, 5.09}
        };
        double[][] allAsk = {
            {1.02, 1.03, 1.06, 1.09, 1.37, 1.38, 1.41, 1.42, 1.44, 1.45, 1.46, 1.47, 1.55, 2.25, 2.48},
            {0.73, 0.79, 0.81, 0.83, 0.85, 0.89, 0.97, 0.99, 1.21, 1.66, 1.93, 1.97, 2.13, 2.44, 2.98}
        };
        for (int load = 0; load < 2; load++) {
            assertTrue(quickShare(1.0, reachingBehind[load]) * 1.4 < ShieldGameTests.SHARE_REACHING_BEHIND);
            assertTrue(quickShare(1.5, reachingBehind[load]) > ShieldGameTests.SHARE_REACHING_BEHIND, "half as much again is noticed already");
            assertTrue(quickShare(1.0, allAsk[load]) * 1.4 < ShieldGameTests.SHARE_ALL_ASK);
            assertTrue(quickShare(2.0, allAsk[load]) > ShieldGameTests.SHARE_ALL_ASK);
        }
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
