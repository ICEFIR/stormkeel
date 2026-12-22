package dev.projectneutron.neutron.client.line;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.block.line.Joints.Arm;
import dev.projectneutron.neutron.block.line.Joints.Piece;
import dev.projectneutron.neutron.block.line.LineBlock.Strand;
import dev.projectneutron.neutron.block.line.Surface;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class LineBoxesTest {
    private static final int[][] LAYERS = {{12, 1}, {8, 2}, {4, 3}};

    /** At a crystal the lowest layer touches it, and no two layers end in one plane; on a slope the end lies level with its edge. */
    @Test
    void layersEndOneBehindTheOtherAtACrystal() {
        Surface slope = new Surface(4, Direction.WEST, 4);
        for (Direction side : new Direction[] {null, Direction.SOUTH}) {
            for (Surface surface : List.of(Surface.FULL, slope)) {
                for (int gap = 0; gap <= 3; gap++) {
                    Piece piece = new Piece(new Strand(Direction.DOWN, side, surface), Map.of(Direction.WEST, new Arm(0, false), Direction.EAST, new Arm(0, false, gap)));
                    double before = Double.POSITIVE_INFINITY;
                    for (int[] layer : LAYERS) {
                        LineBoxes.Box last = LineBoxes.of(piece, layer[0], layer[1]).stream().max(Comparator.comparingDouble(LineBoxes.Box::a1)).orElseThrow();
                        String what = "side " + side + ", " + surface + ", gap " + gap + ", " + last;
                        assertTrue(last.a1() < before && last.a1() > 8 + gap - 0.2 && last.open().contains(Direction.EAST), what);
                        assertTrue(layer[1] > 1 || last.a1() == 8 + gap, what);
                        assertEquals(surface.at(Direction.EAST), last.level() != null ? last.level() : LineBoxes.depth(surface, last.u(), last.v(), 8, 0), 1e-9, what);
                        before = last.a1();
                        for (LineBoxes.Box box : LineBoxes.of(piece, layer[0], layer[1])) {   // as much texture as there is length
                            assertEquals(box.a1() - box.a0(), box.column(box.a1()) - box.column(box.a0()), 1e-9, what);
                        }
                    }
                }
            }
        }
    }
}
