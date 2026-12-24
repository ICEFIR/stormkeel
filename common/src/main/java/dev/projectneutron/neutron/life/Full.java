package dev.projectneutron.neutron.life;

import java.util.Collection;
import java.util.function.ToDoubleFunction;

/**
 * What happens when a {@link LimitedList} or {@link LimitedMap} is full and one more comes: which one has to go. Whatever decides a fight is
 * decided on the server, and only by what is in the list and the order it came in, so it is the same for everybody and in every replay.
 */
@FunctionalInterface
public interface Full<T> {
    /** @param all in the order they came; @return one of these, or the fresh one */
    T goes(Collection<T> all, T fresh);

    /** The new one is not taken. */
    static <T> Full<T> refuseNew() {
        return (all, fresh) -> fresh;
    }

    static <T> Full<T> dropOldest() {
        return (all, fresh) -> all.iterator().next();
    }

    /** The one worth least goes. Of several worth the same the oldest goes. A new one that is worth no more than the least is not taken. */
    static <T> Full<T> dropWeakest(ToDoubleFunction<? super T> worth) {
        return (all, fresh) -> {
            T weakest = fresh;
            double least = worth.applyAsDouble(fresh);
            for (T one : all) {
                double its = worth.applyAsDouble(one);
                if (its < least) {
                    weakest = one;
                    least = its;
                }
            }
            return weakest;
        };
    }
}
