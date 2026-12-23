package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.BuildingBlocks.QuenchglassBlock;
import dev.projectneutron.neutron.client.TankModel.Edge;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

class TankModelTest {
    @Test
    void theWaterIsOneBodyThroughTheTank() {
        assertEquals(Edge.EVEN, TankModel.edge(true, false, true), "it goes on in the next block");
        assertEquals(Edge.ON, TankModel.edge(true, true, true), "it goes on to the wall that steps out");
        assertEquals(Edge.EVEN, TankModel.edge(false, false, true), "it stands against stone and honey");
        assertEquals(Edge.SHORT, TankModel.edge(false, false, false), "it stays behind the glass of a free corner");
    }

    /** Water that goes on into the next block shows the next part of the same picture there, on every side; tubes that run different ways have glass between them. */
    @Test
    void onlyOnePictureRunsThroughOneBodyOfWater() {
        BlockState tank = BuildingBlocks.QUENCHGLASS.get().defaultBlockState();
        for (Direction.Axis tube : Direction.Axis.values()) {
            for (Direction.Axis other : Direction.Axis.values()) {
                for (boolean boiling : new boolean[] {false, true}) {
                    BlockState one = tank.setValue(RotatedPillarBlock.AXIS, tube), two = tank.setValue(RotatedPillarBlock.AXIS, other).setValue(QuenchglassBlock.BOILING, boiling);
                    boolean together = QuenchglassBlock.together(one, two);
                    assertEquals(tube == other, together);
                    for (Direction side : Direction.values()) {
                        assertEquals(together, one.skipRendering(two, side), "glass between " + one + " and " + two);
                        assertTrue(!together || TankModel.right(side, tube) == TankModel.right(side, other) && TankModel.down(side, tube) == TankModel.down(side, other));
                    }
                }
            }
        }
    }

    /** Else the picture would be mirrored on some sides, and on a standing or lying tube the bubbles would sink. */
    @Test
    void thePictureLiesTheRightWayRoundAndBubblesRise() {
        for (Direction.Axis tube : Direction.Axis.values()) {
            for (Direction side : Direction.values()) {
                Direction right = TankModel.right(side, tube), down = TankModel.down(side, tube);
                assertEquals(-1, right.step().cross(down.step()).dot(side.step()), 1e-6, tube + ", " + side);
                if (side.getAxis() != Direction.Axis.Y) {
                    assertEquals(Direction.DOWN, down);
                } else if (tube != Direction.Axis.Y) {
                    assertTrue(down.getAxis() != tube, "above and below, the water crosses the tube");
                }
            }
        }
    }
}
