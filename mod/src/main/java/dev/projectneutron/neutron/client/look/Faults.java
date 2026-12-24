package dev.projectneutron.neutron.client.look;

import java.util.function.IntSupplier;

/**
 * The faults a graphics card has noted, and whose they are. It keeps them until somebody asks, whoever has made them, so there is
 * one place where those of others are thrown away: the start of a frame. After that nothing may be thrown away before the work
 * that could have made it has been asked about. Each question makes the processor wait, so not every frame asks.
 */
final class Faults {
    /** A card that is lost may report faults for ever. */
    private static final int MOST = 32;
    private final IntSupplier next;

    /** @param next takes one fault from the card, 0 if there is none */
    Faults(IntSupplier next) {
        this.next = next;
    }

    void clear() {
        for (int i = 0; i < MOST && next.getAsInt() != 0; i++) {
            // nobody has asked for it
        }
    }

    void check(String what) {
        int fault = next.getAsInt();
        if (fault != 0) {
            throw new IllegalStateException(what + ": OpenGL reports fault " + fault);
        }
    }

    /**
     * One frame in its order.
     *
     * @param base    the copy of the game's picture and what is made of it; if that fails, nothing after it is done
     * @param shadows sees to its own faults
     * @param last    draws over the game's picture
     */
    void frame(boolean asks, Runnable base, Runnable shadows, Runnable last) {
        if (asks) {
            clear();
        }
        base.run();
        if (asks) {
            check("the copy of the picture and its glow");
        }
        shadows.run();
        last.run();
    }

    /** Runs a part that has a fuse. What it has done wrong stays its own, and is not held against what comes after. */
    boolean apart(Fuse fuse, Runnable part, Runnable clean) {
        boolean done = fuse.run(part, clean);
        if (!done) {
            clear();
        }
        return done;
    }
}
