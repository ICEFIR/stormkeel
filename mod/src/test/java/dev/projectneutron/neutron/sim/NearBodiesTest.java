package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NearBodiesTest {
    private static NearBodies of(List<NearBodies.Body> all, int[] asked) {
        return new NearBodies((box, to) -> {
            asked[0]++;
            all.stream().filter(body -> body.box().intersects(box)).forEach(to);
        });
    }

    private static Map<Integer, Double> look(NearBodies near, Vec3 from, Vec3 to) {
        Map<Integer, Double> met = new HashMap<>();
        near.look(from, to, new NearBodies.Visitor() {
            @Override
            public void meets(int id, double share) {
                assertEquals(null, met.put(id, share), "each only once");
            }

            @Override
            public boolean goesOn(double share) {
                return true;
            }
        });
        return met;
    }

    /** Against asking each body: small and large ones, in all directions, also below zero and along an axis. */
    @Test
    void itFindsWhateverIsOnTheWay() {
        Random random = new Random(11);
        int found = 0;
        for (int world = 0; world < 20; world++) {
            List<NearBodies.Body> all = new ArrayList<>();
            for (int id = 0; id < 150; id++) {
                double size = random.nextInt(10) == 0 ? 9.0 : 0.3 + random.nextDouble();
                all.add(new NearBodies.Body(id, AABB.ofSize(new Vec3(random.nextDouble(-20, 20), random.nextDouble(-20, 20), random.nextDouble(-20, 20)), size, size * 2.0, size)));
            }
            NearBodies near = of(all, new int[1]);
            for (int run = 0; run < 200; run++) {
                Vec3 from = new Vec3(random.nextDouble(-20, 20), random.nextDouble(-20, 20), random.nextDouble(-20, 20));
                Vec3 to = from.add(random.nextDouble(-12, 12), run % 4 == 0 ? 0.0 : random.nextDouble(-12, 12), run % 4 == 0 ? 0.0 : random.nextDouble(-12, 12));
                Map<Integer, Double> met = look(near, from, to);
                for (NearBodies.Body body : all) {
                    boolean inside = body.box().contains(from);
                    Vec3 hit = inside ? from : body.box().clip(from, to).orElse(null);
                    Double share = met.get(body.id());
                    if (hit != null) {
                        found++;
                        assertTrue(share != null, "missed one");
                        assertEquals(hit.distanceTo(from) / to.distanceTo(from), share, 1.0e-6);
                    } else {
                        assertTrue(share == null, "it is not on the way");
                    }
                }
            }
        }
        assertTrue(found > 2000, "only " + found);
    }

    /** Many shells through one place ask the level only once for each section, and look only at what is close to their way. */
    @Test
    void aCrowdIsAskedForOnce() {
        List<NearBodies.Body> all = new ArrayList<>();
        for (int id = 0; id < 10_000; id++) {
            all.add(new NearBodies.Body(id, AABB.ofSize(new Vec3(8.0, 12.0, 8.0), 0.8, 0.8, 0.8)));
        }
        int[] asked = new int[1];
        NearBodies near = of(all, asked);
        for (int shell = 0; shell < 1000; shell++) {
            assertTrue(look(near, new Vec3(0.5, 2.5, 8.0), new Vec3(14.5, 2.5, 8.0)).isEmpty());
        }
        assertEquals(1, asked[0]);
        assertEquals(0, near.lookedAt());
        assertEquals(10_000, look(near, new Vec3(0.5, 12.0, 8.0), new Vec3(14.5, 12.0, 8.0)).size());
    }
}
