package dev.projectneutron.neutron.client;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MissileHitEffectsTest {
    @AfterEach
    void cleanup() {
        MissileHitEffects.clear();
    }

    @Test
    void pieceTableCoversAllKindsAndSampleDrivesBirthPeakAndExpiry() {
        assertEquals(9, MissileHitEffects.TABLE.size());
        for (MissileHitEffects.PieceSpec spec : MissileHitEffects.SPECS) {
            assertTrue(MissileHitEffects.TABLE.containsKey(spec.kind()));
            assertTrue(spec.count() >= 1, spec.kind());
            assertTrue(spec.lifeTicks() >= 1, spec.kind());
            assertTrue(spec.riseTicks() >= 0 && spec.riseTicks() < spec.lifeTicks(), spec.kind());
            assertTrue(spec.sizeStart() > 0.0f && spec.sizeEnd() > 0.0f, spec.kind());
            assertTrue(spec.speedMin() >= 0.0f && spec.speedMax() >= spec.speedMin(), spec.kind());
            assertTrue(spec.drag() >= 0.0f && spec.drag() < 1.0f, spec.kind());
            assertTrue(spec.gravity() >= 0.0f, spec.kind());
            assertTrue(spec.alphaStart() > 0.0f && spec.alphaStart() <= 1.0f, spec.kind());
            assertTrue(spec.alphaEnd() >= 0.0f && spec.alphaEnd() <= 1.0f, spec.kind());

            MissileHitEffects.Sample birth = MissileHitEffects.sample(spec, 0.0f);
            assertEquals(spec.sizeStart(), birth.size(), 1e-4f, spec.kind() + " birth size");
            MissileHitEffects.Sample expiry = MissileHitEffects.sample(spec, spec.lifeTicks());
            assertEquals(spec.sizeEnd(), expiry.size(), 1e-4f, spec.kind() + " expiry size");
            assertEquals(spec.alphaEnd(), expiry.alpha(), 1e-4f, spec.kind() + " expiry alpha");
            if (spec.riseTicks() > 0) {
                MissileHitEffects.Sample peak = MissileHitEffects.sample(spec, spec.riseTicks());
                assertEquals(spec.alphaStart(), peak.alpha(), 1e-4f, spec.kind() + " peak alpha");
                assertTrue(peak.size() > birth.size(), spec.kind() + " grows from birth to peak");
            }
        }
        assertEquals(12, MissileHitEffects.CRYSTAL_SPLINTERS_CYAN.count() + MissileHitEffects.CRYSTAL_SPLINTERS_GOLD.count());
        assertEquals(2, MissileHitEffects.STAR_FACETS.riseTicks());
        assertEquals(12, MissileHitEffects.STAR_FACETS.lifeTicks());
        assertEquals(1, MissileHitEffects.WALL_RING.count());
        assertTrue(MissileHitEffects.CRYSTAL_SPLINTERS_CYAN.lifeTicks() < 20);
        assertTrue(MissileHitEffects.LINGERING_TRAIL.lifeTicks() >= 10 && MissileHitEffects.LINGERING_TRAIL.lifeTicks() <= 15);
    }

    @Test
    void productionTickOrderPreservesFirstFrameAgeZeroThroughPeakAndExpiry() {
        Deque<Vec3> trail = new ArrayDeque<>();
        trail.addLast(new Vec3(10, -50, 0));
        trail.addLast(new Vec3(30, -52, 0));

        // Matches ShellRenderer.onTick: advance existing queues first, then spawn new burst + lingering trail.
        MissileHitEffects.tick();
        MissileHitEffects.spawnIgnition(new Vec3(1, 2, 3));
        MissileHitEffects.spawnBurstAtGround(new Vec3(54, -55, 0), new Vec3(-1, 0, 0), -59.0);
        MissileHitEffects.keepTrail(trail, new Vec3(54, -55, 0));

        assertEquals(0, MissileHitEffects.newestBurstAge(), "burst must render at age 0 on its first frame");
        assertEquals(0, MissileHitEffects.newestTrailAge(), "lingering trail must render at age 0 on its first frame");

        // Advance 2 ticks to exact peak of the crystal star.
        MissileHitEffects.tick();
        MissileHitEffects.tick();
        assertEquals(2, MissileHitEffects.newestBurstAge());
        assertEquals(MissileHitEffects.STAR_FACETS.alphaStart(),
            MissileHitEffects.sample(MissileHitEffects.STAR_FACETS, MissileHitEffects.newestBurstAge()).alpha(), 1e-4f);

        // Trail stays alive at age 12 (13th visible tick: 0..12) and expires on the 13th tick.
        for (int i = 2; i < MissileHitEffects.LINGERING_TRAIL.lifeTicks() - 1; i++) {
            MissileHitEffects.tick();
        }
        assertEquals(1, MissileHitEffects.activeTrailCount());
        assertEquals(12, MissileHitEffects.newestTrailAge());
        MissileHitEffects.tick();
        assertEquals(0, MissileHitEffects.activeTrailCount());

        // Burst stays alive through age 16 and expires at 17.
        for (int i = MissileHitEffects.LINGERING_TRAIL.lifeTicks(); i < MissileHitEffects.CRYSTAL_SPLINTERS_CYAN.lifeTicks() - 1; i++) {
            MissileHitEffects.tick();
        }
        assertEquals(1, MissileHitEffects.activeBurstCount());
        MissileHitEffects.tick();
        assertEquals(0, MissileHitEffects.activeBurstCount());
        assertFalse(MissileHitEffects.hasActive());
    }

    @Test
    void undersideHitProbesBelowCeilingAndShowsAllTwelveSplinters() {
        // Ceiling block occupies y=64..65, floor occupies y=54..55; missile hits underside at y=64.0 facing DOWN.
        Vec3 hitAt = new Vec3(10.5, 64.0, 10.5);
        Vec3 down = new Vec3(0.0, -1.0, 0.0);
        Vec3 probe = hitAt.add(down.scale(0.35));
        double floorY = MissileHitEffects.findFloorBelow(probe.x, Math.min(hitAt.y, probe.y), probe.z, (x, y, z) -> {
            if (y == 64) {
                return 65.0; // struck ceiling block
            }
            if (y == 54) {
                return 55.0; // real floor below
            }
            return Double.NaN;
        });
        assertEquals(55.0, floorY, 1e-6, "floor scan must ignore the struck ceiling block and find the floor at y=55");

        MissileHitEffects.spawnBurstAtGround(hitAt, down, floorY);
        assertEquals(12, MissileHitEffects.visibleSplintersAt(0.0f));
        assertEquals(12, MissileHitEffects.visibleSplintersAt(2.0f));
        assertEquals(12, MissileHitEffects.visibleSplintersAt(5.0f));
    }

    @Test
    void openAirBurstHasNoInventedFloorAndDoesNotCutOffFallingSplinters() {
        double floorY = MissileHitEffects.findFloorBelow(0.0, 120.0, 0.0, (x, y, z) -> Double.NaN);
        assertTrue(Double.isNaN(floorY), "open-air burst must not invent a phantom floor");

        MissileHitEffects.spawnBurstAtGround(new Vec3(0.0, 120.0, 0.0), new Vec3(-1.0, 0.0, 0.0), floorY);
        assertTrue(Double.isNaN(MissileHitEffects.newestBurstGroundY()));
        assertEquals(12, MissileHitEffects.visibleSplintersAt(0.0f));
        assertEquals(12, MissileHitEffects.visibleSplintersAt(10.0f));
        assertEquals(12, MissileHitEffects.visibleSplintersAt(16.0f));
    }

    @Test
    void clearEmptiesAllQueuesAndCapsPreventUnboundedGrowth() {
        Deque<Vec3> trail = new ArrayDeque<>();
        trail.addLast(new Vec3(0, 0, 0));
        for (int i = 0; i < 200; i++) {
            MissileHitEffects.spawnIgnition(new Vec3(i, 0, 0));
            MissileHitEffects.spawnBurstAtGround(new Vec3(i, 5, 0), new Vec3(-1, 0, 0), 0.0);
            MissileHitEffects.keepTrail(trail, new Vec3(i + 1, 0, 0));
        }
        assertEquals(MissileHitEffects.MAX_ACTIVE_PER_KIND, MissileHitEffects.activeIgnitionCount());
        assertEquals(MissileHitEffects.MAX_ACTIVE_PER_KIND, MissileHitEffects.activeBurstCount());
        assertEquals(MissileHitEffects.MAX_ACTIVE_PER_KIND, MissileHitEffects.activeTrailCount());

        MissileHitEffects.clear();
        assertFalse(MissileHitEffects.hasActive());
        assertEquals(0, MissileHitEffects.activeIgnitionCount());
        assertEquals(0, MissileHitEffects.activeBurstCount());
        assertEquals(0, MissileHitEffects.activeTrailCount());
    }

    @Test
    void dominantFaceNormalOpposesIncomingHeading() {
        assertEquals(new Vec3(-1, 0, 0), MissileHitEffects.dominantFaceNormal(new Vec3(10, -2, 1)));
        assertEquals(new Vec3(1, 0, 0), MissileHitEffects.dominantFaceNormal(new Vec3(-8, 1, -2)));
        assertEquals(new Vec3(0, 1, 0), MissileHitEffects.dominantFaceNormal(new Vec3(1, -12, 2)));
        assertEquals(new Vec3(0, -1, 0), MissileHitEffects.dominantFaceNormal(new Vec3(1, 9, -2)));
        assertEquals(new Vec3(0, 0, -1), MissileHitEffects.dominantFaceNormal(new Vec3(1, -2, 11)));
        assertEquals(new Vec3(0, 0, 1), MissileHitEffects.dominantFaceNormal(new Vec3(-1, 2, -11)));
        assertEquals(new Vec3(0, 1, 0), MissileHitEffects.dominantFaceNormal(Vec3.ZERO));
    }
}
