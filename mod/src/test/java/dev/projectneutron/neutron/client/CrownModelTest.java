package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class CrownModelTest {
    private static final int WOOD = 1, LEAF = 2;

    /** A square on the ground; its tint says what it is of. */
    private static BakedQuad face(int of) {
        int[] corners = new int[32];
        for (int i = 0; i < 4; i++) {
            corners[i * 8] = Float.floatToRawIntBits(i / 2);
            corners[i * 8 + 1] = Float.floatToRawIntBits(0.25f);
            corners[i * 8 + 2] = Float.floatToRawIntBits(i % 3 == 0 ? 0 : 1);
        }
        return new BakedQuad(corners, of, Direction.UP, null, false);
    }

    @Test
    void woodStaysExactlyWhereItMeetsTheTrunk() {
        List<BakedQuad> faces = List.of(face(WOOD), face(LEAF));
        CrownModel crown = new CrownModel(new HolderModelTest.Plain(faces), quad -> quad.getTintIndex() == WOOD);
        for (int place = 0; place < CrownModel.CLASSES; place++) {
            List<BakedQuad> drawn = crown.getQuads(null, null, RandomSource.create(0), ModelData.builder().with(CrownModel.CLASS, place).build(), null);
            assertArrayEquals(face(WOOD).getVertices(), drawn.get(0).getVertices(), "wood in class " + place);
            Vector3f shift = CrownModel.shift(place);
            for (int i = 0; i < 4; i++) {
                assertEquals(0.25f + shift.y, Float.intBitsToFloat(drawn.get(1).getVertices()[i * 8 + 1]), 1e-6, "leaves in class " + place);
                assertEquals(i / 2 + shift.x, Float.intBitsToFloat(drawn.get(1).getVertices()[i * 8]), 1e-6, "leaves in class " + place);
            }
        }
        assertArrayEquals(face(LEAF).getVertices(), faces.get(1).getVertices(), "the model itself must not change");
    }

    @Test
    void noTwoCrownsThatTouchLieInOnePlane() {
        for (BlockPos one : BlockPos.betweenClosed(-3, -3, -3, 3, 3, 3)) {
            Vector3f a = CrownModel.shift(CrownModel.classOf(one));
            assertTrue(a.x > 0 && a.y > 0 && a.x < 0.03 && a.y < 0.03 && a.x == a.z, "less than half a pixel: " + a);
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
