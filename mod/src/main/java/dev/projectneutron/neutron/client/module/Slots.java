package dev.projectneutron.neutron.client.module;

import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/** Places for things that come and go, such as the shells of a crane. Each keeps its own as long as it is there, so what is remembered of it never goes to another one. */
final class Slots {
    private final Map<Integer, Integer> of = new HashMap<>();
    private final BitSet taken = new BitSet();
    private int size;

    /** These are there now, by number: who is gone gives its place back, and who is new takes the first free one. */
    void keep(Collection<Integer> ids) {
        if (!of.isEmpty()) {
            of.keySet().retainAll(new HashSet<>(ids));
            taken.clear();
            of.values().forEach(taken::set);
        }
        for (int id : ids) {
            if (!of.containsKey(id)) {
                int free = taken.nextClearBit(0);
                taken.set(free);
                of.put(id, free);
                size = Math.max(size, free + 1);
            }
        }
    }

    int of(int id) {
        return of.get(id);
    }

    /** So many places there have ever been. It never shrinks. */
    int size() {
        return size;
    }
}
