package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class LavaSoundTest {
    @Test
    void manyLoopsAreNoLouderThanTheLoudest() {
        assertEquals(0, LavaSound.share(List.of()));
        assertEquals(1, LavaSound.share(List.of(0.7)), 1e-9);
        for (List<Double> loud : List.of(List.of(0.8, 0.8, 0.8), List.of(0.9, 0.3, 0.1), List.of(0.4, 0.6, 0.6))) {   // the last: one fades out while two swell
            double share = LavaSound.share(loud);
            assertEquals(loud.stream().max(Double::compare).orElseThrow(), Math.sqrt(loud.stream().mapToDouble(one -> one * share * one * share).sum()), 1e-9);
        }
        assertTrue(LavaSound.share(List.of(1.0, 0.1)) > 0.99, "a far one takes next to nothing from the near one");
    }

    @Test
    void threeFieldsSoundAndKeepTheirPlace() {
        assertEquals(List.of(4, 2, 1), LavaSound.chosen(Map.of(1, 0.5, 2, 0.6, 3, 0.0, 4, 0.9, 5, 0.4), Set.of()));
        assertEquals(List.of(4, 2, 1), LavaSound.chosen(Map.of(1, 0.5, 2, 0.6, 4, 0.9, 5, 0.55), Set.of(1, 2, 4)), "one that is hardly louder has to wait");
        assertEquals(List.of(4, 5, 2), LavaSound.chosen(Map.of(1, 0.5, 2, 0.6, 4, 0.9, 5, 0.75), Set.of(1, 2, 4)));
    }
}
