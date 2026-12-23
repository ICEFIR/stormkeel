package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.BlockPos;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class CrownModelTest {
    @Test
    void noTwoCrownsThatTouchLieInOnePlane() {
        for (BlockPos one : BlockPos.betweenClosed(-3, -3, -3, 3, 3, 3)) {
            Vector3f a = CrownModel.shift(CrownModel.classOf(one));
            assertTrue(a.x >= 0 && a.y >= 0 && a.x < 0.03 && a.y < 0.03 && a.x == a.z, "less than half a pixel: " + a);
            for (BlockPos near : BlockPos.betweenClosed(one.offset(-1, -1, -1), one.offset(1, 1, 1))) {
                if (near.equals(one)) {
                    continue;
                }
                Vector3f b = CrownModel.shift(CrownModel.classOf(near));
                for (float apart : new float[] {a.x - b.x, a.y - b.y, a.x + a.y - b.x - b.y, a.x - a.y - b.x + b.y}) {   // upright, level, and leaning either way
                    assertTrue(Math.abs(apart) > 0.0039, one.immutable() + " and " + near.immutable() + " lie " + apart + " apart");
                }
            }
        }
    }
}
