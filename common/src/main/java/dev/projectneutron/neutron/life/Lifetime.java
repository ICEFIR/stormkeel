package dev.projectneutron.neutron.life;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Owns whatever has to be freed, and frees all of it when it ends: the last made first, and the rest also if one of them fails. Lifetimes
 * lie inside each other; the outer ones are those of {@link Scope}. Something that ends earlier than the others gets a lifetime of its
 * own with {@link #within}.
 *
 * <p>Each belongs to the thread that opened it, and nobody else may keep something in it or end it. So what was made on the render thread
 * is also freed there. What another thread brings is refused all the same, and freed when the lifetime ends.
 *
 * <p>A check of the compiled classes lets nobody make a buffer, a thread, a native handle or the like except right inside {@link #keep}.
 */
public final class Lifetime implements AutoCloseable {
    /** In tests: remembers where each thing was made. */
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
    private final Thread thread = Thread.currentThread();
    /** In the order of making. */
    private final LinkedHashSet<Kept> all = new LinkedHashSet<>();
    private @Nullable Kept inAround;
    /** What other threads brought. */
    private final Queue<Kept> strange = new ConcurrentLinkedQueue<>();
    private volatile boolean closed;
    private volatile boolean over;

    Lifetime(String name, int most, @Nullable Lifetime around) {
        this.name = name;
        this.most = most;
        this.around = around;
    }

    /**
     * A lifetime that ends with this one or before it.
     *
     * @param most so many things are ever in it at once. One more is refused, see {@link #keep}
     */
    public Lifetime within(String name, int most) {
        Lifetime inner = new Lifetime(name, most, this);
        inner.inAround = put(new Kept(name, inner, inner::close, null));
        return inner;
    }

    /**
     * @param free called once, when this lifetime ends
     * @throws IllegalStateException if it has ended or is full: then the thing is freed before that. Or if it belongs to another thread: then that one
     *                               frees it at the end
     */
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
        if (Thread.currentThread() != thread) {
            strange.add(kept);
            throw new IllegalStateException(this + belongs() + ": " + kept.what);
        }
        String fault = closed ? " has ended" : all.size() >= most ? " may not hold more than " + most : null;
        if (fault != null) {
            IllegalStateException refused = new IllegalStateException(this + fault + ": " + kept.what);
            try {
                kept.free.run(); // or nobody would
            } catch (RuntimeException | Error e) {
                refused.addSuppressed(e);
            }
            throw refused;
        }
        all.add(kept);
        return kept;
    }

    private String belongs() {
        return " belongs to the thread " + thread.getName() + ", not to " + Thread.currentThread().getName();
    }

    void mustBeHere() {
        if (Thread.currentThread() != thread) {
            throw new IllegalStateException(this + belongs());
        }
    }

    /** From the moment on when it begins to end. */
    public boolean isClosed() {
        return closed;
    }

    /** Whether everything is freed as well. */
    boolean isOver() {
        return over;
    }

    /**
     * Frees everything. Again, or while it is at it already, it does nothing.
     *
     * @throws RuntimeException or an error, the first of those that freeing threw, after all are done
     */
    @Override
    public void close() {
        mustBeHere();
        if (closed) {
            return;
        }
        closed = true;
        if (around != null) {
            around.all.remove(inAround);
        }
        List<Kept> ends = new ArrayList<>(all.reversed());
        ends.addAll(strange);
        try {
            each(ends, kept -> {
                all.remove(kept);
                kept.free.run();
            });
        } finally {
            over = true;
        }
    }

    /** Does it with each, also if it fails with some. @throws RuntimeException or an error, the first one with the others in it, after all are done */
    static <T> void each(Collection<T> all, Consumer<? super T> with) {
        Throwable first = null;
        for (T one : all) {
            try {
                with.accept(one);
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

    /** What is in it and in those inside it, each with where it was made if somebody asked for that. Lifetimes alone are nothing. */
    public List<String> left() {
        List<String> found = new ArrayList<>();
        for (Kept kept : all) {
            if (kept.inside != null) {
                found.addAll(kept.inside.left());
            } else {
                found.add(this + ": " + kept.what + madeAt(kept.made));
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
