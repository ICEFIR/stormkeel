package dev.projectneutron.neutron.client.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class SectionSharesTest {
    private static final long HOME_A = 1, HOME_B = 2, SHARED = 7;

    private final SectionShares<String> shares = new SectionShares<>();
    private final Set<Long> filled = new HashSet<>(Set.of(HOME_A, HOME_B));
    /** What each section showed when it was last made. */
    private final Map<Long, List<SectionShares.Piece<String>>> shown = new HashMap<>();

    private void make(Set<Long> anew) {
        anew.forEach(section -> shown.put(section, filled.contains(section) ? shares.drawnBy(section) : List.of()));   // of a bare one nothing is drawn
    }

    private void set(String keeper, long home, Long... sections) {
        make(shares.set(keeper, home, Set.of(sections), section -> !filled.contains(section)));
    }

    private void look() {
        look(keeper -> true);
    }

    private void look(Predicate<String> stays) {
        make(shares.look(stays, section -> !filled.contains(section)));
    }

    private Map<SectionShares.Piece<String>, Long> times() {
        Map<SectionShares.Piece<String>, Long> times = new HashMap<>();
        shown.values().forEach(some -> some.forEach(piece -> times.merge(piece, 1L, Long::sum)));
        return times;
    }

    /** The other keeper notices first that the section has lost its last block. The first one's home has to take its faces over all the same. */
    @Test
    void twoHomesShareASectionThatLosesItsLastBlockBeforeTheNextLook() {
        filled.add(SHARED);
        set("a", HOME_A, SHARED);
        filled.remove(SHARED);
        set("b", HOME_B, SHARED);
        Map<SectionShares.Piece<String>, Long> once = Map.of(new SectionShares.Piece<>("a", SHARED), 1L, new SectionShares.Piece<>("b", SHARED), 1L);
        assertEquals(once, times());
        look();
        assertEquals(once, times());
        filled.add(SHARED);
        set("b", HOME_B, SHARED, HOME_B);
        assertEquals(1L, times().get(new SectionShares.Piece<>("a", SHARED)));
        assertEquals(List.of(), shown.get(HOME_A));
    }

    /** A player has come from another world, where a keeper had faces in a section of the same number. It goes at the next look, and just then that section is found bare. */
    @Test
    void aKeeperOfAWorldThatWasLeftGoesWhileItsSectionIsFoundBare() {
        filled.add(SHARED);
        set("old", HOME_A, SHARED);
        set("new", HOME_B, SHARED);
        filled.remove(SHARED);
        look(keeper -> !keeper.equals("old"));
        assertEquals(Map.of(new SectionShares.Piece<>("new", SHARED), 1L), times());
        assertEquals(List.of(new SectionShares.Piece<>("new", SHARED)), shown.get(HOME_B));
    }

    /** Keepers come, change and go, blocks too, in any order: after each look every piece is there exactly once. */
    @Test
    void everyPieceIsDrawnExactlyOnceWhateverHappens() {
        Random random = new Random(7);
        Map<String, Set<Long>> want = new HashMap<>();
        for (int step = 0; step < 20_000; step++) {
            String keeper = "k" + random.nextInt(8);
            long home = 100 + keeper.charAt(1) % 3;      // some keepers share one
            filled.add(home);
            switch (random.nextInt(4)) {
                case 0, 1 -> {
                    Set<Long> sections = new HashSet<>();
                    for (int i = random.nextInt(4); i >= 0; i--) {
                        sections.add(random.nextInt(5) == 0 ? home : (long) random.nextInt(12));
                    }
                    set(keeper, home, sections.toArray(Long[]::new));
                    want.put(keeper, sections);
                }
                case 2 -> {
                    make(shares.remove(keeper, section -> !filled.contains(section)));
                    want.remove(keeper);
                }
                default -> {
                    long section = random.nextInt(12);
                    if (!filled.remove(section)) {
                        filled.add(section);
                    }
                }
            }
            if (random.nextInt(3) == 0) {
                look();
                Map<SectionShares.Piece<String>, Long> once = new HashMap<>();
                want.forEach((k, sections) -> sections.forEach(section -> once.put(new SectionShares.Piece<>(k, section), 1L)));
                assertEquals(once, times(), "after step " + step);
            }
        }
        for (String keeper : new ArrayList<>(want.keySet())) {
            make(shares.remove(keeper, section -> !filled.contains(section)));
        }
        assertTrue(times().isEmpty() && shares.drawnBy(100).isEmpty());
    }
}
