package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.Neutron;

/** A part the picture can do without: whatever goes wrong in it, at any time, it is off until the game starts anew, and the rest goes on. */
final class Fuse {
    private final String what;
    private boolean blown;

    Fuse(String what) {
        this.what = what;
    }

    boolean isBlown() {
        return blown;
    }

    /**
     * @param clean gives back what the part holds, once it has failed
     * @return whether the work was done
     */
    boolean run(Runnable work, Runnable clean) {
        if (blown) {
            return false;
        }
        try {
            work.run();
            return true;
        } catch (RuntimeException | OutOfMemoryError e) {
            blown = true;
            Neutron.LOGGER.warn("{} do not run on this graphics card and stay off", what, e);
            try {
                clean.run();
            } catch (RuntimeException again) {
                Neutron.LOGGER.warn("and could not be cleaned up", again);
            }
            return false;
        }
    }
}
