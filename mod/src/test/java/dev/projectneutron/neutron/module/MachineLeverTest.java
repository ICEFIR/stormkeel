package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.projectneutron.neutron.crane.CraneWork.Order;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class MachineLeverTest {
    /** Whoever stands before it clicks where the lever shall go: left ready, in the middle stop, right clear. */
    @Test
    void oneClicksWhereItShallGo() {
        for (Direction ahead : Direction.Plane.HORIZONTAL) {
            Vec3 right = Vec3.atLowerCornerOf(ahead.getClockWise().getNormal()), middle = new Vec3(.5, .3, .5);
            for (double deep : new double[] {-.5, 0, .4}) {
                Vec3 row = middle.add(Vec3.atLowerCornerOf(ahead.getNormal()).scale(deep));
                assertEquals(Order.READY, MachineLeverBlock.Place.clicked(ahead, row.add(right.scale(-.4))), ahead + "");
                assertEquals(Order.STOP, MachineLeverBlock.Place.clicked(ahead, row), ahead + "");
                assertEquals(Order.CLEAR, MachineLeverBlock.Place.clicked(ahead, row.add(right.scale(.4))), ahead + "");
            }
        }
    }
}
