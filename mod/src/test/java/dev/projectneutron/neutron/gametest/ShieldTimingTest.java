package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.gametest.ShieldGameTests.Timing;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Which times of the thousand explosions pass, D-062. */
class ShieldTimingTest {
    private static List<Timing> runs(Timing... special) {
        List<Timing> runs = new ArrayList<>(List.of(special));
        while (runs.size() < 15) {
            runs.add(new Timing(2_500, 90, runs.size() * 7));
        }
        return runs;
    }

    @Test
    void onlyASingleOutlierAtAPlaceOfItsOwnIsExcluded() {
        assertNull(ShieldGameTests.tooSlow(runs()));
        assertNull(ShieldGameTests.tooSlow(runs(new Timing(9_900, 90, 3))));
        assertNotNull(ShieldGameTests.tooSlow(runs(new Timing(10_100, 90, 3))), "slow all over is no outlier");
        assertNull(ShieldGameTests.tooSlow(runs(new Timing(11_436, 9_735, 512))));
        assertEquals(List.of(new Timing(11_436, 9_735, 512)), ShieldGameTests.excluded(runs(new Timing(11_436, 9_735, 512), new Timing(4_000, 1_500, 9))), "below the limit there is nothing to exclude");
        assertNotNull(ShieldGameTests.tooSlow(runs(new Timing(11_436, 9_735, 512), new Timing(12_000, 9_000, 512))), "twice at one place is our work");
        assertNotNull(ShieldGameTests.tooSlow(runs(new Timing(11_436, 9_735, 512), new Timing(4_000, 1_500, 512))), "also if the other run stayed below the limit");
        assertNull(ShieldGameTests.tooSlow(runs(new Timing(11_436, 9_735, 512), new Timing(12_000, 9_000, 513), new Timing(12_000, 9_000, 7))));
        assertNotNull(ShieldGameTests.tooSlow(runs(new Timing(11_000, 9_000, 1), new Timing(11_000, 9_000, 2), new Timing(11_000, 9_000, 3), new Timing(11_000, 9_000, 4))));
    }

    @Test
    void theMiddleHasNoExcuse() {
        Timing[] slow = new Timing[8];
        for (int i = 0; i < slow.length; i++) {
            slow[i] = new Timing(5_100, 3_000, i);
        }
        assertNotNull(ShieldGameTests.tooSlow(runs(slow)));
    }
}
