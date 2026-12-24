package dev.projectneutron.neutron.client.module;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;
import java.util.function.Predicate;

/**
 * Which chunk section draws which piece. A keeper lies in one section, its home, which has a block, and its pieces lie in some sections.
 * One with a block draws the pieces in it itself; those in a bare one are drawn by the homes of their keepers. Every change names the
 * sections that have to be made anew for it, so that no piece is missing or drawn twice.
 */
final class SectionShares<K> {
    private record Lie(long home, Set<Long> sections) {}

    /** What a section draws: the piece of this keeper that lies in that section. */
    record Piece<K>(K keeper, long section) {}

    private final Map<K, Lie> all = new HashMap<>();
    private final Map<Long, Set<K>> in = new HashMap<>(), homes = new HashMap<>();
    private final Set<Long> bare = new HashSet<>();

    /** A keeper has come or changed. */
    Set<Long> set(K keeper, long home, Set<Long> sections, LongPredicate isBare) {
        Set<Long> anew = remove(keeper, isBare);
        all.put(keeper, new Lie(home, Set.copyOf(sections)));
        homes.computeIfAbsent(home, k -> new HashSet<>()).add(keeper);
        anew.add(home);
        for (long section : sections) {
            in.computeIfAbsent(section, k -> new HashSet<>()).add(keeper);
            anew.add(section);
        }
        sections.forEach(section -> look(section, isBare, anew));
        return anew;
    }

    Set<Long> remove(K keeper, LongPredicate isBare) {
        Set<Long> anew = new HashSet<>();
        Lie was = all.remove(keeper);
        if (was != null) {
            anew.add(was.home);
            anew.addAll(was.sections);
            leave(homes, was.home, keeper);
            for (long section : was.sections) {
                leave(in, section, keeper);
                if (in.containsKey(section)) {
                    look(section, isBare, anew);   // it is made anew as it is now, and that may be otherwise than when it was last looked at
                } else {
                    bare.remove(section);
                }
            }
        }
        return anew;
    }

    private static <K> void leave(Map<Long, Set<K>> map, long section, K keeper) {
        map.computeIfPresent(section, (k, some) -> some.remove(keeper) && some.isEmpty() ? null : some);
    }

    /** Lets go of the keepers that do not stay, and looks at every section again: one may have got its first block, or lost its last. */
    Set<Long> look(Predicate<K> stays, LongPredicate isBare) {
        Set<Long> anew = new HashSet<>();
        for (K keeper : List.copyOf(all.keySet())) {
            if (!stays.test(keeper)) {
                anew.addAll(remove(keeper, isBare));
            }
        }
        in.keySet().forEach(section -> look(section, isBare, anew));
        return anew;
    }

    /** The one way in which a section becomes bare or not: all homes that draw for it, or did, are made anew with it. */
    private void look(long section, LongPredicate isBare, Set<Long> anew) {
        if (isBare.test(section) ? bare.add(section) : bare.remove(section)) {
            anew.add(section);
            in.get(section).forEach(keeper -> anew.add(all.get(keeper).home));
        }
    }

    List<Piece<K>> drawnBy(long section) {
        List<Piece<K>> out = new ArrayList<>();
        if (!bare.contains(section)) {
            in.getOrDefault(section, Set.of()).forEach(keeper -> out.add(new Piece<>(keeper, section)));
        }
        for (K keeper : homes.getOrDefault(section, Set.of())) {
            all.get(keeper).sections.stream().filter(bare::contains).forEach(other -> out.add(new Piece<>(keeper, other)));
        }
        return out;
    }

    void clear() {
        all.clear();
        in.clear();
        homes.clear();
        bare.clear();
    }
}
