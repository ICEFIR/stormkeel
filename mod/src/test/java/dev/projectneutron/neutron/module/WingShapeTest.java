package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.projectneutron.neutron.module.WingBody.Space;
import dev.projectneutron.neutron.module.WingShape.Pose;
import java.util.Map;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Cells worked out by hand from the drawing, not by the game's own code: 16 bits for each quarter of the depth, 4 for each quarter of
 * the height, 1 for each quarter of the width.
 */
class WingShapeTest {
    private static final BlockPos FOOT = new BlockPos(100, 70, -30);

    private static void holds(Direction out, Pose pose, int rows, int part, int x, int y, int z, long cells) {
        Iterable<BlockPos> places = IntStream.rangeClosed(1, Math.abs(rows)).mapToObj(row -> new BlockPos(0, rows < 0 ? -row : row, 0)).toList();
        Map<Space, Fill> all = WingShape.fills(FOOT, out, pose, places, 0);
        Fill fill = all.get(new Space(FOOT.offset(x, y, z), part));
        assertEquals(Long.toHexString(cells), Long.toHexString(fill == null ? 0 : fill.solid()), out + " " + pose + " at " + x + ", " + y + ", " + z);
    }

    /** Five wide and high, the corners stepped by half a block twice, four deep from the hull on; a neck of one block above and below. */
    @Test
    void drumFillsWhatIsDrawn() {
        Pose pose = new Pose(15, 75, 0);
        for (int z = 0; z <= 3; z++) {
            holds(Direction.SOUTH, pose, 0, WingShape.DRUM, 2, 1, z, -1);
            holds(Direction.SOUTH, pose, 0, WingShape.DRUM, 1, 2, z, -1);
            holds(Direction.SOUTH, pose, 0, WingShape.DRUM, 2, 2, z, 0x0033_0033_0033_0033L);
            holds(Direction.SOUTH, pose, 0, WingShape.DRUM, -2, 2, z, 0x00CC_00CC_00CC_00CCL);
            holds(Direction.SOUTH, pose, 0, WingShape.DRUM, 2, -2, z, 0x3300_3300_3300_3300L);
            holds(Direction.SOUTH, pose, 0, WingShape.DRUM, 3, 0, z, 0);
        }
        holds(Direction.SOUTH, pose, 0, WingShape.DRUM, 0, 0, -1, 0);
        holds(Direction.SOUTH, pose, 0, WingShape.DRUM, 0, 0, 4, 0);
        holds(Direction.SOUTH, pose, 0, WingShape.DRUM, 0, 3, 2, -1);
        holds(Direction.SOUTH, pose, 0, WingShape.DRUM, 0, 3, 1, 0);
        // On other sides: away from the hull is east, up or down there.
        holds(Direction.EAST, pose, 0, WingShape.DRUM, 3, 0, 2, -1);
        holds(Direction.EAST, pose, 0, WingShape.DRUM, 2, 3, 0, -1);
        holds(Direction.EAST, pose, 0, WingShape.DRUM, 3, 2, 2, 0x0000_0000_00FF_00FFL);
        holds(Direction.UP, pose, 0, WingShape.DRUM, 0, 2, -3, -1);
        holds(Direction.UP, pose, 0, WingShape.DRUM, 0, 4, 0, 0);
        holds(Direction.DOWN, pose, 0, WingShape.DRUM, 0, -2, 3, -1);
        // Rolled by a quarter the necks lie beside it.
        holds(Direction.SOUTH, new Pose(15, 75, 90), 0, WingShape.DRUM, -3, 0, 2, -1);
        holds(Direction.SOUTH, new Pose(15, 75, 90), 0, WingShape.DRUM, 0, 3, 2, 0);
    }

    /** Flat, a blade lies back over the hull: one and a half blocks thick, from two and a half to four above the middle of the foot. */
    @Test
    void bladeLiesFlatOverTheHull() {
        Pose flat = new Pose(0, 75, 0);
        for (int row = 1; row <= 8; row++) {
            holds(Direction.SOUTH, flat, 8, WingShape.UPPER, 0, 3, 2 - row, -1);
            holds(Direction.SOUTH, flat, 8, WingShape.UPPER, 0, 4, 2 - row, 0x00FF_00FF_00FF_00FFL);
            holds(Direction.SOUTH, flat, -8, WingShape.LOWER, 0, -3, 2 - row, -1);
            holds(Direction.SOUTH, flat, -8, WingShape.LOWER, 0, -4, 2 - row, 0xFF00_FF00_FF00_FF00L);
        }
        holds(Direction.SOUTH, flat, 8, WingShape.UPPER, 2, 3, -1, -1);                         // row 3: five wide
        holds(Direction.SOUTH, flat, 8, WingShape.UPPER, 2, 3, -2, 0x3333_3333_3333_3333L);     // row 4: four
        holds(Direction.SOUTH, flat, 8, WingShape.UPPER, 2, 3, -5, 0);                          // row 7: three
        holds(Direction.SOUTH, flat, 8, WingShape.UPPER, 1, 3, -5, -1);
        holds(Direction.SOUTH, flat, 8, WingShape.UPPER, 0, 3, 2, 0);
        holds(Direction.SOUTH, flat, 8, WingShape.UPPER, 0, 3, -7, 0);
    }

    /** Upright it stands above the hinge, from one and a quarter to two and three quarters before the foot. */
    @Test
    void bladeStandsUpright() {
        Pose upright = new Pose(90, 105, 0);
        holds(Direction.SOUTH, upright, 8, WingShape.UPPER, 0, 7, 2, -1);
        holds(Direction.SOUTH, upright, 8, WingShape.UPPER, 0, 7, 1, 0xFFFF_0000_0000_0000L);
        holds(Direction.SOUTH, upright, 8, WingShape.UPPER, 0, 7, 3, 0x0000_0000_0000_FFFFL);
        holds(Direction.SOUTH, upright, 8, WingShape.UPPER, 0, 4, 2, 0xFFF0_FFF0_FFF0_FFF0L);   // begins half a block above the hinge
        holds(Direction.SOUTH, upright, 8, WingShape.UPPER, 0, 12, 2, 0x000F_000F_000F_000FL);
        holds(Direction.EAST, upright, 8, WingShape.UPPER, 1, 7, 0, 0x8888_8888_8888_8888L);
    }

    /** One cell at the lower north-west corner, and an owner three blocks to the west. */
    @Test
    void cellsTurnWithTheShip() {
        Lie placed = new Lie(Direction.NORTH, false);
        Object[][] turns = {{new Lie(Direction.EAST, false), 1L << 3, new BlockPos(0, 1, -3)}, {new Lie(Direction.SOUTH, false), 1L << 51, new BlockPos(3, 1, 0)}, {new Lie(Direction.WEST, false), 1L << 48, new BlockPos(0, 1, 3)},
            {new Lie(Direction.NORTH, true), 1L << 3, new BlockPos(3, 1, 0)}, {new Lie(Direction.SOUTH, true), 1L << 48, new BlockPos(-3, 1, 0)}};
        for (Object[] turn : turns) {
            Lie now = (Lie) turn[0];
            assertEquals((long) turn[1], new Fill(1, 0, 1).turned(placed, now).solid(), "the cell in " + now);
            assertEquals(turn[2], now.from(placed, new BlockPos(-3, 1, 0)), "the owner in " + now);
            assertEquals(new BlockPos(-3, 1, 0), placed.from(now, (BlockPos) turn[2]), "and back from " + now);
        }
    }
}
