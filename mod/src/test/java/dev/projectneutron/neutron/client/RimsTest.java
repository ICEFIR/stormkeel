package dev.projectneutron.neutron.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.Direction;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Which edges of a block's sides get a rim, from what stands around it. */
class RimsTest {
    private static final Rims CUBE = box(0, 0, 0, 1, 1, 1), LOWER = box(0, 0, 0, 1, 0.5f, 1), UPPER = box(0, 0.5f, 0, 1, 1, 1);
    /** Rises to the north: its slant looks up and south. */
    private static final Rims SLOPE = new Rims(List.of(
        side(Direction.UP, 1, 1, 0, 0, 1, 0, 0, 0, 1, 1, 0, 1),
        side(Direction.NORTH, 0, 1, 0, 1, 1, 0, 1, 0, 0, 0, 0, 0),
        side(Direction.DOWN, 1, 0, 1, 0, 0, 1, 0, 0, 0, 1, 0, 0),
        side(Direction.WEST, 0, 0, 0, 0, 0, 1, 0, 1, 0, 0, 1, 0),
        side(Direction.EAST, 1, 1, 0, 1, 0, 1, 1, 0, 0, 1, 0, 0)));

    private static Rims.Side side(Direction face, float... at) {
        List<Vector3f> corners = new ArrayList<>();
        for (int i = 0; i < at.length; i += 3) {
            corners.add(new Vector3f(at[i], at[i + 1], at[i + 2]));
        }
        return Rims.Side.of(face, corners);
    }

    /** The six sides in the order of the directions. */
    private static Rims box(float x0, float y0, float z0, float x1, float y1, float z1) {
        return new Rims(Arrays.stream(Direction.values()).map(face -> {
            Vector3f right = PictureModel.right(face).step(), down = PictureModel.down(face).step(), out = face.step();
            List<Vector3f> corners = new ArrayList<>();
            for (int[] turn : new int[][] {{-1, -1}, {-1, 1}, {1, 1}, {1, -1}}) {   // from the upper left against the clock
                Vector3f at = new Vector3f(right).mul(turn[0]).add(new Vector3f(down).mul(turn[1])).add(out);
                corners.add(new Vector3f(at.x < 0 ? x0 : x1, at.y < 0 ? y0 : y1, at.z < 0 ? z0 : z1));
            }
            return Rims.Side.of(face, corners);
        }).toList());
    }

    private static int[] tiles(Rims of, Direction face, Object... others) {
        Rims[] around = new Rims[Rims.AROUND];
        for (int i = 0; i < others.length; i += 4) {
            around[13 + (int) others[i] + 9 * (int) others[i + 1] + 3 * (int) others[i + 2]] = (Rims) others[i + 3];
        }
        int[][] all = of.tiles(around);
        for (int s = 0; s < all.length; s++) {
            if (of.sides().get(s).face() == face) {
                return all[s];
            }
        }
        throw new AssertionError("no side " + face);
    }

    private static int whole(int... edges) {
        return Rims.WHOLE - 1 + Arrays.stream(edges).map(edge -> 1 << edge).sum();
    }

    @Test
    void aBlockAloneHasARimAllRound() {
        for (Direction face : Direction.values()) {
            assertArrayEquals(new int[] {whole(0, 1, 2, 3)}, tiles(CUBE, face), face.toString());
        }
    }

    /** Seen from the south, east is on the right. */
    @Test
    void anEdgeStaysOpenTowardsMoreOfTheSame() {
        assertArrayEquals(new int[] {whole(Rims.UP, Rims.DOWN, Rims.LEFT)}, tiles(CUBE, Direction.SOUTH, 1, 0, 0, CUBE));
        assertArrayEquals(new int[] {whole(Rims.UP, Rims.DOWN, Rims.RIGHT)}, tiles(CUBE, Direction.NORTH, 1, 0, 0, CUBE));
        assertArrayEquals(new int[] {whole(Rims.RIGHT, Rims.DOWN, Rims.LEFT)}, tiles(CUBE, Direction.SOUTH, 0, 1, 0, CUBE));
        assertArrayEquals(new int[] {whole(Rims.UP, Rims.DOWN, Rims.LEFT)}, tiles(CUBE, Direction.UP, 1, 0, 0, CUBE));
    }

    @Test
    void whatStandsBeforeTheNeighbourClosesTheEdge() {
        assertArrayEquals(new int[] {whole(0, 1, 2, 3)}, tiles(CUBE, Direction.SOUTH, 1, 0, 0, CUBE, 1, 0, 1, CUBE));
    }

    @Test
    void theMiddleOfAWallHasNoRimAndAnInnerCornerADot() {
        Object[] wall = {1, 0, 0, CUBE, -1, 0, 0, CUBE, 0, 1, 0, CUBE, 0, -1, 0, CUBE, 1, 1, 0, CUBE, -1, 1, 0, CUBE, 1, -1, 0, CUBE, -1, -1, 0, CUBE};
        assertArrayEquals(new int[0], tiles(CUBE, Direction.SOUTH, wall));
        Object[] gap = Arrays.copyOf(wall, wall.length - 4);   // without the one below on the left
        assertArrayEquals(new int[] {Rims.CORNERS + 9 * 3 + 6}, tiles(CUBE, Direction.SOUTH, gap));
    }

    @Test
    void halfPlatesFollowTheSameRule() {
        assertArrayEquals(new int[] {Rims.HALVES + 30 + 14}, tiles(LOWER, Direction.SOUTH));
        assertArrayEquals(new int[] {Rims.HALVES + 14}, tiles(UPPER, Direction.SOUTH));
        assertArrayEquals(new int[] {whole(0, 1, 2, 3)}, tiles(LOWER, Direction.UP));
        assertArrayEquals(new int[] {Rims.HALVES + 30 + (1 | 4 | 8) - 1}, tiles(LOWER, Direction.SOUTH, 1, 0, 0, LOWER));
        // Beside a half plate a full side ends in its upper half alone.
        int[] beside = tiles(CUBE, Direction.SOUTH, 1, 0, 0, LOWER);
        assertEquals(1, Arrays.stream(beside).filter(tile -> tile / 9 == Rims.RIGHT && tile < Rims.CORNERS).count());
        assertEquals(9 * Rims.RIGHT + 2, Arrays.stream(beside).filter(tile -> tile / 9 == Rims.RIGHT).findFirst().orElseThrow());
    }

    @Test
    void aSlantRunsOnToBothSidesAndUpTheHill() {
        assertArrayEquals(new int[] {whole(0, 1, 2, 3)}, tiles(SLOPE, Direction.UP));
        assertArrayEquals(new int[] {whole(Rims.UP, Rims.DOWN, Rims.LEFT)}, tiles(SLOPE, Direction.UP, 1, 0, 0, SLOPE));
        assertArrayEquals(new int[] {whole(Rims.RIGHT, Rims.DOWN, Rims.LEFT)}, tiles(SLOPE, Direction.UP, 0, 1, -1, SLOPE));
        assertArrayEquals(new int[] {whole(0, 1, 2, 3)}, tiles(SLOPE, Direction.UP, 0, 0, -1, CUBE, 0, 0, 1, CUBE), "a bend has an edge");
        // The end of a slope runs on into the block behind it; its slanted edge keeps its rim.
        int[] end = tiles(SLOPE, Direction.EAST, 0, 0, -1, CUBE);
        assertEquals(1, Arrays.stream(end).filter(tile -> tile >= Rims.SLANTS && tile < Rims.HALVES).count());
        assertEquals(0, Arrays.stream(end).filter(tile -> tile / 9 == Rims.RIGHT).count());
        assertEquals(2, Arrays.stream(end).filter(tile -> tile / 9 == Rims.DOWN).count());
    }

    @Test
    void aPictureLiesOnSixSlopesOfEightBlocks() {
        float lean = (float) Math.sqrt(0.5);
        assertEquals(8, PictureModel.steps(8, 0));
        assertEquals(6, PictureModel.steps(8, lean));
        assertEquals(11, PictureModel.steps(16, lean));
    }
}
