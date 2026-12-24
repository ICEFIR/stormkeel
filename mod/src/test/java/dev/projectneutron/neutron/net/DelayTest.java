package dev.projectneutron.neutron.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.net.Delay.Mean;
import org.junit.jupiter.api.Test;

class DelayTest {
    private static float[] known(int... answers) {
        float[] known = new float[answers.length];
        Mean mean = new Mean(0, 0);
        for (int i = 0; i < answers.length; i++) {
            mean = mean.and(answers[i]);
            known[i] = mean.ms();
        }
        return known;
    }

    @Test
    void oneAnswerIsEnoughToKnowIt() {
        for (int delay : new int[] {0, 1, 40, 100, 333, 2000}) {
            for (float known : known(delay, delay, delay, delay, delay, delay)) {
                assertEquals(delay, known, 1e-3);
            }
        }
    }

    @Test
    void theFirstOnesAreAPlainMeanAndThenAQuarterCounts() {
        float[] known = known(100, 200, 600, 700, 0);
        assertEquals(100, known[0], 1e-3);
        assertEquals(150, known[1], 1e-3);
        assertEquals(300, known[2], 1e-3);
        assertEquals(400, known[3], 1e-3);
        assertEquals(300, known[4], 1e-3);
    }

    @Test
    void oneSlowAnswerAtTheStartIsForgottenNoSlowerThanTheGameForgets() {
        float[] known = known(1000, 100, 100, 100, 100, 100);
        for (int i = 1; i < known.length; i++) {
            assertTrue(known[i] - 100 <= (known[i - 1] - 100) * 0.75f + 1e-3f, known[i - 1] + " then " + known[i]);
        }
    }
}
