package dev.projectneutron.neutron.sim;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shields are asked about by the server that runs. The system itself stays for the next one, so nothing in it may hold on to the last. */
class ShieldListsTest {
    private final ShieldSystem shields = new ShieldSystem(null);

    /** All lists, sets and maps it has, also those that somebody adds one day. */
    private static Map<String, Object> lists(ShieldSystem shields) throws IllegalAccessException {
        Map<String, Object> all = new java.util.TreeMap<>();
        for (Field field : ShieldSystem.class.getDeclaredFields()) {
            field.setAccessible(true);
            if (!Modifier.isStatic(field.getModifiers()) && (field.get(shields) instanceof Collection<?> || field.get(shields) instanceof Map<?, ?>)) {
                all.put(field.getName(), field.get(shields));
            }
        }
        return all;
    }

    /** Those of a whole simulation. */
    static ShieldSystem of(NeutronSimManager manager) throws ReflectiveOperationException {
        Field field = NeutronSimManager.class.getDeclaredField("shields");
        field.setAccessible(true);
        return (ShieldSystem) field.get(manager);
    }

    /** Whatever they are for, a number fits: what a list holds is not known any more while the game runs. */
    @SuppressWarnings("unchecked")
    static List<String> fill(ShieldSystem shields, Collection<String> names) throws IllegalAccessException {
        for (String name : names) {
            if (lists(shields).get(name) instanceof Map<?, ?> map) {
                ((Map<Object, Object>) map).put(1, 1);
            } else {
                ((Collection<Object>) lists(shields).get(name)).add(1);
            }
        }
        return full(shields);
    }

    static List<String> full(ShieldSystem shields) throws IllegalAccessException {
        List<String> full = new ArrayList<>();
        lists(shields).forEach((name, list) -> {
            if (!(list instanceof Map<?, ?> map ? map.isEmpty() : ((Collection<?>) list).isEmpty())) {
                full.add(name);
            }
        });
        return full;
    }

    @Test
    void aStoppedServerIsForgotten() throws IllegalAccessException {
        assertTrue(lists(shields).size() > 15, "these are few: " + lists(shields).keySet());
        assertEquals(List.copyOf(lists(shields).keySet()), fill(shields, lists(shields).keySet()));
        shields.clear();
        assertEquals(List.of(), full(shields));
    }

    /** What was found for one question is not kept until somebody asks the next, or a dimension that is unloaded would stay. */
    @Test
    void whatWasAskedIsForgottenWithTheTick() throws IllegalAccessException {
        List<String> asked = List.of("held", "near", "paths");
        assertEquals(asked, fill(shields, asked));
        shields.endSync();
        assertEquals(List.of(), full(shields));
    }
}
