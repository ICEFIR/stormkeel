package dev.projectneutron.neutron.life;

import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/** A place for one thing that somebody else owns, such as the gun a player mans. It is empty again when the lifetime ends. */
public final class Held<T> {
    private final Supplier<Lifetime> where;
    private final String name;
    private @Nullable Lifetime life;
    private @Nullable T thing;

    /** @param where the lifetime that is open now, mostly a {@link Scope} */
    public Held(Supplier<Lifetime> where, String name) {
        this.where = where;
        this.name = name;
    }

    public void set(T next) {
        if (life == null) {
            Lifetime fresh = where.get().within(name, 1);
            fresh.keep(this, Held::forget);
            life = fresh;
        }
        thing = next;
    }

    public @Nullable T get() {
        return thing;
    }

    public void clear() {
        if (life != null) {
            life.close();
        }
    }

    private void forget() {
        thing = null;
        life = null;
    }
}
