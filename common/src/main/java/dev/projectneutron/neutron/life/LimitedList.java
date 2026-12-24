package dev.projectneutron.neutron.life;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** A list that never holds more than so many and is empty when its lifetime ends. After that it takes nothing more. Only the thread of its lifetime changes it. */
public final class LimitedList<T> {
    private final Lifetime life;
    private final int most;
    private final Full<T> full;
    private final Consumer<? super T> gone;
    private final List<T> all = new ArrayList<>();

    /** @param gone told once of each that leaves it, however that comes about, so that it can end what belongs to it. It is not in the list any more then */
    public LimitedList(Lifetime life, int most, Full<T> full, Consumer<? super T> gone) {
        if (most < 1) {
            throw new IllegalArgumentException("a list for " + most);
        }
        this.life = life;
        this.most = most;
        this.full = full;
        this.gone = gone;
        life.keep(this, LimitedList::clear);
    }

    public LimitedList(Lifetime life, int most, Full<T> full) {
        this(life, most, full, one -> {});
    }

    /** Whether it was taken. If not, {@code gone} was told of it at once. */
    public boolean add(T fresh) {
        if (!life.isHere()) {
            gone.accept(fresh); // by the thread that made it, as nobody else will know of it
            life.mustBeHere();
        }
        T goes = life.isClosed() ? fresh : all.size() >= most ? full.goes(view(), fresh, gone) : null;
        if (goes != fresh) {
            if (goes != null) {
                int at = 0;
                while (all.get(at) != goes) {
                    at++;
                }
                all.remove(at);
            }
            all.add(fresh);
        }
        if (goes != null) { // last of all, for whoever is told may add something itself
            gone.accept(goes);
        }
        return goes != fresh;
    }

    public void removeIf(Predicate<? super T> test) {
        life.mustBeHere();
        List<T> go = new ArrayList<>();
        all.removeIf(one -> test.test(one) && go.add(one)); // a list asks about all of them before it takes one out
        Lifetime.each(go, gone);
    }

    /** To look at only. */
    public List<T> view() {
        return Collections.unmodifiableList(all);
    }

    public int size() {
        return all.size();
    }

    /** The last one goes first. */
    public void clear() {
        life.mustBeHere();
        List<T> go = new ArrayList<>(all.reversed());
        all.clear();
        Lifetime.each(go, gone);
    }
}
