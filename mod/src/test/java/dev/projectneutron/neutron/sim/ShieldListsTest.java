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
    private Map<String, Object> lists() throws IllegalAccessException {
        Map<String, Object> all = new java.util.TreeMap<>();
        for (Field field : ShieldSystem.class.getDeclaredFields()) {
            field.setAccessible(true);
            if (!Modifier.isStatic(field.getModifiers()) && (field.get(shields) instanceof Collection<?> || field.get(shields) instanceof Map<?, ?>)) {
                all.put(field.getName(), field.get(shields));
            }
        }
        return all;
    }

    /** Whatever they are for, a number fits: what a list holds is not known any more while the game runs. */
    @SuppressWarnings("unchecked")
    private List<String> fill(Collection<String> names) throws IllegalAccessException {
        for (String name : names) {
            if (lists().get(name) instanceof Map<?, ?> map) {
                ((Map<Object, Object>) map).put(1, 1);
            } else {
                ((Collection<Object>) lists().get(name)).add(1);
            }
        }
        return full();
    }

    private List<String> full() throws IllegalAccessException {
        List<String> full = new ArrayList<>();
        lists().forEach((name, list) -> {
            if (!(list instanceof Map<?, ?> map ? map.isEmpty() : ((Collection<?>) list).isEmpty())) {
                full.add(name);
            }
        });
        return full;
    }

    @Test
    void aStoppedServerIsForgotten() throws IllegalAccessException {
        assertTrue(lists().size() > 15, "these are few: " + lists().keySet());
        assertEquals(List.copyOf(lists().keySet()), fill(lists().keySet()));
        shields.clear();
        assertEquals(List.of(), full());
    }

    /** What was found for one question is not kept until somebody asks the next, or a dimension that is unloaded would stay. */
    @Test
    void whatWasAskedIsForgottenWithTheTick() throws IllegalAccessException {
        List<String> asked = List.of("held", "near", "paths");
        assertEquals(asked, fill(asked));
        shields.endSync();
        assertEquals(List.of(), full());
    }
}
