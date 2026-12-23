package dev.projectneutron.neutron.client.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Whatever happens to its owners, what is drawn is what they look like now, and every mesh that was made is closed once. */
class KeptTest {
    private static final class Mesh implements AutoCloseable {
        final int look;
        int closed;

        Mesh(int look) {
            this.look = look;
        }

        @Override
        public void close() {
            closed++;
        }
    }

    private final List<Mesh> made = new ArrayList<>();
    private final Kept<String, Integer, Mesh> kept = new Kept<>();

    private Mesh draw(String owner, int look) {
        return kept.of(owner, look, () -> {
            Mesh mesh = new Mesh(look);
            made.add(mesh);
            return mesh;
        });
    }

    @Test
    void whatRestsIsMadeOnce() {
        Mesh first = draw("a", 1);
        for (int i = 0; i < 100; i++) {
            assertSame(first, draw("a", 1));
        }
        assertEquals(1, made.size());
    }

    @Test
    void anythingMayHappenInAnyOrder() {
        Random random = new Random(1);
        Map<String, Integer> looks = new HashMap<>();
        for (int i = 0; i < 20_000; i++) {
            String owner = "wing " + random.nextInt(6);
            switch (random.nextInt(8)) {
                case 0 -> looks.merge(owner, 1, Integer::sum);
                case 1 -> kept.drop(owner);
                case 2 -> kept.dropIf(owner::equals);
                case 3 -> {
                    if (random.nextInt(50) == 0) {
                        kept.dropIf(any -> true);
                        assertEquals(0, kept.size());
                    }
                }
                default -> {
                    int look = looks.getOrDefault(owner, 0);
                    Mesh drawn = draw(owner, look);
                    assertTrue(drawn.look == look && drawn.closed == 0, "an old or closed mesh was drawn");
                }
            }
            assertEquals(kept.size(), made.stream().filter(m -> m.closed == 0).count(), "meshes without an owner");
            made.removeIf(m -> {
                assertTrue(m.closed <= 1, "closed twice");
                return m.closed == 1;
            });
        }
    }
}
