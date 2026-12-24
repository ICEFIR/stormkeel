package dev.projectneutron.neutron.client.module;

import java.util.function.IntUnaryOperator;
import org.jetbrains.annotations.Nullable;

/**
 * The light at some places as a mesh was made with it. A few places are compared in each tick, so each of them within {@link #ROUND} ticks,
 * with what the mesh has and not with what was there at the last look: whatever has changed in between, and however little, is found.
 */
final class BakedLight {
    static final int ROUND = 20;
    /** Ticks at least between two times that it goes: a mesh is not made anew more often, however much changes. */
    static final int APART = 10;

    private final int places;
    private int @Nullable [] light;
    private int next;
    private boolean stale;
    private long since = Long.MIN_VALUE;

    BakedLight(int places) {
        this.places = places;
    }

    /** Taken at the first call after it went, and the same until it goes again. */
    int[] get(IntUnaryOperator now) {
        if (light == null) {
            light = new int[places];
            for (int i = 0; i < places; i++) {
                light[i] = now.applyAsInt(i);
            }
        }
        return light;
    }

    /** Whether it has gone in this tick, as it is no longer what is there. */
    boolean tick(long time, IntUnaryOperator now) {
        if (light == null) {
            return false;
        }
        for (int i = 0; i < Math.ceilDiv(places, ROUND) && !stale; i++) {
            stale = now.applyAsInt(next) != light[next];
            next = (next + 1) % places;
        }
        if (!stale || since <= time && time < since + APART) {
            return false;
        }
        light = null;
        stale = false;
        since = time;
        return true;
    }
}
