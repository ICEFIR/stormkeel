package dev.projectneutron.neutron.client.module;

import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;
import org.jetbrains.annotations.Nullable;

/**
 * The light with which each part of one machine is drawn. A part whose light changes needs a new mesh, and a large machine has many: all at once
 * would hold up the picture. So in each tick only some parts take over their new light, one after the other round the machine.
 */
final class LightBrake {
    /** Faces whose meshes may be made anew for new light in one tick. One part always goes, however large. */
    static final int FACES = 2000;

    private final Object model;
    private final int[] light, faces;
    private final boolean[] there;
    private int next;
    private long last = Long.MIN_VALUE;

    /** @param faces how many each part has */
    private LightBrake(Object model, int[] faces) {
        this.model = model;
        this.faces = faces;
        this.light = new int[faces.length];
        this.there = new boolean[faces.length];
    }

    /**
     * The one that a machine has already, as long as it is drawn from the same model; after a reload that is another one, with other faces. If the
     * machine has more parts now, such as the shells of a crane, it grows and remembers all that it knew.
     */
    static LightBrake of(@Nullable LightBrake was, Object model, int parts, IntUnaryOperator faces) {
        if (was != null && was.model == model && was.faces.length >= parts) {
            return was;
        }
        int old = was != null && was.model == model ? was.faces.length : 0;
        LightBrake out = new LightBrake(model, IntStream.range(0, parts).map(i -> i < old ? was.faces[i] : faces.applyAsInt(i)).toArray());
        if (old > 0) {
            System.arraycopy(was.light, 0, out.light, 0, old);
            System.arraycopy(was.there, 0, out.there, 0, old);
            out.next = was.next;
            out.last = was.last;
        }
        return out;
    }

    /** How many it knows. */
    int parts() {
        return faces.length;
    }

    /**
     * Call for every picture. Afterwards `wanted` holds the light to draw with.
     *
     * @param wanted the light that is there at each part
     * @param drawn  which parts are drawn at all. One that was not before has no mesh to spare and takes its light at once.
     */
    void apply(int[] wanted, boolean[] drawn, long tick) {
        boolean more = tick != last;       // the clock of a client may be set back
        last = tick;
        int left = FACES, first = next;
        for (int k = 0; k < wanted.length; k++) {
            int i = (first + k) % wanted.length;
            if (!drawn[i]) {
                there[i] = false;
                continue;
            }
            if (!there[i]) {
                there[i] = true;
                light[i] = wanted[i];
            } else if (light[i] != wanted[i] && more) {
                if (left < faces[i] && left < FACES) {
                    more = false;          // it begins the next tick, so the small ones behind it cannot keep it waiting
                    next = i;
                } else {
                    light[i] = wanted[i];
                    left -= faces[i];
                    next = (i + 1) % wanted.length;
                }
            }
            wanted[i] = light[i];
        }
    }
}
