package dev.projectneutron.neutron.client.look;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class SkyTiltTest {
    /** The turns before and after ours are the game's own, from {@code LevelRenderer.renderSky}. */
    @Test
    void theSunIsDrawnWhereTheLightComesFrom() {
        for (int i = 0; i < 48; i++) {
            float angle = i * Mth.TWO_PI / 48;
            Vector3f sun = sky(angle).transformDirection(new Vector3f(0.0f, 1.0f, 0.0f));
            Vector3f light = SunHour.of(angle).way();
            if (Mth.cos(angle) < 0.0f) {
                light.negate(); // at night it is the moon's, which stands opposite
            }
            assertEquals(0.0f, sun.distance(light), 2e-3f, "at step " + i);
        }
    }

    /** Its corners are drawn along x and z. */
    @Test
    void theSquareOfTheSunNeverLeansAndNeverJumps() {
        Vector3f before = null;
        for (int i = 0; i <= 2400; i++) {
            Vector3f edge = sky(i * Mth.TWO_PI / 2400).transformDirection(new Vector3f(1.0f, 0.0f, 0.0f));
            assertEquals(0.0f, edge.y, 1e-4f, "at step " + i);
            assertTrue(before == null || before.distance(edge) < 0.01f, "at step " + i);
            before = edge;
        }
    }

    /** The game puts the camera's turn into the pose before ours. Undone again, sun and stars have to stand where they stand for everybody. */
    @Test
    void whereverOneLooksTheSkyStaysInPlace() {
        for (int i = 0; i < 24; i++) {
            float angle = i * Mth.TWO_PI / 24;
            for (float pitch : new float[] {-1.5f, -0.7f, 0.4f, 1.2f}) {
                for (float yaw = 0.0f; yaw < 6.0f; yaw += 0.9f) {
                    Matrix4f view = new Matrix4f().rotateX(pitch).rotateY(yaw), found = new Matrix4f(view).invert().mul(sky(view, angle));
                    for (Vector3f star : new Vector3f[] {new Vector3f(1.0f, 0.0f, 0.0f), new Vector3f(0.0f, 1.0f, 0.0f), new Vector3f(0.0f, 0.0f, 1.0f)}) {
                        assertEquals(0.0f, sky(angle).transformDirection(new Vector3f(star)).distance(found.transformDirection(new Vector3f(star))), 2e-3f, "at step " + i + ", " + pitch + ", " + yaw);
                    }
                }
            }
        }
    }

    private static Matrix4f sky(float angle) {
        return sky(new Matrix4f(), angle);
    }

    private static Matrix4f sky(Matrix4f view, float angle) {
        PoseStack sky = new PoseStack();
        sky.mulPose(view);
        sky.mulPose(Axis.YP.rotationDegrees(-90.0f));
        OwnShader.tilted(sky, angle);
        sky.mulPose(Axis.XP.rotation(angle));
        return sky.last().pose();
    }
}
