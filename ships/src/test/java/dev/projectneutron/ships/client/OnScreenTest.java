package dev.projectneutron.ships.client;

import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The sign over a target: the camera looks along -z, x is to the right, y up. */
class OnScreenTest {
    private static Vector2f at(float x, float y, float z) {
        return OnScreen.of(new Matrix4f().perspective((float) Math.toRadians(70), 1.6f, 0.05f, 1000).transform(new Vector4f(x, y, z, 1)));
    }

    @Test
    void whatIsInThePictureStaysThere() {
        assertEquals(new Vector2f(0, 0), at(0, 0, -50));
        Vector2f there = at(10, -5, -50);
        assertTrue(there.x > 0.1 && there.x < 0.3 && there.y < -0.1 && there.y > -0.2, "" + there);
    }

    @Test
    void theSignIsOnTheSideToWhichOneHasToTurn() {
        for (int side : new int[] {-1, 1}) {
            for (float z : new float[] {-1, 0, 1, 50}) {
                assertEquals(side, at(side * 100, 3, z).x, 1.0E-6, side + " at " + z);
            }
            assertEquals(side, at(1, side * 100, 20).y, 1.0E-6);
        }
    }

    @Test
    void rightBehindIsNotInTheMiddle() {
        assertEquals(new Vector2f(0, -1), at(0, 0, 50));
    }
}
