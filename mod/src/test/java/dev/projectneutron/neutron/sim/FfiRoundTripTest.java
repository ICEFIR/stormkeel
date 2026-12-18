package dev.projectneutron.neutron.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * End-to-end Java <-> Rust JNI round-trip test proving zero-copy direct ByteBuffer stepping (D-002).
 */
class FfiRoundTripTest {
    @Test
    void stepsNativeRustWorldViaDirectByteBuffer() {
        try (NativeSimBridge bridge = new NativeSimBridge(4096, 4096)) {
            NativeSimBridge.StepSummary first = bridge.stepTick(1L, 0.05f, 0, 0);
            NativeSimBridge.StepSummary second = bridge.stepTick(2L, 0.05f, 0, 0);

            assertEquals(NativeSimBridge.ABI_VERSION, first.abiVersion());
            assertEquals(NativeSimBridge.STATUS_OK, first.statusCode());
            assertEquals(0, first.nanSanitizedCount());
            assertEquals(NativeSimBridge.STATUS_OK, second.statusCode());
            assertNotEquals(first.stateHash(), second.stateHash(), "advancing tick must advance state hash");
        }
    }
}
