package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.compat.ShipPose;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shots at the shield of a ship that turns, decided by Rust. The shield is a ball of 7.5 blocks. */
class ShieldWayTest {
    private static final double RADIUS = 7.5;
    private static final ShieldBody BALL = ShieldBody.ball(RADIUS);
    private static final Vec3 ON_AXIS = new Vec3(0.5, 0.5, 0.5);

    /** A ship that drifts and turns by so much in a tick about the block at its middle. */
    private static ShipMotion turning(double degrees, Vec3 drift) {
        return new ShipMotion(new ShipPose(drift.scale(-1.0), new Quaterniond(), ON_AXIS), new ShipPose(Vec3.ZERO, new Quaterniond().rotateY(Math.toRadians(degrees)), ON_AXIS));
    }

    /** What Rust says of this flight, or null if it meets nothing. */
    private static NativeSimBridge.SimEvent decide(Vec3[] seen) {
        return decide(seen, BALL);
    }

    private static NativeSimBridge.SimEvent decide(Vec3[] seen, ShieldBody body) {
        try (NativeSimBridge bridge = new NativeSimBridge(8192, 8192)) {
            ShieldCommands out = bridge.shields();
            out.place(1, 1, true, BlockPos.ZERO, ShieldSource.Maker.PROJECTOR, NativeSimBridge.SHIELD_TYPE_BALANCED_HEX);
            out.restore(1, 1.0f, 1.0f, 0.0f, 0.0f, false);
            if (!body.isBall()) {
                out.body(1, body);
            }
            out.shot(0, NativeSimBridge.DMG_KINETIC_AP, 5.0f, 1.0f);
            int pieces = seen.length - 1;
            for (int i = 0; i < pieces; i++) {
                out.part((float) i / pieces, (float) (i + 1) / pieces);
                out.path(1, seen[i], seen[i + 1]);
            }
            bridge.stepTick(1L, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
            NativeSimBridge.SimEvent first = bridge.readEvent(0);
            return first.opcode() == NativeSimBridge.EVT_SHIELD_HIT ? first : null;
        }
    }

    /** A shield on the axis only spins. What stays outside of it is no hit, though the ship sees it cut the corner. */
    @Test
    void aNearMissStaysAMissHoweverFastTheShipTurns() {
        ShipMotion motion = turning(10.0, Vec3.ZERO);
        Vec3 start = motion.worldAt(ON_AXIS, 0.0).add(7.51, 0.0, 0.0);
        Vec3 end = start.add(0.001, 0.0, 0.0);
        // The straight line in the eyes of the ship goes through the shield.
        double nearest = motion.onShipAt(start, 0.0).lerp(motion.onShipAt(end, 1.0), 0.5).distanceTo(ON_AXIS);
        assertTrue(nearest < RADIUS, "the ship would see it at " + nearest);
        Vec3[] seen = ShieldWay.seen(motion, BALL, ON_AXIS, start, end);
        assertEquals(2, seen.length);
        assertNull(decide(seen));
        assertEquals(Double.POSITIVE_INFINITY, ShieldWay.entry(seen, BALL));
        assertNotNull(decide(ShieldWay.seen(motion, BALL, ON_AXIS, start, start.add(-0.02, 0.0, 0.0))));
    }

    /** Far from the axis the shield swings against a shot that hangs still, and also when it only brushes it on the arc. */
    @Test
    void aShieldThatSwingsMeetsWhatHangsInItsWay() {
        ShipMotion motion = turning(30.0, new Vec3(0.2, 0.0, 0.0));
        Vec3 shield = new Vec3(40.5, 0.5, 0.5);
        Vec3 middle = motion.worldAt(ON_AXIS, 0.5);
        Vec3 halfWay = motion.worldAt(shield, 0.5);
        Vec3 outward = halfWay.subtract(middle).normalize();
        for (double gap : new double[] {-0.03, 0.03}) {
            // It is touched only at the outermost point of the arc, which a straight way would miss by more than a block.
            Vec3 shot = halfWay.add(outward.scale(RADIUS + gap));
            NativeSimBridge.SimEvent hit = decide(ShieldWay.seen(motion, BALL, shield, shot, shot));
            assertEquals(gap < 0.0, hit != null, "gap " + gap);
            if (hit != null) {
                assertEquals(0.5, hit.shieldHitTime(), 0.1);
            }
        }
        Vec3 ahead = motion.worldAt(shield, 1.0);
        Vec3[] seen = ShieldWay.seen(motion, BALL, shield, ahead, ahead);
        NativeSimBridge.SimEvent hit = decide(seen);
        assertNotNull(hit);
        assertEquals(ShieldWay.entry(seen, BALL), hit.shieldHitTime(), 1.0e-5);
        // Where it was hit lies on the shield as it stood at that moment.
        Vec3 at = ShieldWay.at(seen, hit.shieldHitTime());
        assertEquals(RADIUS, at.length(), 1.0e-3);
        assertTrue(at.distanceTo(new Vec3(hit.posX() - 0.5, hit.posY() - 0.5, hit.posZ() - 0.5)) < 1.0e-3);
    }

    /** A shot that waits before the shield still comes in, also if it only grazes it. Moved outwards it would pass. */
    @Test
    void whoWaitsBeforeAShieldComesInOnTheSameLine() {
        for (double aside : new double[] {0.0, 5.0, 7.49, 7.4999}) {
            Vec3[] seen = {new Vec3(-5.0, 0.0, aside).add(aside < 7.0 ? new Vec3(-5.0, 0.0, 0.0) : Vec3.ZERO), new Vec3(5.0, 0.0, aside)};
            Vec3 waits = ShieldWay.before(seen, ShieldWay.entry(seen, BALL), 0.02);
            assertTrue(waits.length() > RADIUS && waits.length() < RADIUS + 0.03, "it waits " + waits.length() + " from the middle");
            assertNotNull(decide(new Vec3[] {waits, waits.add(8.0, 0.0, 0.0)}), "aside: " + aside);
        }
    }

    /** A long shield turns with its ship. Where Rust says it was hit is on her shield, whatever the ship does in that tick. */
    @Test
    void aShotMeetsALongShieldAsItStandsAtThatMoment() {
        ShieldBody oval = new ShieldBody(new Vec3(4.0, 2.0, 0.0), new Vec3(60.0, 14.0, 20.0), List.of());
        ShieldBody stone = ShieldBody.stone(new Vec3(4.0, 2.0, 0.0), new Vec3(60.0, 14.0, 20.0), List.of(new ShieldBody.Face(new Vec3(1.0, 1.0, 0.0).normalize(), 40.0)));
        Random random = new Random(4);
        int hits = 0;
        for (int run = 0; run < 400; run++) {
            ShipMotion motion = turning(random.nextDouble(-12.0, 12.0), new Vec3(0.3, 0.1, 0.0));
            ShieldBody body = run % 2 == 0 ? oval : stone;
            Vec3 start = new Vec3(random.nextDouble(-90.0, 90.0), random.nextDouble(-40.0, 40.0), random.nextDouble(-60.0, 60.0));
            Vec3 end = new Vec3(random.nextDouble(-50.0, 50.0), random.nextDouble(-10.0, 10.0), random.nextDouble(-15.0, 15.0));
            // Slowly, step by step, with the ship where she is at each of them.
            double first = Double.POSITIVE_INFINITY;
            for (int i = 0; i <= 4000 && first > 1.0; i++) {
                double time = i / 4000.0;
                if (body.holds(motion.onShipAt(start.lerp(end, time), time).subtract(ON_AXIS))) {
                    first = time;
                }
            }
            Vec3[] seen = ShieldWay.seen(motion, body, ON_AXIS, start, end);
            NativeSimBridge.SimEvent hit = decide(seen, body);
            assertEquals(first > 0.0 && first <= 1.0, hit != null, "run " + run + ": " + first);
            if (hit != null) {
                hits++;
                assertEquals(first, hit.shieldHitTime(), 2.0e-3);
                assertEquals(ShieldWay.entry(seen, body), hit.shieldHitTime(), 1.0e-5);
                Vec3 at = new Vec3(hit.posX() - 0.5, hit.posY() - 0.5, hit.posZ() - 0.5);
                assertEquals(0.0, body.gap(at), 0.01);
                assertTrue(ShieldWay.inWorld(motion, body, ON_AXIS, at, hit.shieldHitTime()).distanceTo(start.lerp(end, hit.shieldHitTime())) < 0.02);
            }
        }
        assertTrue(hits > 150, hits + " hits prove little");
    }
}
