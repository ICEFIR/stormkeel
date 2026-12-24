package dev.projectneutron.neutron.compat;

import dev.ryanhcode.sable.companion.math.Pose3d;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A ship that flies and turns evenly: what the adapter foresees must be where the ship then is. */
public class ShipMotionTest {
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

    private static void assertNear(Vec3 expected, Vec3 actual) {
        assertTrue(expected.distanceTo(actual) < 1.0e-6, "expected " + expected + ", got " + actual);
    }

    @Test
    void itForeseesWhereATurningShipWillBeAtEveryMoment() {
        for (int tick : new int[] {5, 8, -3}) { // on both sides of half a turn
            var motion = new SubLevelAdapter.Motion(pose(tick), pose(tick - 1), PLOT);
            for (double time : new double[] {0.0, 0.3, 1.0}) {
                assertNear(world(tick + time, SHIELD), motion.worldAt(SHIELD, time));
                assertNear(SHIELD, motion.localAt(world(tick + time, SHIELD), time));
            }
        }
    }

    /** Two poses say the same as the motion they come from, at every moment and for a point far from the middle. */
    @Test
    void twoPosesHoldTheWholeMotion() {
        for (double turn : new double[] {0.0, 1.0e-9, 1.0e-4, 0.6, 3.0, -0.6, Math.PI - 1.0e-8, 1.0e-8 - Math.PI, Math.PI, Math.PI + 1.0e-8}) {
            for (double pitch : new double[] {0.3, 0.301, -2.0, 1.7}) { // near half a circle rounding differs from one heading to the next
                Vector3d middle = new Vector3d(PLOT.x + 0.5, PLOT.y, PLOT.z);
                Quaterniond heading = new Quaterniond().rotateXYZ(pitch, 1.1, -0.4);
                Pose3d before = new Pose3d(new Vector3d(100.0, 90.0, -50.0), heading, middle, new Vector3d(1.0));
                Pose3d now = new Pose3d(new Vector3d(100.4, 89.7, -50.0), new Quaterniond().rotationAxis(turn, 0.6, 0.8, 0.0).mul(heading), middle, new Vector3d(1.0));
                var motion = new SubLevelAdapter.Motion(now, before, PLOT);
                SubLevelAdapter.Poses poses = motion.poses();
                Vec3 far = new Vec3(120.5, 9.5, -40.5);
                for (double time : new double[] {0.0, 0.25, 0.5, 1.0}) {
                    ShipPose pose = ShipPose.lerp(poses.before(), poses.now(), time);
                    assertNear(motion.worldAt(far, time), pose.toWorld(far.add(PLOT)));
                    assertNear(far.add(PLOT), pose.toHost(motion.worldAt(far, time)));
                }
                assertEquals(poses.before().pivot(), poses.now().pivot());
                Vec3 from = motion.worldAt(far, 0.0);
                assertTrue(from.distanceTo(motion.worldAt(far, 1.0)) <= motion.reach(new AABB(from, from)) + 1.0e-6, "reach");
            }
        }
    }

    @Test
    void aBoxThatOnlySharesAFaceTouches() {
        Pose3d rests = new Pose3d(new Vector3d(100.0, 90.0, -50.0), new Quaterniond(), new Vector3d(), new Vector3d(1.0));
        var motion = new SubLevelAdapter.Motion(rests, rests, PLOT);
        AABB ship = new AABB(100, 90, -50, 104, 92, -48);
        assertTrue(motion.mayTouch(ship, new AABB(104, 90, -50, 105, 92, -48)));
        assertTrue(motion.mayTouch(ship, new AABB(104, 92, -48, 105, 93, -47)), "a corner is enough");
        assertFalse(motion.mayTouch(ship, new AABB(104.01, 90, -50, 105, 92, -48)));
    }

    @Test
    void aScaledShipHasNoPose() {
        Pose3d large = new Pose3d(new Vector3d(), new Quaterniond(), new Vector3d(), new Vector3d(1.5));
        assertNull(new SubLevelAdapter.Motion(large, large, PLOT).poses());
    }

    /** What a client asks of the pose it draws, also between two ticks in which the size changes. */
    @Test
    void onlyAShipOfItsOwnSizeIsTrueToSize() {
        Pose3d own = pose(5);
        Pose3d grown = new Pose3d(own.position(), own.orientation(), own.rotationPoint(), new Vector3d(1.0, 1.2, 1.0));
        assertTrue(SubLevelAdapter.isTrueToSize(own));
        assertTrue(SubLevelAdapter.isTrueToSize(pose(4).lerp(own, 0.3, new Pose3d())), "drawn between two ticks");
        assertFalse(SubLevelAdapter.isTrueToSize(grown), "one direction is enough");
        assertFalse(SubLevelAdapter.isTrueToSize(own.lerp(grown, 0.01, new Pose3d())), "from the first moment it grows");
        assertTrue(SubLevelAdapter.isTrueToSize(null, SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID), "the ground");
    }

    /** The middle of a shield moves on an arc: straight pieces stay close to it, and on the axis there is no arc. */
    @Test
    void onlyWhatSwingsAboutTheAxisIsCutIntoPieces() {
        var motion = new SubLevelAdapter.Motion(pose(5), pose(4), PLOT);
        assertEquals(1, motion.pieces(new Vec3(0.0, 40.0, 0.0)));
        int pieces = motion.pieces(SHIELD);
        assertTrue(pieces > 5 && pieces < 20, "pieces: " + pieces);
        for (int i = 0; i < pieces; i++) {
            Vec3 straight = motion.worldAt(SHIELD, (double) i / pieces).lerp(motion.worldAt(SHIELD, (i + 1.0) / pieces), 0.5);
            double off = straight.distanceTo(motion.worldAt(SHIELD, (i + 0.5) / pieces));
            assertTrue(off < 0.011, "piece " + i + " is off by " + off);
        }
        // What the ship sees of a straight flight bends, but never by more than it says.
        Vec3 start = world(5, SHIELD).add(3.0, 1.0, 0.0);
        Vec3 end = start.add(-9.0, 2.0, 4.0);
        Vec3 seen = motion.localAt(start, 0.0).lerp(motion.localAt(end, 1.0), 0.5);
        double bend = seen.distanceTo(motion.localAt(start.lerp(end, 0.5), 0.5));
        assertTrue(bend > 1.0 && bend < motion.bulge(start, end), bend + " against " + motion.bulge(start, end));
    }

    @Test
    void theGroundRests() {
        var ground = new SubLevelAdapter.Motion(null, null, Vec3.ZERO);
        assertEquals(SHIELD, ground.localAt(SHIELD, 0.4));
        assertEquals(SHIELD, ground.worldAt(SHIELD, 0.7));
        assertEquals(1, ground.pieces(SHIELD));
        assertEquals(0.0, ground.bulge(Vec3.ZERO, SHIELD));
    }

    /** For tests of other packages: a ship that drifts and turns by so much in a tick about the block at its middle. */
    public static SubLevelAdapter.Motion turning(double degrees, Vec3 drift) {
        Vector3d middle = new Vector3d(PLOT.x + 0.5, PLOT.y + 0.5, PLOT.z + 0.5);
        Pose3d before = new Pose3d(new Vector3d(-drift.x, -drift.y, -drift.z), new Quaterniond(), middle, new Vector3d(1.0));
        Pose3d now = new Pose3d(new Vector3d(), new Quaterniond().rotateY(Math.toRadians(degrees)), middle, new Vector3d(1.0));
        return new SubLevelAdapter.Motion(now, before, PLOT);
    }
}
