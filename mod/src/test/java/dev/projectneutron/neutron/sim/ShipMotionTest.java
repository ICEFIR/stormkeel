package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.compat.ShipPose;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ShipMotionTest {
    /** Blocks of a ship may lie so far out in its level. */
    private static final Vec3 MIDDLE = new Vec3(20_480_128.5, 64.5, 20_481_152.5);

    private static Vec3 some(Random random, double most) {
        return new Vec3(random.nextDouble(-most, most), random.nextDouble(-most, most), random.nextDouble(-most, most));
    }

    private static ShipMotion some(Random random) {
        Quaterniond before = new Quaterniond().rotateXYZ(random.nextDouble(6.0), random.nextDouble(6.0), random.nextDouble(6.0));
        Quaterniond turn = new Quaterniond().rotateXYZ(random.nextDouble(-0.4, 0.4), random.nextDouble(-0.4, 0.4), random.nextDouble(-0.4, 0.4));
        Vec3 at = some(random, 500.0);
        return new ShipMotion(new ShipPose(at, before, MIDDLE), new ShipPose(at.add(some(random, 4.0)), new Quaterniond(before).mul(turn), MIDDLE));
    }

    @Test
    void thePiecesStayCloseToTheArc() {
        Random random = new Random(7);
        for (int ship = 0; ship < 200; ship++) {
            ShipMotion motion = some(random);
            Vec3 point = MIDDLE.add(some(random, 120.0));
            int pieces = motion.pieces(point);
            for (int i = 0; i < pieces; i++) {
                Vec3 straight = motion.worldAt(point, (double) i / pieces).lerp(motion.worldAt(point, (i + 1.0) / pieces), 0.5);
                double off = straight.distanceTo(motion.worldAt(point, (i + 0.5) / pieces));
                assertTrue(off < 0.0101, "piece " + i + " of " + pieces + " is off by " + off);
            }
        }
    }

    /** What Rust is told is how her points really move, when the tick begins. */
    @Test
    void itsSpeedAndSpinMoveEveryPoint() {
        Random random = new Random(9);
        for (int ship = 0; ship < 200; ship++) {
            ShipMotion motion = some(random);
            Vec3 point = MIDDLE.add(some(random, 100.0));
            Vec3 at = motion.worldAt(point, 0.0);
            Vec3 inASecond = motion.worldAt(point, 1.0e-4).subtract(at).scale(20.0 / 1.0e-4);
            Vec3 told = motion.speed().add(motion.spin().cross(at.subtract(motion.middle())));
            assertTrue(told.distanceTo(inASecond) < 0.1 + 1.0e-3 * inASecond.length(), told + " against " + inASecond);
            Vec3 way = some(random, 1.0);
            assertTrue(motion.worldAt(point.add(way), 0.3).subtract(motion.worldAt(point, 0.3)).distanceTo(motion.worldWay(way, 0.3)) < 1.0e-6);
        }
    }

    /** A round from her turning point, while she turns by two degrees: it goes in on one way and out on another, and each hole lies across its own. */
    @Test
    void aHoleLiesAcrossTheWayOfItsMoment() {
        Vec3 from = new Vec3(3.0, 70.0, -8.0);
        for (double angle : new double[] {31.25, 33.0}) {
            Vec3 to = from.add(new Vec3(Math.cos(Math.toRadians(angle)), 0.0, Math.sin(Math.toRadians(angle))).scale(9.0));
            ShipMotion motion = new ShipMotion(new ShipPose(from, new Quaterniond(), MIDDLE), new ShipPose(from, new Quaterniond().rotateY(Math.toRadians(-2.0)), MIDDLE));
            for (double time : new double[] {0.0, 1.0}) {
                Vec3 way = motion.wayAt(from, to, time);
                // As far as she has turned, and once more as the round is by then so far from her turning point.
                assertEquals(angle - 4.0 * time, Math.toDegrees(Math.atan2(way.z, way.x)), 0.01);
                Vec3 at = motion.onShipAt(from.lerp(to, time), time);
                BlockPos block = BlockPos.containing(at);
                boolean beside = GunHoles.beside(block, Vec3.atCenterOf(block), way, 3.0).stream().anyMatch(around -> around.block().equals(block.south()));
                assertEquals(Math.sin(Math.toRadians(angle - 4.0 * time)) <= 0.5, beside, "at " + angle + " degrees and " + time);
            }
        }
        assertEquals(new Vec3(9.0, 0.0, 0.0), ShipMotion.REST.wayAt(from, from.add(9.0, 0.0, 0.0), 0.3));
        // One that flies along with her as fast as she does.
        ShipMotion along = new ShipMotion(new ShipPose(from, new Quaterniond(), MIDDLE), new ShipPose(from.add(9.0, 0.0, 0.0), new Quaterniond(), MIDDLE));
        assertTrue(along.wayAt(from, from.add(9.0, 0.0, 0.0), 0.5).distanceTo(new Vec3(9.0, 0.0, 0.0)) < 1.0e-6);
    }

    @Test
    void nothingBendsMoreThanItSays() {
        Random random = new Random(8);
        double tightest = 0.0;
        for (int ship = 0; ship < 500; ship++) {
            ShipMotion motion = some(random);
            Vec3 start = motion.worldAt(MIDDLE.add(some(random, 100.0)), 0.0);
            Vec3 end = start.add(some(random, 8.0));
            double most = motion.bulge(start, end);
            for (double time = 0.05; time < 1.0; time += 0.05) {
                Vec3 chord = motion.onShipAt(start, 0.0).lerp(motion.onShipAt(end, 1.0), time);
                double bend = chord.distanceTo(motion.onShipAt(start.lerp(end, time), time));
                assertTrue(bend <= most + 1.0e-6, bend + " against " + most);
                tightest = Math.max(tightest, bend / most);
            }
        }
        assertTrue(tightest > 0.5, "it says far too much: at best " + tightest);
    }

    /** The shields around the muzzle of a gun must fit into what its shell may look at, however the ship is whirled round. */
    @Test
    void aWhirlingShipCostsNoMoreThanItMay() {
        ShipPose still = new ShipPose(Vec3.ZERO, new Quaterniond(), MIDDLE);
        ShipMotion whirls = new ShipMotion(still, new ShipPose(Vec3.ZERO, new Quaterniond().rotateY(Math.PI * 0.999), MIDDLE));
        Vec3 point = MIDDLE.add(120.0, 0.0, 0.0);
        int pieces = whirls.pieces(point);
        assertEquals(ShipMotion.MOST_PIECES, pieces);
        assertTrue(3 * FlightCommands.forShield(pieces + 1) <= 512, "three shields at one place");
        Vec3 straight = whirls.worldAt(point, 0.0).lerp(whirls.worldAt(point, 1.0 / pieces), 0.5);
        assertTrue(straight.distanceTo(whirls.worldAt(point, 0.5 / pieces)) < 0.04);
    }

    @Test
    void whatOnlySpinsIsOnePieceAndTheGroundRests() {
        ShipPose still = new ShipPose(Vec3.ZERO, new Quaterniond(), MIDDLE);
        ShipMotion spins = new ShipMotion(still, new ShipPose(new Vec3(3.0, 0.0, 1.0), new Quaterniond().rotateY(0.3), MIDDLE));
        assertEquals(1, spins.pieces(MIDDLE.add(0.0, 40.0, 0.0)));
        assertTrue(spins.pieces(MIDDLE.add(40.0, 0.0, 0.0)) > 5);
        Vec3 point = new Vec3(5.0, 6.0, 7.0);
        assertEquals(point, ShipMotion.REST.worldAt(point, 0.4));
        assertEquals(point, ShipMotion.REST.onShipAt(point, 0.7));
        assertEquals(1, ShipMotion.REST.pieces(point));
        assertEquals(0.0, ShipMotion.REST.bulge(Vec3.ZERO, point));
    }
}
