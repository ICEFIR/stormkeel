package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.client.TankModel.Edge;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class TankModelTest {
    @Test
    void theWaterIsOneBodyThroughTheTank() {
        assertEquals(Edge.EVEN, TankModel.edge(true, false, true), "it goes on in the next block");
        assertEquals(Edge.ON, TankModel.edge(true, true, true), "it goes on to the wall that steps out");
        assertEquals(Edge.EVEN, TankModel.edge(false, false, true), "it stands against stone and honey");
        assertEquals(Edge.SHORT, TankModel.edge(false, false, false), "it stays behind the glass of a free corner");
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
