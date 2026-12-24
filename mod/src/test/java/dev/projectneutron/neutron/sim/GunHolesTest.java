package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which blocks go around the way of a round. */
class GunHolesTest {
    private static final int LIGHT = 1;
    private static final int STEEL = 2;
    private static final GunHoles GREAT = GunHoles.of(2);

    private static Set<BlockPos> gone(List<GunHoles.Around> all, int material) {
        return all.stream().filter(a -> a.goes(material)).map(GunHoles.Around::block).collect(Collectors.toSet());
    }

    private static int wide(Set<BlockPos> blocks, ToIntFunction<BlockPos> along) {
        var all = blocks.stream().mapToInt(along).summaryStatistics();
        return all.getMax() - all.getMin() + 1;
    }

    @Test
    void aDeckGunDrillsOneBlockAndAGreatGunMore() {
        assertEquals(new GunHoles(1.0, 0.0), GunHoles.of(1));
        assertTrue(GREAT.bore() > 2.0 && GREAT.blast() > 4.0);
        assertEquals(1.0, GunHoles.of(99).bore(), "one that is in no table drills no more than its way");
    }

    /** Five to seven blocks wide in light hull, less in steel, and never quite round. */
    @Test
    void aBallIsRoughAndSmallerInSteel() {
        for (Vec3 middle : List.of(new Vec3(0.5, 60.5, 0.5), new Vec3(-300.9, 12.1, 77.0), new Vec3(1.0e6, 200.4, -5.2))) {
            List<GunHoles.Around> all = GunHoles.ball(middle, GREAT.blast());
            Set<BlockPos> light = gone(all, LIGHT);
            Set<BlockPos> steel = gone(all, STEEL);
            for (ToIntFunction<BlockPos> along : List.<ToIntFunction<BlockPos>>of(BlockPos::getX, BlockPos::getY, BlockPos::getZ)) {
                assertTrue(wide(light, along) >= 5 && wide(light, along) <= 7, "light " + wide(light, along));
                assertTrue(wide(steel, along) >= 2 && wide(steel, along) <= 5, "steel " + wide(steel, along));
            }
            assertTrue(light.containsAll(steel) && light.size() > 2 * steel.size(), light.size() + ", " + steel.size());
            assertTrue(light.contains(BlockPos.containing(middle)));
            assertEquals(light, gone(GunHoles.ball(middle, GREAT.blast()), LIGHT), "the same shot leaves the same hole");
            // From the middle outwards.
            for (int i = 1; i < all.size(); i++) {
                assertTrue(all.get(i - 1).share() <= all.get(i).share());
            }
            assertTrue(gone(all, 255).isEmpty(), "what is in no table stays");
            assertTrue(GunHoles.looksAt(GREAT.blast()) <= 1000, "so many places for one ball: " + GunHoles.looksAt(GREAT.blast()));
        }
    }

    /** The hole along the way is as wide everywhere, and only in the layer of the block that was hit. */
    @Test
    void aBoreTakesTheLayerAroundItsWay() {
        BlockPos hit = new BlockPos(10, 60, -3);
        for (Vec3 way : List.of(new Vec3(5, 0, 0), new Vec3(0, -3, 0), new Vec3(0, 0, -9))) {
            Vec3 on = Vec3.atCenterOf(hit);
            Set<BlockPos> gone = gone(GunHoles.beside(hit, on, way, GREAT.bore()), LIGHT);
            assertFalse(gone.contains(hit), "that one goes by itself");
            assertTrue(gone.size() >= 3 && gone.size() <= 8, gone::toString);
            Vec3 along = way.normalize();
            assertTrue(gone.stream().allMatch(at -> Math.abs(Vec3.atCenterOf(at).subtract(on).dot(along)) < 0.01), gone::toString);
            assertTrue(gone.stream().allMatch(at -> at.distManhattan(hit) <= 2), gone::toString);
        }
        assertTrue(GunHoles.beside(hit, Vec3.atCenterOf(hit), new Vec3(1, 1, 0), GREAT.bore()).size() > 3, "also on a slant");
    }
}
