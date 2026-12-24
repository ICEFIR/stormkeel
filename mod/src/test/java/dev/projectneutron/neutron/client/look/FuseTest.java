package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FuseTest {
    @Test
    void aFaultInALaterFrameEndsItForGood() {
        Fuse fuse = new Fuse("Test shadows");
        int[] did = {0, 0};
        assertTrue(fuse.run(() -> did[0]++, () -> did[1]++));
        assertTrue(fuse.run(() -> did[0]++, () -> did[1]++));
        assertFalse(fuse.run(() -> {
            throw new IllegalStateException("the card has no room");
        }, () -> did[1]++));
        assertFalse(fuse.run(() -> did[0]++, () -> did[1]++), "stays off");
        assertTrue(fuse.isBlown());
        assertEquals(2, did[0]);
        assertEquals(1, did[1], "cleaned up once");
    }

    @Test
    void noMemoryAndAFaultInTheCleaningDoNotGetOut() {
        assertFalse(new Fuse("Test shadows").run(() -> {
            throw new OutOfMemoryError("test");
        }, () -> {
            throw new IllegalStateException("test");
        }));
    }
}
