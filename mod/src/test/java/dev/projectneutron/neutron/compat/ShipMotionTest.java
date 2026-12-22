package dev.projectneutron.neutron.compat;

import dev.ryanhcode.sable.companion.math.Pose3d;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A ship that flies and turns evenly: what the adapter foresees must be where the ship then is. */
class ShipMotionTest {
    private static final Vec3 PLOT = new Vec3(20_000_000.0, 64.0, 20_000_000.0);
    private static final Vec3 SHIELD = new Vec3(30.5, 1.5, 0.5);

    /** The ship after so many ticks: it turns about a tenth of a circle each, around a point far from its shield. */
    private static Pose3d pose(double tick) {
        return new Pose3d(
            new Vector3d(100.0 + 0.4 * tick, 90.0 - 0.3 * tick, -50.0), new Quaterniond().rotateY(0.6 * tick), new Vector3d(PLOT.x, PLOT.y, PLOT.z), new Vector3d(1.0)
        );
    }

    private static Vec3 world(double tick, Vec3 local) {
        return pose(tick).transformPosition(local.add(PLOT));
    }

    private static void assertNear(Vec3 expected, Vec3 actual, double tolerance) {
        assertTrue(expected.distanceTo(actual) < tolerance, "expected " + expected + ", got " + actual);
    }

    @Test
    void itForeseesWhereATurningShipWillBe() {
        // Turning about a point that itself moves is not quite the same each tick, so the two may differ by a little.
        var motion = new SubLevelAdapter.Motion(pose(5), pose(4), PLOT);
        assertNear(world(5, SHIELD), motion.worldAt(SHIELD, 0.0), 1.0e-6);
        assertNear(world(6, SHIELD), motion.worldAt(SHIELD, 1.0), 0.35);
        assertNear(SHIELD, motion.localNow(world(5, SHIELD)), 1.0e-6);
        assertNear(SHIELD, motion.localNext(motion.worldAt(SHIELD, 1.0)), 1.0e-6);
    }

    /** The shield swings 18 blocks in this tick. A shot at rest in its way is met, though it does not move at all. */
    @Test
    void aShotAtRestIsSeenToMoveByATurningShip() {
        var motion = new SubLevelAdapter.Motion(pose(5), pose(4), PLOT);
        Vec3 shot = world(6, SHIELD);
        Vec3 from = motion.localNow(shot);
        Vec3 to = motion.localNext(shot);
        assertEquals(17.0, from.distanceTo(SHIELD), 2.0);
        assertNear(SHIELD, to, 0.35);
        // The old reckoning added the last tick's drift at the start to the end: it was off by blocks.
        Vec3 drift = from.subtract(pose(4).transformPositionInverse(shot).subtract(PLOT));
        assertTrue(from.add(drift).distanceTo(SHIELD) > 5.0, "a turning ship would have missed it");
    }

    @Test
    void theGroundRests() {
        var ground = new SubLevelAdapter.Motion(null, null, Vec3.ZERO);
        assertEquals(SHIELD, ground.localNow(SHIELD));
        assertEquals(SHIELD, ground.localNext(SHIELD));
        assertEquals(SHIELD, ground.worldAt(SHIELD, 0.7));
    }
}
