package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class BlockBitsTest {
    /** Reads a half block exactly as the shadow step does on the graphics card. */
    private static boolean solid(BlockBits bits, int x, int y, int z) {
        int word = bits.cells[(x >> 1) + bits.wide * ((y >> 2) + bits.high / 2 * (z >> 2))];
        return (word >>> (x & 1) + 2 * (y & 3) + 8 * (z & 3) & 1) != 0;
    }

    @Test
    void sameAsAPlainListOfHalfBlocks() {
        BlockBits bits = new BlockBits(7, 9, 12);
        assertEquals(8, bits.wide);
        assertEquals(12, bits.high);
        assertEquals(12, bits.deep);
        boolean[][][] plain = new boolean[16][24][24];
        Random random = new Random(7);
        for (int n = 0; n < 4000; n++) {
            int x = random.nextInt(8), y = random.nextInt(12), z = random.nextInt(12);
            int halves = random.nextInt(4) == 0 ? random.nextInt(256) : 0;   // mostly empty, so that pieces get empty again
            boolean changed = false;
            for (int i = 0; i < 8; i++) {
                boolean now = (halves >> i & 1) != 0;
                int cx = 2 * x + (i & 1), cy = 2 * y + (i >> 1 & 1), cz = 2 * z + (i >> 2);
                changed |= plain[cx][cy][cz] != now;
                plain[cx][cy][cz] = now;
            }
            assertEquals(changed, bits.set(x, y, z, halves));
        }
        boolean[] any = new boolean[bits.coarse.length];
        for (int x = 0; x < 16; x++) {
            for (int y = 0; y < 24; y++) {
                for (int z = 0; z < 24; z++) {
                    assertEquals(plain[x][y][z], solid(bits, x, y, z), x + " " + y + " " + z);
                    any[(x >> 3) + 2 * ((y >> 3) + 3 * (z >> 3))] |= plain[x][y][z];
                }
            }
        }
        for (int i = 0; i < any.length; i++) {
            assertEquals(any[i], bits.coarse[i] != 0);
        }
    }

    @Test
    void ignoresWhatLiesOutside() {
        BlockBits bits = new BlockBits(4, 4, 4);
        assertFalse(bits.set(-1, 0, 0, 255));
        assertFalse(bits.set(0, 4, 0, 255));
        assertTrue(bits.set(3, 3, 3, 255));
        assertFalse(bits.set(3, 3, 3, 255));
        assertTrue(bits.set(3, 3, 3, 0));
        assertEquals(0, bits.coarse[0]);
    }
}
