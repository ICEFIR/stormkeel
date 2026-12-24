package dev.projectneutron.neutron.client;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class GlowTest {
    private static Vector3f corner(float[] side, int i) {
        return new Vector3f(side[3 * i], side[3 * i + 1], side[3 * i + 2]);
    }

    @Test
    void aSolidJetIsSeenFromOutside() {
        for (int i = 0; i < 4; i++) {
            float[] side = Glow.jetSide(i, 0.4f, -0.3f, 2.4f, 0.12f, true), out = Glow.jetOut(i);
            Vector3f first = corner(side, 0), faces = corner(side, 1).sub(first).cross(corner(side, 2).sub(first)).normalize();
            assertTrue(faces.dot(out[0], out[1], 0) > 0.9f, "side " + i + " faces " + faces);
            Vector3f middle = corner(side, 0).add(corner(side, 1));
            assertTrue(middle.dot(out[0], out[1], 0) > 0, "side " + i + " lies where it says");
        }
    }

    @Test
    void theGlowingLayerKeepsItsOrder() {
        assertArrayEquals(new float[] {-1, -1, 0, 1, -1, 0, 0.2f, -0.2f, -5, -0.2f, -0.2f, -5}, Glow.jetSide(0, 1, 0, 5, 0.2f, false), 1e-6f);
    }
}
