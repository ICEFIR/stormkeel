package dev.projectneutron.neutron.life;

import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * The outer lifetimes. Each is open from when somebody first asks for it until it ends, and then a new one may begin. They end in one
 * place each, see {@link ServerLives} and {@code ClientLives}. A dimension or a ship has its own inside the server's.
 */
public enum Scope implements Supplier<Lifetime> {
    /** From start to exit. Only for what is there once, however many worlds are played. */
    GAME("the game"),
    /** What was made of files that a resource pack may change. Ends with each reload, also in the middle of a world. */
    RESOURCES("loaded resources"),
    /** One world as the player sees it. Another dimension is another world. */
    CLIENT_WORLD("the world on the client"),
    SERVER("the server");

    /** So many owners there may be, each with a limit of its own. */
    private static final int OWNERS = 4096;
    private final String called;
    private @Nullable Lifetime open;

    Scope(String called) {
        this.called = called;
    }

    @Override
    public synchronized Lifetime get() {
        if (open == null) {
            open = new Lifetime(called, OWNERS, null);
        }
        return open;
    }

    /** Frees all that is in it. */
    public void end() {
        Lifetime ends;
        synchronized (this) {
            ends = open;
            open = null;
        }
        if (ends != null) {
            ends.close();
        }
    }
}
