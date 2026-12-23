package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.block.SashWindowBlock;
import dev.projectneutron.neutron.client.SashModel.Box;
import dev.projectneutron.neutron.client.SashModel.Part;
import java.util.List;
import java.util.function.ToLongFunction;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class SashModelTest {
    /** Whether thick frame, not just a bar, covers this point of the front, in sixteenths. */
    private static boolean framed(List<Box> boxes, double x, double y) {
        return boxes.stream().anyMatch(b -> b.part() == Part.FRAME && b.z1() - b.z0() == 2 && b.z0() == 8 && b.x0() < x && x < b.x1() && b.y0() < y && y < b.y1());
    }

    @Test
    void theFrameRunsOnlyWhereTheWindowEnds() {
        for (int joined = 0; joined < 256; joined++) {
            List<Box> boxes = SashModel.boxes(joined, joined & 15);
            for (Box b : boxes) {
                assertTrue(0 <= b.x0() && b.x0() < b.x1() && b.x1() <= 16 && 0 <= b.y0() && b.y0() < b.y1() && b.y1() <= 16 && 0 <= b.z0() && b.z0() < b.z1() && b.z1() <= 16, joined + ": " + b);
            }
            boolean left = (joined & SashWindowBlock.LEFT) != 0, right = (joined & SashWindowBlock.RIGHT) != 0, up = (joined & SashWindowBlock.UP) != 0, down = (joined & SashWindowBlock.DOWN) != 0;
            assertEquals(!left, framed(boxes, 1, 5), "left, " + joined);
            assertEquals(!right, framed(boxes, 15, 5), "right, " + joined);
            assertEquals(!up, framed(boxes, 5, 15), "head, " + joined);
            assertEquals(!down, framed(boxes, 5, 1), "foot, " + joined);
            assertEquals(!left || !up || (joined & SashWindowBlock.UP_LEFT) == 0, framed(boxes, 1, 15), "corner, " + joined);
            assertEquals(!right || !down || (joined & SashWindowBlock.DOWN_RIGHT) == 0, framed(boxes, 15, 1), "corner, " + joined);
            assertEquals(!down, boxes.stream().anyMatch(b -> b.z1() == 12), "sill, " + joined);
        }
    }

    /** Two parts in one plane would flicker against each other. */
    @Test
    void noTwoPartsShowInOnePlane() {
        for (int joined = 0; joined < 256; joined++) {
            List<Box> boxes = SashModel.boxes(joined, joined & 15);
            for (Box a : boxes) {
                for (Box b : boxes) {
                    boolean overlap = Math.min(a.x1(), b.x1()) > Math.max(a.x0(), b.x0()) && Math.min(a.y1(), b.y1()) > Math.max(a.y0(), b.y0());
                    assertTrue(a == b || !overlap || a.z1() != b.z1() && a.z0() != b.z0(), joined + ": " + a + " and " + b);
                }
            }
        }
    }

    /** A curtain hangs as a complete pair, also beside one of another colour in the same window. */
    @Test
    void curtainsHangInPairs() {
        ToLongFunction<Integer> pieces = hung -> SashModel.boxes(SashWindowBlock.LEFT | SashWindowBlock.RIGHT, hung).stream().filter(b -> b.part() == Part.CURTAIN).count();
        assertEquals(3, pieces.applyAsLong(0));
        assertEquals(1, pieces.applyAsLong(SashWindowBlock.LEFT | SashWindowBlock.RIGHT));
        assertEquals(0, pieces.applyAsLong(-1));
    }

    @Test
    void rightIsSeenFromOutside() {
        assertEquals(Direction.EAST, SashWindowBlock.right(Direction.SOUTH));
        assertEquals(Direction.NORTH, SashWindowBlock.right(Direction.EAST));
        assertEquals(Direction.WEST, SashWindowBlock.right(Direction.NORTH));
    }
}
