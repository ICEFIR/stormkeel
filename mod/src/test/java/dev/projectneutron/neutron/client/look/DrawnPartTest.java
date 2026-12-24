package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

class DrawnPartTest {
    private static List<Matrix4f> at(float x, float turned) {
        return List.of(new Matrix4f(), new Matrix4f().translation(x, 0, 0).rotateY(turned));
    }

    @Test
    void onlyWhatOneCanSeeCountsAsMoved() {
        assertTrue(DrawnPart.moved(List.of(), at(0, 0)), "new");
        assertTrue(DrawnPart.moved(at(0, 0), List.of()), "gone");
        assertFalse(DrawnPart.moved(at(0, 0), at(0, 0)));
        assertFalse(DrawnPart.moved(at(3, 0), at(3.1f, 0.01f)), "a breath");
        assertTrue(DrawnPart.moved(at(3, 0), at(3.3f, 0)), "slid");
        assertTrue(DrawnPart.moved(at(3, 0), at(3, 0.05f)), "a long barrel shows a small turn");
    }

    @Test
    void slowMovementAddsUp() {
        List<Matrix4f> kept = at(0, 0);
        int looks = 0;
        for (int tick = 1; tick <= 100; tick++) {
            if (DrawnPart.moved(kept, at(0.05f * tick, 0))) {
                kept = at(0.05f * tick, 0);
                looks++;
            }
        }
        assertTrue(looks >= 15 && looks <= 20, looks + " looks on a way of 5 blocks");
    }
}
