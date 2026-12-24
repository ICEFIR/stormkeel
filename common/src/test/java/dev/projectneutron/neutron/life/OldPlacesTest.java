package dev.projectneutron.neutron.life;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Everything that has to be freed belongs to a {@link Lifetime}. What is older than that rule is on a list, with the patch that will move it and
 * the reason why it is as it is. The list only gets shorter: whatever is new has to follow the rule.
 */
class OldPlacesTest {
    /**
     * So many are left, and a sum over their lines, so that none can be put in the place of another unseen. Whoever moves one lowers the number.
     * To raise it, or to change the sum while the number stays, a reviewer has to agree, and to say so in the record of the review.
     */
    private static final Map<String, String> LEFT = Map.of("common", "103 things, sum 898c6138", "mod", "109 things, sum 82bd0b88", "ships", "81 things, sum 3dea939f");
    /** The mod whose classes these are. The common ones are compiled into both. */
    private static final String HERE = System.getProperty("neutron.life.module", "mod");

    private static List<String> old(String part) throws IOException {
        List<String> places = new ArrayList<>();
        try (InputStream file = OldPlacesTest.class.getResourceAsStream("/old_places_" + part + ".txt")) {
            String patch = null;
            for (String line : new String(file.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.startsWith("[")) {
                    patch = line;
                    assertTrue(line.matches("\\[(stays|\\d+ [^\\]]+)\\] .{20,}"), part + " needs a patch and a reason: " + line);
                } else if (!line.isBlank()) {
                    assertTrue(patch != null && line.contains(" -> "), part + ": " + line);
                    places.add(line);
                }
            }
        }
        return places;
    }

    /** A line that ends with "x3" stands for three. */
    private static String counted(List<String> places) {
        int number = places.stream().mapToInt(place -> place.matches(".* x\\d+") ? Integer.parseInt(place.substring(place.lastIndexOf('x') + 1)) : 1).sum();
        return number + " things, sum " + Integer.toHexString(String.join("\n", new TreeSet<>(places)).hashCode());
    }

    @Test
    void whateverHasToBeFreedHasAnOwner() throws IOException {
        Set<String> known = new TreeSet<>(old("common"));
        known.addAll(old(HERE));
        Set<String> found = RawThings.in(List.of(Path.of(System.getProperty("neutron.life.classes"))));
        Set<String> fresh = new TreeSet<>(found);
        fresh.removeAll(known);
        Set<String> solved = new TreeSet<>(known);
        solved.removeAll(found);
        assertEquals(Set.of(), fresh, "\nThese have no owner. Get them from a Lifetime, a Keeper, a LimitedList or a LimitedMap (package life), or make a table that never changes. "
            + "If one only has a new name, change its line in old_places_*.txt. ");
        assertEquals(Set.of(), solved, "\nThese are not there any more. Take their lines out of old_places_*.txt and lower the number in the other test. ");
    }

    @Test
    void theListOnlyGetsShorter() throws IOException {
        for (String part : List.of("common", HERE)) {
            List<String> places = old(part);
            assertEquals(LEFT.get(part), counted(places), part + ": the number may only go down");
            assertEquals(places.size(), Set.copyOf(places).size(), part + " says something twice");
        }
    }
}
