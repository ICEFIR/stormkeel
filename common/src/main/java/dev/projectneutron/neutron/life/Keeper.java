package dev.projectneutron.neutron.life;

import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * One thing for each world, each server or whatever ends with a lifetime: made when it is first asked for, freed and forgotten when that
 * ends, and made anew in the next one. So a static field may hold a keeper where it may not hold the thing itself.
 *
 * <p>If making it fails halfway, what was made already is freed.
 */
public final class Keeper<T> {
    private final Supplier<Lifetime> where;
    private final String name;
    private final int most;
    private final Function<Lifetime, T> make;
    private @Nullable Lifetime life;
    private @Nullable T kept;
    private boolean isMaking;
    private boolean failed;

    /** What is made in one go keeps no more than this. Whoever gets there makes things in a loop that does not end. */
    private static final int WHILE_MADE = 4096;
    private static final int AS_MADE = -1;

    /**
     * For something that keeps all it needs while it is made, so that nobody has to count. Afterwards there is never more in its lifetime than there
     * was then: something new finds a place only where something else has ended before.
     */
    public Keeper(Supplier<Lifetime> where, String name, Function<Lifetime, T> make) {
        this(where, name, AS_MADE, make);
    }

    /**
     * @param where the lifetime that is open now, mostly a {@link Scope}
     * @param most  so many things it keeps at once, also those that come later
     * @param make  gets everything that has to be freed from the lifetime it is given
     */
    public Keeper(Supplier<Lifetime> where, String name, int most, Function<Lifetime, T> make) {
        this.where = where;
        this.name = name;
        this.most = most;
        this.make = make;
    }

    public T get() {
        if (life != null && life.isClosed()) {
            throw new IllegalStateException(name + " is ending");
        }
        if (kept == null) {
            if (isMaking) {
                throw new IllegalStateException(name + " is asked for while it is made");
            }
            Lifetime fresh = where.get().within(name, most == AS_MADE ? WHILE_MADE : most + 1); // and the line below
            fresh.keep(this, Keeper::forget);
            isMaking = true;
            try {
                T made = make.apply(fresh);
                if (fresh.isClosed()) {
                    throw new IllegalStateException(name + " ended while it was made");
                }
                if (most == AS_MADE) {
                    fresh.full();
                }
                kept = made;
                life = fresh;
            } catch (RuntimeException | Error e) {
                closeAfter(e, fresh);
                throw e;
            } finally {
                isMaking = false;
            }
        }
        return kept;
    }

    /** What there is now. Null if nobody has asked for it since the last end. */
    public @Nullable T ifMade() {
        return life != null && life.isClosed() ? null : kept;
    }

    private void forget() {
        kept = null;
        life = null;
    }

    /** Ends it before its time. The next one who asks gets a new one. */
    public void end() {
        if (life != null) {
            life.close();
        }
    }

    /**
     * For what may not work on every computer, such as drawing of our own.
     *
     * @throws RuntimeException what went wrong, once: then everything is freed, and {@link #hasFailed} is true for good
     */
    public void use(Consumer<T> with) {
        try {
            with.accept(get());
        } catch (RuntimeException e) {
            failed = true;
            if (life != null) {
                closeAfter(e, life);
            }
            throw e;
        }
    }

    public boolean hasFailed() {
        return failed;
    }

    private static void closeAfter(Throwable first, Lifetime life) {
        try {
            life.close();
        } catch (RuntimeException | Error e) {
            first.addSuppressed(e);
        }
    }
}
