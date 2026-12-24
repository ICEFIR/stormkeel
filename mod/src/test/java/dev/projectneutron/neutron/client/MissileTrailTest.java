package dev.projectneutron.neutron.client;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class MissileTrailTest {
    private static final List<Vec3> STRAIGHT = List.of(new Vec3(0, 0, 0), new Vec3(1, 0, 0), new Vec3(2, 0, 0));

    private static void neverTurnsBack(List<Vec3> points) {
        for (int i = 2; i < points.size(); i++) {
            Vec3 before = points.get(i - 1).subtract(points.get(i - 2)), after = points.get(i).subtract(points.get(i - 1));
            assertTrue(before.dot(after) > 0, "at " + i + " of " + points);
        }
    }

    @Test
    void whileItBurnsTheTrailEndsAtTheMissile() {
        for (double partial : new double[] {0, 0.25, 0.5, 1}) {
            Vec3 tail = STRAIGHT.get(1).lerp(STRAIGHT.get(2), partial);
            List<Vec3> points = MissileRenderer.trailTo(STRAIGHT, tail, true);
            assertEquals(tail, points.getLast());
            assertEquals(partial == 0 ? 2 : 3, points.size(), "no place twice at " + partial);
            neverTurnsBack(points);
        }
    }

    @Test
    void inATurnToo() {
        List<Vec3> turn = List.of(new Vec3(0, 0, 0), new Vec3(0, 1, 0), new Vec3(0.4, 1.9, 0), new Vec3(1.2, 2.5, 0));
        for (double partial : new double[] {0, 0.5, 1}) {
            neverTurnsBack(MissileRenderer.trailTo(turn, turn.get(2).lerp(turn.get(3), partial), true));
        }
    }

    @Test
    void afterBurnoutNothingIsLost() {
        Vec3 tail = new Vec3(3.5, 0, 0);
        assertEquals(List.of(STRAIGHT.get(0), STRAIGHT.get(1), STRAIGHT.get(2), tail), MissileRenderer.trailTo(STRAIGHT, tail, false));
    }

    @Test
    void whatIsKeptStaysAsItIs() {
        assertEquals(1, MissileRenderer.trailTo(List.of(Vec3.ZERO), new Vec3(1, 0, 0), true).size());
        assertEquals(3, STRAIGHT.size());
    }
}
