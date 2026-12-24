package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

class LensTest {
    /** As the shaders do it: {@code place} in last.fsh, and then the way back into the camera's space. */
    private static Vector3f found(Matrix4f all, Vector3f place) {
        Vector4f clip = all.transform(new Vector4f(place, 1.0f));
        Lens lens = Lens.of(all);
        float far = lens.depthB() / (clip.z / clip.w + lens.depthA());
        Vector3f upright = new Vector3f(clip.x / clip.w * lens.wide(), clip.y / clip.w * lens.high(), -1.0f).mul(far);
        return new Matrix4f(lens.sways()).invert().transformPosition(upright);
    }

    private static Matrix4f game() {
        return new Matrix4f().perspective(1.2f, 16.0f / 9.0f, 0.05f, 1024.0f);
    }

    @Test
    void whoStandsStillSeesThroughTheGamesOwnLens() {
        Lens lens = Lens.of(game());
        assertEquals(1.0f / game().m00(), lens.wide());
        assertEquals(1.0f / game().m11(), lens.high());
        assertEquals(game().m22(), lens.depthA());
        assertEquals(game().m32(), lens.depthB());
        assertTrue(new Matrix4f().equals(lens.sways(), 0.0f));
    }

    /** The turns are those of {@code GameRenderer.bobHurt} and {@code bobView}, and stronger. */
    @Test
    void eachPlaceIsFoundWhileThePictureSways() {
        Random random = new Random(7);
        for (int i = 0; i < 500; i++) {
            Matrix4f all = game().rotateY(random.nextFloat()).rotateZ(0.25f * random.nextFloat()).rotateY(-random.nextFloat())
                .translate(0.1f * random.nextFloat(), -0.1f * random.nextFloat(), 0.0f).rotateZ(0.06f * random.nextFloat()).rotateX(0.09f * random.nextFloat());
            float far = 1.0f + 30.0f * random.nextFloat();
            Vector3f place = new Vector3f((random.nextFloat() - 0.5f) * 0.4f * far, (random.nextFloat() - 0.5f) * 0.4f * far, -far);
            if (all.transform(new Vector4f(place, 1.0f)).w > 0.3f) {
                assertEquals(0.0f, found(all, place).distance(place), 0.002f * far, "try " + i);
            }
        }
    }
}
