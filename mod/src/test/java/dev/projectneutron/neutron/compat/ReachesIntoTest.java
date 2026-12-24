package dev.projectneutron.neutron.compat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** A body beside a pipe is not in it, however the ship is turned, and one within is. */
class ReachesIntoTest {
    private static final AABB BORE = new AABB(1 / 16d, 0, 1 / 16d, 15 / 16d, 1, 15 / 16d);
    private static final double HALF = 0.3;

    /** A body whose feet stand at a place of the ship, on a ship turned by so much about the middle of the block. */
    private static boolean in(double x, double y, double z, double degrees) {
        double turn = Math.toRadians(degrees);
        Vec3 middle = new Vec3(0.5, 0, 0.5), feet = new Vec3(x, y, z).subtract(middle).yRot((float) turn).add(middle);
        AABB body = new AABB(feet.x - HALF, feet.y, feet.z - HALF, feet.x + HALF, feet.y + 1.8, feet.z + HALF);
        return SubLevelAdapter.reachesInto(body, BORE, world -> world.subtract(middle).yRot((float) -turn).add(middle));
    }

    @Test
    void onLevelGround() {
        assertTrue(in(0.5, 0.2, 0.5, 0), "in the pipe");
        assertTrue(in(0.5, 0.9, 0.5, 0), "with the feet in its open end");
        assertFalse(in(0.5, 1, 0.5, 0), "on its rim");
        assertFalse(in(1 + HALF, 0, 0.5, 0), "pressed against the glass");
        assertFalse(in(0.5, 0, -HALF, 0), "and on another side");
    }

    @Test
    void onATurnedShip() {
        for (int degrees = 5; degrees < 360; degrees += 5) {
            double turn = Math.toRadians(degrees), wide = HALF * (Math.abs(Math.cos(turn)) + Math.abs(Math.sin(turn)));   // from its middle to the glass it leans against with an edge
            assertTrue(in(0.5, 0.2, 0.5, degrees), "in the pipe at " + degrees);
            assertFalse(in(1 + wide, 0, 0.5, degrees), "pressed against the glass at " + degrees);
            assertFalse(in(0.5, 0, 1 + wide, degrees), "and on another side at " + degrees);
        }
    }
}
