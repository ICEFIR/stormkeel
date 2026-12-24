package dev.projectneutron.neutron.life;

import dev.projectneutron.neutron.Neutron;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Owns whatever has to be freed, and frees all of it when it ends: the last made first, and the rest also if one of them fails. Lifetimes
 * lie inside each other; the outer ones are those of {@link Scope}. Something that ends earlier than the others gets a lifetime of its
 * own with {@link #within}.
 *
 * <p>A check of the compiled classes lets nobody make a buffer, a thread, a native handle or the like except right inside {@link #keep}.
 */
public final class Lifetime implements AutoCloseable {
    /** In tests: remembers where each thing was made, and going over a limit is an error. In play neither. */
    static final boolean IS_TEST = Boolean.getBoolean("neutron.life.test");

    /** One thing with the way to free it, or a lifetime inside this one. */
    private record Kept(String what, @Nullable Lifetime inside, Runnable free, @Nullable Throwable made) {
        @Override
        public boolean equals(Object other) {
            return this == other;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(this);
        }
    }

    private final String name;
    private final int most;
    private final @Nullable Lifetime around;
    /** In the order of making. Guarded by {@code Lifetime.class}, as is {@link #closed}: server and client may both keep things of the game. */
    private final LinkedHashSet<Kept> all = new LinkedHashSet<>();
    private @Nullable Kept inAround;
    private boolean closed;
    private boolean warned;

    Lifetime(String name, int most, @Nullable Lifetime around) {
        this.name = name;
        this.most = most;
        this.around = around;
    }

    /**
     * A lifetime that ends with this one or before it.
     *
     * @param most so many things are ever in it at once. More is a fault of whoever keeps them: an error in tests, a line in the log in play
     */
    public Lifetime within(String name, int most) {
        Lifetime inner = new Lifetime(name, most, this);
        inner.inAround = put(new Kept(name, inner, inner::close, null));
        return inner;
    }

    /** @param free called once, on the thread that ends this lifetime. For things of the graphics card that is the render thread */
    public <T> T keep(T thing, Consumer<? super T> free) {
        put(new Kept(thing.getClass().getSimpleName(), null, () -> free.accept(thing), IS_TEST ? new Throwable("made here") : null));
        return thing;
    }

    /** The same for a name on the graphics card. */
    public int keep(int name, IntConsumer free) {
        put(new Kept("name " + name, null, () -> free.accept(name), IS_TEST ? new Throwable("made here") : null));
        return name;
    }

    private Kept put(Kept kept) {
        String fault;
        synchronized (Lifetime.class) {
            boolean isFull = all.size() >= most;
            fault = closed ? " has ended" : isFull && (IS_TEST || !warned) ? " holds more than " + most : null;
            warned |= isFull;
            if (!closed && !(isFull && IS_TEST)) {
                all.add(kept);
            }
        }
        if (fault != null) {
            IllegalStateException e = new IllegalStateException(this + fault + ": " + kept.what);
            if (closed || IS_TEST) {
                kept.free.run(); // or nobody would
                throw e;
            }
            Neutron.LOGGER.error("Something is not freed in time", e);
        }
        return kept;
    }

    public boolean isClosed() {
        synchronized (Lifetime.class) {
            return closed;
        }
    }

    /** Frees everything. Again it does nothing. @throws RuntimeException or an error, the first of those that freeing threw, after all are done */
    @Override
    public void close() {
        synchronized (Lifetime.class) {
            if (around != null) {
                around.all.remove(inAround);
            }
            closed = true;
        }
        Throwable first = null;
        for (Kept last = last(); last != null; last = last()) {
            try {
                last.free.run();
            } catch (RuntimeException | Error e) {
                if (first == null) {
                    first = e;
                } else if (first != e) {
                    first.addSuppressed(e);
                }
            }
        }
        if (first instanceof Error error) {
            throw error;
        } else if (first != null) {
            throw (RuntimeException) first;
        }
    }

    private @Nullable Kept last() {
        synchronized (Lifetime.class) {
            return all.isEmpty() ? null : all.removeLast();
        }
    }

    /** What is in it and in those inside it, each with where it was made if somebody asked for that. Lifetimes alone are nothing. */
    public List<String> left() {
        List<String> found = new ArrayList<>();
        synchronized (Lifetime.class) {
            for (Kept kept : all) {
                if (kept.inside != null) {
                    found.addAll(kept.inside.left());
                } else {
                    found.add(this + ": " + kept.what + madeAt(kept.made));
                }
            }
        }
        return found;
    }

    private static String madeAt(@Nullable Throwable made) {
        if (made == null) {
            return "";
        }
        for (StackTraceElement at : made.getStackTrace()) {
            if (!at.getClassName().startsWith(Lifetime.class.getPackageName() + ".") || at.getClassName().endsWith("Test")) {
                return ", made at " + at;
            }
        }
        return "";
    }

    @Override
    public String toString() {
        return around == null ? name : around + " > " + name;
    }
}
