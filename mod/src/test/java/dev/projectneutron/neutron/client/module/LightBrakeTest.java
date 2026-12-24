package dev.projectneutron.neutron.client.module;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class LightBrakeTest {
    private static LightBrake brake(int[] faces) {
        return LightBrake.of(null, faces, faces.length, i -> faces[i]);
    }

    private static int[] apply(LightBrake brake, int[] wanted, long tick) {
        int[] out = wanted.clone();
        boolean[] drawn = new boolean[wanted.length];
        Arrays.fill(drawn, true);
        brake.apply(out, drawn, tick);
        return out;
    }

    @Test
    void theFirstPictureHasItsLight() {
        assertArrayEquals(new int[] {5, 6, 7}, apply(brake(new int[] {9000, 9000, 9000}), new int[] {5, 6, 7}, 0));
    }

    @Test
    void someInEachTickAndNoneTwiceInOne() {
        LightBrake brake = brake(new int[] {900, 900, 900, 900, 900});
        int[] dark = new int[5], bright = {9, 9, 9, 9, 9};
        apply(brake, dark, 0);
        assertArrayEquals(new int[] {9, 9, 0, 0, 0}, apply(brake, bright, 1));
        assertArrayEquals(new int[] {9, 9, 0, 0, 0}, apply(brake, bright, 1), "another picture in the same tick");
        assertArrayEquals(new int[] {9, 9, 9, 9, 0}, apply(brake, bright, 2));
        assertArrayEquals(bright, apply(brake, bright, 3));
    }

    @Test
    void aLargePartGoesAloneAndIsNotLeftBehind() {
        LightBrake brake = brake(new int[] {100, 8000, 100});
        apply(brake, new int[3], 0);
        assertArrayEquals(new int[] {1, 0, 0}, apply(brake, new int[] {1, 1, 1}, 1));
        assertArrayEquals(new int[] {1, 1, 0}, apply(brake, new int[] {1, 1, 1}, 2));
        assertArrayEquals(new int[] {1, 1, 1}, apply(brake, new int[] {1, 1, 1}, 3));
    }

    /** After a reload of the resources a part may have more faces than before, although the machine has as many parts. */
    @Test
    void anotherModelHasABrakeOfItsOwn() {
        Object small = new Object(), large = new Object();
        LightBrake brake = LightBrake.of(null, small, 3, i -> 100);
        assertSame(brake, LightBrake.of(brake, small, 3, i -> 100));
        LightBrake next = LightBrake.of(brake, large, 3, i -> 1500);
        apply(next, new int[3], 0);
        assertArrayEquals(new int[] {1, 0, 0}, apply(next, new int[] {1, 1, 1}, 1));
        assertNotSame(next, LightBrake.of(next, large, 4, i -> 1500));
    }

    @Test
    void aThingThatComesHasItsLightAtOnce() {
        LightBrake brake = brake(new int[] {100, 8000});
        int[] light = {3, 0};
        brake.apply(light, new boolean[] {true, false}, 0);
        light = new int[] {3, 4};
        brake.apply(light, new boolean[] {true, true}, 0);
        assertArrayEquals(new int[] {3, 4}, light);
    }

    /** However the light changes, no tick has too much to do and every part has its turn. */
    @Test
    void byChance() {
        Random chance = new Random(139);
        for (int round = 0; round < 200; round++) {
            int parts = 1 + chance.nextInt(40);
            int[] faces = new int[parts], light = new int[parts], since = new int[parts];
            for (int i = 0; i < parts; i++) {
                faces[i] = chance.nextInt(8) == 0 ? 3000 + chance.nextInt(6000) : chance.nextInt(700);
            }
            LightBrake brake = brake(faces);
            int[] was = apply(brake, light, 0);
            for (int tick = 1; tick < 300; tick++) {
                for (int i = 0; i < parts; i++) {
                    light[i] = chance.nextInt(3) == 0 ? chance.nextInt(16) : light[i];       // far more than any ship would do
                }
                int[] now = apply(brake, light, tick);
                int cost = 0, count = 0;
                for (int i = 0; i < parts; i++) {
                    assertTrue(now[i] == was[i] || now[i] == light[i], "a light that was never there");
                    cost += now[i] != was[i] ? faces[i] : 0;
                    count += now[i] != was[i] ? 1 : 0;
                    since[i] = now[i] == light[i] ? 0 : since[i] + 1;
                    assertTrue(since[i] <= parts, "part " + i + " waits for ever");
                }
                assertTrue(cost <= LightBrake.FACES || count == 1, cost + " faces in one tick");
                was = now;
            }
            for (int tick = 300; tick < 300 + parts; tick++) {
                was = apply(brake, light, tick);
            }
            assertArrayEquals(light, was);
            assertEquals(0, Arrays.compare(light, apply(brake, light, 0)), "the clock may be set back");
        }
    }

    /** A shell more or less is no reason to make all meshes anew in one picture. */
    @Test
    void itGrowsWithoutForgetting() {
        Object model = new Object();
        LightBrake brake = LightBrake.of(null, model, 3, i -> 1500);
        boolean[] drawn = {true, true, true};
        brake.apply(new int[] {1, 1, 1}, drawn, 1);
        LightBrake more = LightBrake.of(brake, model, 5, i -> 1500);
        assertEquals(5, more.parts());
        int[] lit = {9, 9, 9, 4, 0};
        more.apply(lit, new boolean[] {true, true, true, true, false}, 2);
        assertArrayEquals(new int[] {9, 1, 1, 4, 0}, lit, "the old ones wait their turn, and the new one has its light at once");
        assertSame(more, LightBrake.of(more, model, 4, i -> 1500), "it does not shrink");
        assertNotSame(more, LightBrake.of(more, new Object(), 5, i -> 1500));
    }

    /** Through many changes by chance no two have one place, and nobody's changes. */
    @Test
    void aShellKeepsItsPlace() {
        Slots slots = new Slots();
        Random chance = new Random(5);
        Set<Integer> there = new TreeSet<>();
        Map<Integer, Integer> had = new HashMap<>();
        int most = 0;
        for (int round = 0; round < 3000; round++) {
            for (int k = chance.nextInt(4); k > 0; k--) {
                int id = 1 + chance.nextInt(400);
                if (!there.remove(id) && there.size() < 40) {
                    there.add(id);
                }
            }
            most = Math.max(most, there.size());
            slots.keep(there);
            had.keySet().retainAll(there);
            Set<Integer> taken = new HashSet<>();
            for (int id : there) {
                assertTrue(taken.add(slots.of(id)) && slots.of(id) < slots.size());
                assertEquals(had.getOrDefault(id, slots.of(id)), slots.of(id));
                had.put(id, slots.of(id));
            }
        }
        assertEquals(most, slots.size(), "never more places than there were shells at once");
    }
}
