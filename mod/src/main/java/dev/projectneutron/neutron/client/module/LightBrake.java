package dev.projectneutron.neutron.client.module;

/**
 * The light with which each part of one machine is drawn. A part whose light changes needs a new mesh, and a large machine has many: all at once
 * would hold up the picture. So in each tick only some parts take over their new light, one after the other round the machine.
 */
final class LightBrake {
    /** Faces whose meshes may be made anew for new light in one tick. One part always goes, however large. */
    static final int FACES = 2000;

    private final int[] light, faces;
    private final boolean[] there;
    private int next;
    private long last = Long.MIN_VALUE;

    /** @param faces how many each part has */
    LightBrake(int[] faces) {
        this.faces = faces;
        this.light = new int[faces.length];
        this.there = new boolean[faces.length];
    }

    boolean fits(int parts) {
        return parts == faces.length;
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
