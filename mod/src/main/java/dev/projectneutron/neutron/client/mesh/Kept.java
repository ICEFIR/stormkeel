package dev.projectneutron.neutron.client.mesh;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * One finished mesh for each owner that stands still, and how it looked when the mesh was made. There is never more than one for an owner,
 * and each is closed exactly once: when the look is another, when its owner is gone, or when all go.
 */
public final class Kept<O, L, M extends AutoCloseable> {
    private record One<L, M>(L look, M mesh) {}

    private final Map<O, One<L, M>> all = new HashMap<>();

    /** The mesh for this look, made anew if the owner has none or looked otherwise. */
    public M of(O owner, L look, Supplier<M> make) {
        One<L, M> one = all.get(owner);
        if (one == null || !one.look.equals(look)) {
            drop(owner);
            one = new One<>(look, make.get());
            all.put(owner, one);
        }
        return one.mesh;
    }

    public void drop(O owner) {
        One<L, M> one = all.remove(owner);
        if (one != null) {
            close(one);
        }
    }

    public void dropIf(Predicate<O> gone) {
        all.entrySet().removeIf(e -> {
            boolean goes = gone.test(e.getKey());
            if (goes) {
                close(e.getValue());
            }
            return goes;
        });
    }

    int size() {
        return all.size();
    }

    private void close(One<L, M> one) {
        try {
            one.mesh.close();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
