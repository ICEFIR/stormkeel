package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class LavaSoundTest {
    @Test
    void manyFieldsAreNoLouderThanTheLoudest() {
        assertEquals(0, LavaSound.share(List.of()));
        assertEquals(1, LavaSound.share(List.of(0.7)), 1e-9);
        for (List<Double> loud : List.of(List.of(0.8, 0.8, 0.8), List.of(0.9, 0.3, 0.1))) {
            double share = LavaSound.share(loud);
            assertEquals(loud.getFirst(), Math.sqrt(loud.stream().mapToDouble(one -> one * share * one * share).sum()), 1e-9);
        }
        assertTrue(LavaSound.share(List.of(1.0, 0.1)) > 0.99, "a far one takes next to nothing from the near one");
    }
}
