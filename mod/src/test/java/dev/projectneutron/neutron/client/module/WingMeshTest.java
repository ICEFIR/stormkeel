package dev.projectneutron.neutron.client.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.client.module.WingPattern.Stuff;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** The faces cover exactly what is seen of the pattern, look outward, and stay within one tile of their texture. */
class WingMeshTest {
    private static Vector3f corner(WingMesh.Face face, int i) {
        return new Vector3f(face.corners()[5 * i], face.corners()[5 * i + 1], face.corners()[5 * i + 2]);
    }

    private static void check(Map<BlockPos, Stuff> cells) {
        double seen = 0, drawn = 0;
        for (BlockPos at : cells.keySet()) {
            for (Direction side : Direction.values()) {
                seen += cells.containsKey(at.relative(side)) ? 0 : 0.25;
            }
        }
        for (WingMesh.Face face : WingMesh.of(cells, -3, 0.5f, 7).faces) {
            Vector3f turn = corner(face, 1).sub(corner(face, 0)).cross(corner(face, 2).sub(corner(face, 0)));
            drawn += turn.length();
            assertTrue(turn.normalize().dot(face.normal()) > 0.999, "a face of " + face.stuff() + " looks the wrong way, not " + face.normal());
            for (int i = 0; i < 4; i++) {
                float u = face.corners()[5 * i + 3], v = face.corners()[5 * i + 4];
                assertTrue(u >= 0 && u <= 1 && v >= 0 && v <= 1, "a corner leaves its tile: " + u + ", " + v);
            }
        }
        assertEquals(seen, drawn, 1e-3, "drawn area");
    }

    @Test
    void facesCoverWhatIsSeen() {
        check(Map.of(BlockPos.ZERO, Stuff.GOLD));
        check(Map.of(new BlockPos(-1, -1, -1), Stuff.GOLD, new BlockPos(0, -1, -1), Stuff.GOLD, new BlockPos(-1, 0, -1), Stuff.WHITE));
        check(WingPattern.drum());
        for (int rows = 0; rows <= 8; rows++) {
            check(WingPattern.blade(rows, false));
            check(WingPattern.blade(rows, true));
        }
    }

    @Test
    void rollsAndPlatesLookOutward() {
        for (WingMesh.Face face : WingMesh.of(Map.of(), 0, 0, 0).roll(0.6f, 1.5f, 0.44f).plate(Stuff.PALE, -1, 0, 1, 0.25f, 3).faces) {
            Vector3f turn = corner(face, 1).sub(corner(face, 0)).cross(corner(face, 2).sub(corner(face, 0)));
            assertTrue(turn.normalize().dot(face.normal()) > 0.999, "a face looks the wrong way, not " + face.normal());
        }
    }

    @Test
    void wingIsSymmetric() {
        for (Map<BlockPos, Stuff> cells : java.util.List.of(WingPattern.drum(), WingPattern.blade(8, true))) {
            cells.forEach((at, stuff) -> assertEquals(stuff, cells.get(new BlockPos(-1 - at.getX(), at.getY(), at.getZ())), "mirror image of " + at));
        }
    }
}
