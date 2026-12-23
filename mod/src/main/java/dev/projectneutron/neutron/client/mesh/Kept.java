package dev.projectneutron.neutron.client.mesh;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * One finished mesh for each owner, and how it looked when the mesh was made. There is never more than one for an owner, and each is
 * closed exactly once: when the look is another, when it has not been asked for in a while, or when all go. Nobody has to say that an
 * owner is gone, as the game does not always say so either.
 */
final class Kept<O, L, M extends AutoCloseable> {
    private static final class One<L, M> {
        final L look;
        final M mesh;
        long asked;

        One(L look, M mesh) {
            this.look = look;
            this.mesh = mesh;
        }
    }

    private final Map<O, One<L, M>> all = new HashMap<>();
    private final int most;
    private long now;

    /** `most`: so many ticks may pass without anybody asking. */
    Kept(int most) {
        this.most = most;
    }

    /** The mesh for this look, made anew if the owner has none or looked otherwise. */
    M of(O owner, L look, Supplier<M> make) {
        One<L, M> one = all.get(owner);
        if (one == null || !one.look.equals(look)) {
            all.remove(owner);
            if (one != null) {
                close(one);
            }
            one = new One<>(look, make.get());
            all.put(owner, one);
        }
        one.asked = now;
        return one.mesh;
    }

    void tick() {
        now++;
        all.values().removeIf(one -> {
            boolean goes = now - one.asked > most;
            if (goes) {
                close(one);
            }
            return goes;
        });
    }

    void clear() {
        all.values().forEach(this::close);
        all.clear();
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
