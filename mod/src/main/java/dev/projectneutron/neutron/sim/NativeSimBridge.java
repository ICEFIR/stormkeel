package dev.projectneutron.neutron.sim;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Zero-copy batched direct-ByteBuffer bridge to the Rust `neutron-ffi` simulation engine (D-002, D-008).
 *
 * All byte offsets mirror `sim/neutron-sim/src/abi.rs` (`ABI_VERSION = 1`).
 */
public final class NativeSimBridge implements AutoCloseable {
    public static final int ABI_VERSION = 1;
    public static final int INPUT_HEADER_SIZE = 32;
    public static final int OUTPUT_HEADER_SIZE = 40;

    public static final int STATUS_OK = 0;
    public static final int STATUS_ABI_MISMATCH = 1;
    public static final int STATUS_BUFFER_TOO_SMALL = 2;
    public static final int STATUS_PANIC_RECOVERED = 3;
    public static final int STATUS_INVALID_WORLD = 4;

    private final ByteBuffer inputBuf;
    private final ByteBuffer outputBuf;
    private long worldHandle;

    public record StepSummary(
        int abiVersion,
        int statusCode,
        int stepMicros,
        int activeMissiles,
        int activeShields,
        int activeFluidVessels,
        int eventCount,
        int nanSanitizedCount,
        long stateHash
    ) {}

    public NativeSimBridge(int inputCapacityBytes, int outputCapacityBytes) {
        NativeSimLoader.ensureLoaded();
        int nativeAbi = nativeAbiVersion();
        if (nativeAbi != ABI_VERSION) {
            throw new IllegalStateException("Rust ABI mismatch: Java=" + ABI_VERSION + ", Rust=" + nativeAbi);
        }
        this.inputBuf = ByteBuffer.allocateDirect(Math.max(inputCapacityBytes, INPUT_HEADER_SIZE))
            .order(ByteOrder.LITTLE_ENDIAN);
        this.outputBuf = ByteBuffer.allocateDirect(Math.max(outputCapacityBytes, OUTPUT_HEADER_SIZE))
            .order(ByteOrder.LITTLE_ENDIAN);
        this.worldHandle = nativeCreateWorld();
        if (this.worldHandle == 0L) {
            throw new IllegalStateException("Failed to allocate native Rust simulation world");
        }
    }

    public StepSummary stepTick(long tick, float dtSeconds, int commandCount, int flags) {
        if (worldHandle == 0L) {
            throw new IllegalStateException("NativeSimBridge has already been closed");
        }
        inputBuf.clear();
        inputBuf.putInt(0, ABI_VERSION);
        inputBuf.putInt(4, 0);
        inputBuf.putLong(8, tick);
        inputBuf.putFloat(16, dtSeconds);
        inputBuf.putInt(20, commandCount);
        inputBuf.putInt(24, flags);
        inputBuf.putInt(28, 0);

        int status = nativeStepWorld(worldHandle, inputBuf, INPUT_HEADER_SIZE, outputBuf, outputBuf.capacity());
        return new StepSummary(
            outputBuf.getInt(0),
            status,
            outputBuf.getInt(8),
            outputBuf.getInt(12),
            outputBuf.getInt(16),
            outputBuf.getInt(20),
            outputBuf.getInt(24),
            outputBuf.getInt(28),
            outputBuf.getLong(32)
        );
    }

    @Override
    public void close() {
        long handle = this.worldHandle;
        if (handle != 0L) {
            this.worldHandle = 0L;
            nativeDestroyWorld(handle);
        }
    }

    public static native int nativeAbiVersion();

    private static native long nativeCreateWorld();

    private static native void nativeDestroyWorld(long worldHandle);

    private static native int nativeStepWorld(
        long worldHandle,
        ByteBuffer inputBuf,
        int inputLen,
        ByteBuffer outputBuf,
        int outputCap
    );
}
