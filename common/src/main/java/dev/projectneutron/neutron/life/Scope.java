package dev.projectneutron.neutron.life;

import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * The outer lifetimes. Each is open from when somebody first asks for it until it ends, and then a new one may begin. They end in one
 * place each, see {@link ServerLives} and {@code ClientLives}. A dimension or a ship has its own inside the server's.
 */
public enum Scope implements Supplier<Lifetime> {
    /** From start to exit. Only for what is there once, however many worlds are played. On a client it belongs to the render thread. */
    GAME("the game"),
    /** What was made of files that a resource pack may change. Ends with each reload, also in the middle of a world. */
    RESOURCES("loaded resources"),
    /**
     * One world as the player sees it. Another dimension is another world. It begins when the game shows that world: `LevelEvent.Load` comes earlier,
     * while the last one is still there, and what is kept then ends with the last one.
     */
    CLIENT_WORLD("the world on the client"),
    SERVER("the server");

    /** So many owners there may be, each with a limit of its own. */
    private static final int OWNERS = 4096;
    private final String called;
    private volatile @Nullable Lifetime open;
    private volatile @Nullable Thread owner;

    Scope(String called) {
        this.called = called;
    }

    /** From now on only this thread may ask for it. Said once the thread that also ends it is there. */
    public void belongsHere() {
        owner = Thread.currentThread();
    }

    /** That thread is about to end. The next one says so itself, and until then whoever asks first may. */
    void belongsToNobody() {
        owner = null;
    }

    /** @throws IllegalStateException on any other thread than its own, before anything is made for it */
    @Override
    public synchronized Lifetime get() {
        Thread only = owner;
        if (only != null && only != Thread.currentThread()) {
            throw new IllegalStateException(called + " belongs to the thread " + only.getName() + ", not to " + Thread.currentThread().getName());
        }
        if (open == null || open.isOver()) {
            open = new Lifetime(called, OWNERS, null);
        }
        return open;
    }

    /** Frees all that is in it. Whoever asks for it meanwhile gets the one that is ending, which takes nothing more. */
    public void end() {
        Lifetime ends = open;
        if (ends != null && !ends.isOver()) {
            ends.close(); // and as long as that takes, nothing that is freed can begin a new one by asking
        }
    }
}
