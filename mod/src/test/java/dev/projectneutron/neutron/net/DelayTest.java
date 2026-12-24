package dev.projectneutron.neutron.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DelayTest {
    /** As the game reckons it. */
    private static int[] known(int... times) {
        int[] known = new int[times.length];
        int old = 0;
        for (int i = 0; i < times.length; i++) {
            old = known[i] = Delay.after(Math.min(i, Delay.GAMES), old, (old * 3 + times[i]) / 4);
        }
        return known;
    }

    @Test
    void oneTimeIsEnoughToKnowIt() {
        for (int delay : new int[] {0, 1, 40, 100, 333, 2000}) {
            for (int known : known(delay, delay, delay, delay, delay, delay)) {
                assertTrue(Math.abs(known - delay) <= 4, known + " for " + delay);   // whole numbers lose a little
            }
        }
    }

    @Test
    void oneSlowAnswerAtTheStartIsForgottenNoSlowerThanTheGameForgets() {
        int[] known = known(1000, 100, 100, 100, 100, 100);
        assertEquals(1000, known[0]);
        for (int i = 1; i < known.length; i++) {
            assertTrue(known[i] - 100 <= (known[i - 1] - 100) * 3 / 4 + 4, known[i - 1] + " then " + known[i]);
        }
    }

    @Test
    void afterThreeTimesItIsTheGamesOwnWay() {
        assertEquals(77, Delay.after(Delay.GAMES, 100, 77));
    }
}
