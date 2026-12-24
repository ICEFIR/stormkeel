package dev.projectneutron.neutron.client.effect;

import dev.projectneutron.neutron.Neutron;

/** Something to look at must never stop a game. After its first fault it is left out for good, with one line in the log. */
final class Guard {
    private final String what;
    private final Runnable end;
    private boolean isOff;

    /** @param end frees all it has */
    Guard(String what, Runnable end) {
        this.what = what;
        this.end = end;
    }

    boolean isOff() {
        return isOff;
    }

    void run(Runnable some) {
        if (isOff) {
            return;
        }
        try {
            some.run();
        } catch (RuntimeException e) {
            isOff = true;
            try {
                end.run();
            } catch (RuntimeException also) {
                if (also != e) { // or Java itself throws
                    e.addSuppressed(also);
                }
            }
            Neutron.LOGGER.warn("{} are switched off until the game is started again", what, e);
        }
    }
}
