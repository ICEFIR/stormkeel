package dev.projectneutron.ships;

import dev.projectneutron.ships.ShipMark.Way;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The part of a look that is searched for blocks of a hull. */
class ShipMarkTest {
    private static final AABB HULL = new AABB(0, 0, 0, 32, 4, 100);

    @Test
    void theWholeHullIsSearchedWhereverTheLookEnds() {
        for (double end : new double[] {99.5, 100, 100 + 1.0E-9, 100.5, 101, 101 + 1.0E-9, 300}) {
            Way way = Way.past(HULL, new Vec3(0.5, 1.5, -412), new Vec3(0.5, 1.5, end));
            assertNotNull(way, "" + end);
            assertEquals(-1, way.from().z, 1.0E-6);
            assertTrue(way.to().z >= Math.min(end, 100) && way.to().z <= 101.01, end + " gives " + way);
        }
    }

    @Test
    void aLookThatBeginsOrEndsInsideStaysThere() {
        Vec3 inside = new Vec3(5, 2, 50);
        assertEquals(inside, Way.past(HULL, inside, new Vec3(5, 2, 300)).from());
        assertEquals(inside, Way.past(HULL, new Vec3(5, 2, -300), inside).to());
    }

    @Test
    void whatPassesByMeetsNothing() {
        assertNull(Way.past(HULL, new Vec3(-5, 2, -10), new Vec3(-5, 2, 200)));
        assertNull(Way.past(HULL, new Vec3(5, 2, -50), new Vec3(5, 2, -10)));
    }
}
