package dev.projectneutron.neutron.life;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** A list that never holds more than so many and is empty when its lifetime ends. The oldest is first. */
public final class LimitedList<T> {
    private final int most;
    private final Full<T> full;
    private final Consumer<? super T> gone;
    private final List<T> all = new ArrayList<>();

    /** @param gone told of each one that leaves it, however that comes about, so that it can end what belongs to it */
    public LimitedList(Lifetime life, int most, Full<T> full, Consumer<? super T> gone) {
        if (most < 1) {
            throw new IllegalArgumentException("a list for " + most);
        }
        this.most = most;
        this.full = full;
        this.gone = gone;
        life.keep(this, LimitedList::clear);
    }

    public LimitedList(Lifetime life, int most, Full<T> full) {
        this(life, most, full, one -> {});
    }

    /** Whether it is in it now. If not, {@code gone} was told of it at once. */
    public boolean add(T fresh) {
        if (all.size() >= most) {
            T goes = full.goes(view(), fresh);
            if (goes != fresh) {
                int at = 0;
                while (all.get(at) != goes) {
                    at++;
                }
                all.remove(at);
            }
            gone.accept(goes);
            if (goes == fresh) {
                return false;
            }
        }
        all.add(fresh);
        return true;
    }

    public void removeIf(Predicate<? super T> test) {
        all.removeIf(one -> {
            boolean goes = test.test(one);
            if (goes) {
                gone.accept(one);
            }
            return goes;
        });
    }

    /** To look at only. */
    public List<T> view() {
        return Collections.unmodifiableList(all);
    }

    public int size() {
        return all.size();
    }

    public void clear() {
        while (!all.isEmpty()) {
            gone.accept(all.removeFirst());
        }
    }
}
