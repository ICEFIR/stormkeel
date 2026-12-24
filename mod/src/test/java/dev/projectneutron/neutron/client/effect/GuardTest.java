package dev.projectneutron.neutron.client.effect;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class GuardTest {
    @Test
    void aFaultNeverReachesTheGameAndIsNotTriedAgain() {
        List<String> done = new ArrayList<>();
        Guard guard = new Guard("Things to look at", () -> {
            done.add("freed");
            throw new IllegalStateException("a test: freeing fails as well");
        });
        guard.run(() -> done.add("drawn"));
        assertFalse(guard.isOff());
        guard.run(() -> {
            throw new IllegalStateException("a test: a list is full");
        });
        guard.run(() -> done.add("drawn again"));
        assertTrue(guard.isOff());
        assertEquals(List.of("drawn", "freed"), done);
    }

    @Test
    void theSameFaultTwiceIsNoFaultOfTheGuard() {
        IllegalStateException same = new IllegalStateException("a test: always the same one");
        Runnable fails = () -> {
            throw same;
        };
        Guard guard = new Guard("Things to look at", fails);
        guard.run(fails);
        assertTrue(guard.isOff());
    }
}
