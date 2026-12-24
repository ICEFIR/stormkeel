package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class HalfFacesTest {
    private static int count(byte[] halves) {
        int count = 0;
        for (byte half : halves) {
            count += Integer.bitCount(half & 255);
        }
        return count;
    }

    @Test
    void aFlatFaceMarksTheHalfBlocksRightBelowIt() {
        byte[] halves = new byte[4096];
        HalfFaces.mark(new float[] {2, 5, 3, 2, 5, 7, 6, 5, 7, 6, 5, 3}, 0, 1, 0, halves);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                boolean under = x >= 2 && x <= 6 && z >= 3 && z <= 7;
                int got = halves[HalfFaces.index(x, 4, z)] & 255;
                assertEquals(0, got & 0b00110011, "the lower halves stay free");
                if (x >= 2 && x < 6 && z >= 3 && z < 7) {
                    assertEquals(0b11001100, got, x + " " + z);
                } else if (!under) {
                    assertEquals(0, got, x + " " + z);
                }
                assertEquals(0, halves[HalfFaces.index(x, 5, z)], "nothing above the face");
            }
        }
    }

    @Test
    void aSlantedFaceHasNoHoles() {
        byte[] halves = new byte[4096];
        HalfFaces.mark(new float[] {0.1f, 0.1f, 0.1f, 0.1f, 0.1f, 15.9f, 15.9f, 15.9f, 15.9f, 15.9f, 15.9f, 0.1f}, 0.7071f, -0.7071f, 0, halves);
        for (int x = 0; x < 32; x++) {
            for (int z = 0; z < 32; z++) {
                int marked = 0;
                for (int y = 0; y < 32; y++) {
                    marked += halves[HalfFaces.index(x >> 1, y >> 1, z >> 1)] >> (x & 1) + 2 * (y & 1) + 4 * (z & 1) & 1;
                }
                assertEquals(true, marked > 0, x + " " + z);
            }
        }
    }

    @Test
    void neighbouringSectionsShareAFaceWithoutLosingAny() {
        float[] at = {10, 3, 1, 10, 3, 5, 22, 3, 5, 22, 3, 1}, next = at.clone();
        for (int i = 0; i < 12; i += 3) {
            next[i] -= 16;
        }
        byte[] left = new byte[4096], right = new byte[4096], whole = new byte[4096];
        HalfFaces.mark(at, 0, 1, 0, left);
        HalfFaces.mark(next, 0, 1, 0, right);
        float[] moved = at.clone();
        for (int i = 0; i < 12; i += 3) {
            moved[i] -= 8;
        }
        HalfFaces.mark(moved, 0, 1, 0, whole);
        assertEquals(count(whole), count(left) + count(right));
        byte[] none = new byte[4096];
        HalfFaces.mark(new float[] {20, 3, 1, 20, 3, 5, 22, 3, 5, 22, 3, 1}, 0, 1, 0, none);
        assertArrayEquals(new byte[4096], none);
    }
}
