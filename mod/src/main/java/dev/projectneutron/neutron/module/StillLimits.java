package dev.projectneutron.neutron.module;

import java.util.stream.IntStream;

/** How much still models may ask for. The exporter reads these very lines, so a ship that it writes is one that the game takes. */
public final class StillLimits {
    /** Models that one unseen block names. */
    public static final int MODELS = 1024;
    /** Faces that they have together, a shape counted as often as it stands there. */
    public static final int FACES = 65536;
    /** Blocks between a model's own origin and the unseen block that names it, along each axis. */
    public static final int FAR = 64;
    /** Bytes of one mesh file. */
    public static final int BYTES = 33554432;

    private StillLimits() {}

    /** Whether one unseen block may show models with so many faces each. */
    public static boolean fit(IntStream faces) {
        return faces.asLongStream().sum() <= FACES;
    }
}
