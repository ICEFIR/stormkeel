package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;

class FaultsTest {
    private static final int FAULT = 1282;
    /** What the card has noted and nobody has asked for. */
    private final Deque<Integer> noted = new ArrayDeque<>();
    private final Faults faults = new Faults(() -> noted.isEmpty() ? 0 : noted.poll());
    private final List<String> done = new ArrayList<>();
    private final Fuse fuse = new Fuse("Test shadows");

    private Runnable step(String name, int... faults) {
        return () -> {
            done.add(name);
            for (int fault : faults) {
                noted.add(fault);
            }
        };
    }

    @Test
    void aFailedCopyNeverReachesTheGamesPicture() {
        // the shadows begin with a new ship, so they ask the card as well
        Runnable shadows = () -> faults.apart(fuse, () -> {
            done.add("shadows");
            faults.check("room for a ship's map");
        }, () -> {});
        assertThrows(IllegalStateException.class, () -> faults.frame(true, step("copy", FAULT), shadows, step("last")));
        assertEquals(List.of("copy"), done);
        noted.clear();
        faults.frame(true, step("copy"), shadows, step("last"));
        assertEquals(List.of("copy", "copy", "shadows", "last"), done, "and the shadows were not blamed for it");
    }

    @Test
    void faultsOfOthersBeforeTheFrameDoNotCount() {
        noted.addAll(List.of(FAULT, FAULT + 1));
        faults.frame(true, step("copy"), step("shadows"), step("last"));
        assertEquals(List.of("copy", "shadows", "last"), done);
    }

    @Test
    void aFailedShadowIsNotHeldAgainstTheRest() {
        faults.frame(true, step("copy"), () -> faults.apart(fuse, () -> {
            noted.addAll(List.of(FAULT, FAULT + 1, FAULT + 2));
            faults.check("a ship's map");
        }, step("clean")), () -> {
            faults.check("the first picture of this size");
            done.add("last");
        });
        assertEquals(List.of("copy", "clean", "last"), done);
    }

    @Test
    void aLostCardDoesNotHoldTheGame() {
        new Faults(() -> FAULT).clear();
        assertTrue(noted.isEmpty());
    }
}
