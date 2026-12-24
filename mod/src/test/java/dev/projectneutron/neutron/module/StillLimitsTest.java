package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class StillLimitsTest {
    @Test
    void asManyFacesAsAllowedFitAndNotOneMore() {
        assertTrue(StillLimits.fit(IntStream.empty()));
        assertTrue(StillLimits.fit(IntStream.of(StillLimits.FACES - 1, 1)));
        assertFalse(StillLimits.fit(IntStream.of(StillLimits.FACES, 1)));
        assertFalse(StillLimits.fit(IntStream.of(Integer.MAX_VALUE, Integer.MAX_VALUE, 2)), "the sum must not run over");
    }
}
