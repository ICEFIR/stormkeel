package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NearShieldsTest {
    private static final ShieldBody BALL = ShieldBody.ball(7.5);

    private static Vec3[] at(double x) {
        return new Vec3[] {new Vec3(-x, 0.0, 0.0), new Vec3(40.0 - x, 0.0, 0.0)};
    }

    /** As many shields as a server can hold, all on one way: never too many commands, and none left out up to the share it says. */
    @Test
    void aWayWithEveryShieldThereIsStillGoesOn() {
        NearShields near = new NearShields(512);
        near.clear();
        for (int i = 0; i < 4096; i++) {
            near.add(i, BALL, at(10.0 + 25.0 * i / 4096.0));
        }
        double to = near.choose(1.0);
        assertEquals(512, near.commands());
        assertEquals(256, near.all().size());
        assertTrue(to > 0.0 && to < 1.0, "it must get on, but only as far as it has looked: " + to);
        // The first one left out is met later than that, by its true radius.
        assertTrue(ShieldWay.entry(at(10.0 + 25.0 * 256 / 4096.0), BALL) >= to);
        assertTrue(near.all().stream().allMatch(shield -> shield.id() < 256));
    }

    @Test
    void whatIsBehindOrBesideDoesNotCount() {
        NearShields near = new NearShields(512);
        near.clear();
        near.add(1, BALL, at(60.0));
        near.add(2, BALL, new Vec3[] {new Vec3(-20.0, 9.0, 0.0), new Vec3(20.0, 9.0, 0.0)});
        near.add(3, BALL, at(30.0));
        near.add(4, BALL, at(20.0));
        assertEquals(0.4, near.choose(0.4));
        assertEquals(4, near.all().getFirst().id());
        assertEquals(1, near.all().size());
    }

    /** Each counts by its own size: passing 8 blocks beside them, a round meets the wing's wider one and not the projector's. */
    @Test
    void eachShieldCountsByItsOwnRadius() {
        Vec3[] beside = {new Vec3(-20.0, 8.6, 0.0), new Vec3(20.0, 8.6, 0.0)};
        NearShields near = new NearShields(512);
        near.clear();
        near.add(1, BALL, beside);
        near.add(2, ShieldBody.ball(9.0), beside);
        near.choose(1.0);
        assertEquals(1, near.all().size());
        assertEquals(2, near.all().getFirst().id());
    }

    /** A long body with flat faces counts by its own shape: a round that passes over her deck is not near it, though a ball round her would hold it. */
    @Test
    void aBodyWithFlatFacesCountsByItsOwnShape() {
        ShieldBody gem = ShieldBody.ofSheets(Vec3.ZERO, new Vec3(112, 35.25, 43.5));
        NearShields near = new NearShields(512);
        near.clear();
        near.add(1, gem, new Vec3[] {new Vec3(-60.0, 60.0, 0.0), new Vec3(60.0, 60.0, 0.0)});
        near.add(2, gem, new Vec3[] {new Vec3(0.0, 0.0, 200.0), new Vec3(0.0, 0.0, 0.0)});
        near.choose(1.0);
        assertEquals(java.util.List.of(2), near.all().stream().map(NearShields.Near::id).toList());
        assertEquals(156.0 / 200.0, near.all().getFirst().from(), 1.0e-9);
    }

    /** More at the very beginning than there is room for: then there is no way on. */
    @Test
    void tooManyAtOnePlaceAreToldApart() {
        NearShields near = new NearShields(512);
        near.clear();
        for (int i = 0; i < 300; i++) {
            near.add(i, BALL, at(7.6));
        }
        assertTrue(near.choose(1.0) < 0.0);
    }

    /** Never later than the shield is really met, also on a way in several pieces. */
    @Test
    void itReachesAShieldNoLaterThanTheShot() {
        Random random = new Random(8);
        int met = 0;
        for (int run = 0; run < 20_000; run++) {
            Vec3[] seen = new Vec3[2 + random.nextInt(3)];
            for (int i = 0; i < seen.length; i++) {
                seen[i] = new Vec3(random.nextDouble(-15.0, 15.0), random.nextDouble(-15.0, 15.0), random.nextDouble(-15.0, 15.0));
            }
            double entry = ShieldWay.entry(seen, BALL);
            if (entry <= 1.0) {
                met++;
                assertTrue(NearShields.reaches(seen, BALL.grown(0.5)) <= entry + 1.0e-9);
            }
        }
        assertTrue(met > 3000);
    }
}
