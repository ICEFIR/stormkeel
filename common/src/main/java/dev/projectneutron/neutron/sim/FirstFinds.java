package dev.projectneutron.neutron.sim;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * What lies first on a way, from several searches along it, one after the other: one for the ground and one for each ship. Each
 * finds things in their order, but knows nothing of the others. Up to {@link #seenTo} nothing is left out, whichever comes first.
 */
final class FirstFinds<T> {
    private final int most;
    private final Comparator<T> inTime;
    private final ToDoubleFunction<T> share;
    private final List<T> all = new ArrayList<>();
    private double seenTo = 1.0;
    private int inThisSearch;

    /**
     * @param most  never more than so many
     * @param share after which share of the way something is met; the order must begin with it
     */
    FirstFinds(int most, Comparator<T> inTime, ToDoubleFunction<T> share) {
        this.most = most;
        this.inTime = inTime;
        this.share = share;
    }

    void clear() {
        all.clear();
        seenTo = 1.0;
        inThisSearch = 0;
    }

    /** By their time, after {@link #sort}. */
    List<T> all() {
        return all;
    }

    /** Up to which share of the way everything is known. */
    double seenTo() {
        return seenTo;
    }

    /** Nobody has looked beyond this, or nothing gets there. It never becomes more again. */
    void endAt(double share) {
        seenTo = Math.min(seenTo, share);
    }

    /** The next search along the same way. */
    void beginSearch() {
        sort();
        inThisSearch = 0;
    }

    /**
     * The next find of this search.
     *
     * @param passes whether anything behind it can still be met
     * @return whether to go on
     */
    boolean add(T find, boolean passes) {
        all.add(find);
        inThisSearch++;
        if (passes && inThisSearch < most) {
            return true;
        }
        endAt(share.applyAsDouble(find));
        return false;
    }

    /** Puts them in order and leaves out those that there is no room for. */
    void sort() {
        all.sort(inTime);
        if (all.size() > most) {
            all.subList(most, all.size()).clear();
            endAt(share.applyAsDouble(all.getLast()));
        }
        all.removeIf(find -> share.applyAsDouble(find) > seenTo);
    }
}
