package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.Scope;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LampMapTest {
    private static final int WIDE = LampMap.WIDE * LampMap.PART;
    private static final int HIGH = LampMap.HIGH * LampMap.PART;

    /** Remembers which part of the land lies where. */
    private static final class Card implements LampMap.Card {
        final Set<Integer> held = new HashSet<>();
        final Map<String, Integer> parts = new HashMap<>();
        int made;
        int sent;
        int begun;
        int ended;

        @Override
        public int make(Lifetime life) {
            held.add(++made);
            return life.keep(made, (int gone) -> assertTrue(held.remove(gone), "dropped twice"));
        }

        @Override
        public void part(int texture, int x, int y, int z, byte[] cells) {
            assertTrue(held.contains(texture) && x + LampMap.PART <= WIDE && y + LampMap.PART <= HIGH && z + LampMap.PART <= WIDE);
            assertEquals(LampMap.PART * LampMap.PART * LampMap.PART * 4, cells.length);
            parts.put(x + " " + y + " " + z, ByteBuffer.wrap(cells).getInt(0));
            sent++;
            assertEquals(begun, ended + 1);
        }

        @Override
        public void begins() {
            begun++;
        }

        @Override
        public void ends() {
            assertEquals(begun, ++ended);
        }
    }

    private final Card card = new Card();
    private long now;
    /** How long one part takes to be read. */
    private long takes = 1_000L;
    private int light = 1;
    private final LampMap map = new LampMap(card, Scope.CLIENT_WORLD, () -> now);
    private final LampMap.Blocks land = (x, y, z, cells) -> {
        now += takes;
        ByteBuffer.wrap(cells).putInt(0, code(x, y, z));
    };

    private int code(int x, int y, int z) {
        return light * 31 * 31 * 31 + x * 31 * 31 + y * 31 + z;
    }

    private void frames(Object home, int many, double x, double y, double z) {
        for (int i = 0; i < many; i++) {
            now += 16_000_000L;
            map.look(home, land, x, y, z);
        }
    }

    private int at(double x, double y, double z) {
        int px = (int) Math.floor(x / 16), py = (int) Math.floor(y / 16), pz = (int) Math.floor(z / 16);
        return card.parts.get(Math.floorMod(px, 6) * 16 + " " + Math.floorMod(py, 4) * 16 + " " + Math.floorMod(pz, 6) * 16);
    }

    private void isWhole(double x, double y, double z) {
        for (int i = -40; i <= 40; i += 8) {
            for (int j = -24; j <= 24; j += 8) {
                for (int k = -40; k <= 40; k += 8) {
                    assertEquals(code((int) Math.floor((x + i) / 16), (int) Math.floor((y + j) / 16), (int) Math.floor((z + k) / 16)), at(x + i, y + j, z + k), i + " " + j + " " + k);
                }
            }
        }
    }

    @Test
    void roundTheWatcherAllIsThereWhereverTheyWalk() {
        Object home = new Object();
        double x = -70, y = 60, z = 20_000_000;
        frames(home, 40, x, y, z);
        for (int i = 0; i < 60; i++) {
            x += 3.7;
            y += i % 2 == 0 ? 2.1 : -1.3;
            z -= 5.3;
            frames(home, 3, x, y, z);
            isWhole(x, y, z);
        }
        assertEquals(1, card.made);
    }

    @Test
    void whoWalksReadsOnlyTheNewEdge() {
        Object home = new Object();
        frames(home, 40, 0, 0, 0);
        int before = card.sent;
        frames(home, 5, 17, 0, 0);
        assertTrue(card.sent - before <= 2 * LampMap.HIGH * LampMap.WIDE + 5, card.sent - before + " parts");
    }

    @Test
    void aNewLampIsThereInTheNextFrame() {
        Object home = new Object();
        frames(home, 40, 8, 8, 8);
        light = 2;
        map.changed(0, 0, 0);
        frames(home, 1, 8, 8, 8);
        assertEquals(code(0, 0, 0), at(8, 8, 8));
        map.changed(100, 0, 0); // far off, and in the same place of the texture as another one
        frames(home, 1, 8, 8, 8);
        assertNotEquals(code(100, 0, 0), at(100 * 16, 8, 8));
    }

    /** All that may be asked for now is the light of this place and not of another one, also round the last place that is lit: see {@code lamps.glsl}. */
    private void showsNothingElse(double x, double y, double z, String when) {
        double before = 0.5, towards = 0.7, between = 0.5, more = before + towards + between, wide = 38 * map.reach() + more, high = 22 * map.reach() + more;
        if (map.there() == 0.0f) {
            return;
        }
        for (int i = -5; i <= 5; i++) {
            for (int j = -5; j <= 5; j++) {
                for (int k = -5; k <= 5; k++) {
                    double px = x + i * wide / 5, py = y + j * high / 5, pz = z + k * wide / 5;
                    assertEquals(code((int) Math.floor(px / 16), (int) Math.floor(py / 16), (int) Math.floor(pz / 16)), at(px, py, pz), when);
                }
            }
        }
    }

    @Test
    void afterAJumpNoLightOfTheOldPlaceIsSeen() {
        takes = 150_000L;
        Object home = new Object();
        double[][] jumps = {{96, 0, 0}, {48, 0, 0}, {0, 0, -32}, {0, 33, 0}, {0, 27, 0}, {0, -21, 3}, {17, 17, 17}, {-5000, 20, 700}, {9, 0, 0}};
        double x = 2, y = 0, z = 2;
        frames(home, 200, x, y, z);
        for (double[] jump : jumps) {
            x += jump[0];
            y += jump[1];
            z += jump[2];
            for (int i = 0; i < 150; i++) {
                frames(home, 1, x, y, z);
                showsNothingElse(x, y, z, jump[0] + " " + jump[1] + " " + jump[2] + ", frame " + i);
            }
            assertTrue(map.there() > 0.99f && map.reach() == 1.0f);
            isWhole(x, y, z);
        }
    }

    @Test
    void whoFliesFastSeesNothingWrongEither() {
        takes = 150_000L;
        Object home = new Object();
        double x = 0;
        frames(home, 200, x, 0, 0);
        for (int i = 0; i < 400; i++) {
            x += 2.3;
            frames(home, 1, x, 0, 0);
            showsNothingElse(x, 0, 0, "frame " + i);
        }
    }

    @Test
    void whoOnlyWalksLosesNothing() {
        takes = 150_000L;
        Object home = new Object();
        double x = 0;
        frames(home, 200, x, 0, 0);
        for (int i = 0; i < 2000; i++) {
            x += 0.1; // a sprint
            frames(home, 1, x, 0, 0);
            assertTrue(map.there() > 0.99f && map.reach() > 0.97f, "frame " + i + ": " + map.reach());
        }
    }

    @Test
    void aLampBesideTheWatcherDoesNotWaitForTheFarEdge() {
        takes = 150_000L;
        Object home = new Object();
        frames(home, 200, 7, 8, 8);
        light = 2;
        map.changed(0, 0, 0);
        frames(home, 1, 9, 8, 8); // a whole new edge comes in with it
        assertEquals(code(0, 0, 0), at(8, 8, 8));
    }

    @Test
    void twoChangesAtOnceBothArriveWhileOneGoesOnFlickering() {
        takes = 500_000L; // one part in each frame
        Object home = new Object();
        frames(home, 400, 0.1, 0.1, 0.1); // longer than the first round takes
        light = 2;
        map.changed(0, 0, 0);
        for (int i = 0; i < 4; i++) {
            map.changed(-1, -1, -1);
            frames(home, 1, 0.1, 0.1, 0.1);
        }
        assertEquals(code(0, 0, 0), at(8, 8, 8));
        light = 3;
        for (int i = 0; i < 144 * 6; i++) { // and what nobody has told is found out all the same
            map.changed(-1, -1, -1);
            frames(home, 1, 0.1, 0.1, 0.1);
        }
        isWhole(0.1, 0.1, 0.1);
    }

    /** To and fro over an edge: a whole slice is missing again and again. */
    @Test
    void whoeverPacesOverAnEdgeWithAWanderingLampHoldsUpNothing() {
        takes = 500_000L; // one part in each frame
        Object home = new Object();
        frames(home, 400, 7.9, 0.1, 0.1);
        long[] changed = new long[6];
        for (int i = 0; i < 3000; i++) {
            double x = i / 10 % 2 == 0 ? 7.9 : 8.1;
            map.changed(-1 + i / 7 % 2, 0, i / 5 % 2);
            if (i % 500 == 0) {
                light++;
                map.changed(0, 0, 0);
                changed[i / 500] = i;
            }
            frames(home, 1, x, 0.1, 0.1);
            if (i - changed[i / 500] >= 144) {
                assertEquals(code(0, 0, 0), at(8, 8, 8), "frame " + i);
            }
        }
    }

    @Test
    void lightThatFlickersCloseByHoldsUpNothing() {
        takes = 500_000L;
        Object home = new Object();
        for (int i = 0; i < 144; i++) {
            map.changed(0, 0, 0);
            frames(home, 1, 8, 8, 8);
        }
        isWhole(8, 8, 8);
    }

    @Test
    void whatNobodyHasToldIsFoundOutToo() {
        Object home = new Object();
        frames(home, 40, 8, 8, 8);
        light = 3;
        frames(home, 144 * 4, 8, 8, 8);
        isWhole(8, 8, 8);
    }

    @Test
    void howeverSlowTheComputerNoFrameReadsMuchMoreThanItMay() {
        takes = 150_000L;
        Object home = new Object();
        for (int i = 0; i < 100; i++) {
            long start = now;
            map.look(home, land, 0, 0, 0);
            assertTrue(now - start <= LampMap.READS + takes, "frame " + i);
            now += 16_000_000L;
        }
        isWhole(0, 0, 0);
    }

    @Test
    void nothingIsSeenBeforeAllIsRead() {
        takes = 150_000L;
        Object ship = new Object(), level = new Object();
        frames(level, 5, 0, 0, 0);
        assertEquals(0.0f, map.there());
        frames(level, 200, 0, 0, 0);
        assertTrue(map.there() > 0.99f);
        frames(ship, 1, 0, 0, 0); // of another one's light nothing may be seen
        assertEquals(0.0f, map.there());
    }

    @Test
    void itGoesWithTheWorldAndBeginsAnewInTheNext() {
        Object level = new Object();
        for (int i = 0; i < 25; i++) {
            frames(level, 40, 0, 0, 0);
            assertEquals(1, card.held.size());
            Scope.CLIENT_WORLD.end();
            assertTrue(card.held.isEmpty());
            light++;
            frames(level, 1, 0, 0, 0);
            assertTrue(map.there() < 0.2f); // it begins from nothing, and what it holds is all of this world
            isWhole(0, 0, 0);
        }
        Scope.CLIENT_WORLD.end();
    }

    @Test
    void nothingIsLeft() {
        for (int i = 0; i < 25; i++) {
            frames(new Object(), 10, 100 * i, 0, 0);
            assertEquals(1, card.held.size());
            map.release();
            assertTrue(card.held.isEmpty() && map.isEmpty() && map.there() == 0.0f);
            map.release();
        }
    }
}
