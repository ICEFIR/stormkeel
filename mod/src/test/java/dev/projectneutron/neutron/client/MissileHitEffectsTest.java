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
    void pieceTableCoversAllKindsWithValidPhysicalValues() {
        assertEquals(8, MissileHitEffects.TABLE.size());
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
        }
        assertEquals(2, MissileHitEffects.STAR_FACETS.riseTicks());
        assertEquals(12, MissileHitEffects.STAR_FACETS.lifeTicks());
        assertEquals(1, MissileHitEffects.WALL_RING.count());
        assertTrue(MissileHitEffects.CRYSTAL_SPLINTERS.lifeTicks() < 20, "splinters must expire in under one second");
        assertTrue(MissileHitEffects.LINGERING_TRAIL.lifeTicks() >= 10 && MissileHitEffects.LINGERING_TRAIL.lifeTicks() <= 15);
    }

    @Test
    void burstIgnitionAndTrailExpireAfterTheirLifeTicks() {
        MissileHitEffects.spawnIgnition(new Vec3(1, 2, 3));
        MissileHitEffects.spawnBurstAtGround(new Vec3(54, -55, 0), new Vec3(-1, 0, 0), -59.0);
        Deque<Vec3> trail = new ArrayDeque<>();
        trail.addLast(new Vec3(10, -50, 0));
        trail.addLast(new Vec3(30, -52, 0));
        MissileHitEffects.keepTrail(trail, new Vec3(54, -55, 0));

        assertTrue(MissileHitEffects.hasActive());
        assertEquals(1, MissileHitEffects.activeIgnitionCount());
        assertEquals(1, MissileHitEffects.activeBurstCount());
        assertEquals(1, MissileHitEffects.activeTrailCount());

        for (int i = 0; i < MissileHitEffects.IGNITION_FLARE.lifeTicks(); i++) {
            MissileHitEffects.tick();
        }
        assertEquals(0, MissileHitEffects.activeIgnitionCount());
        assertEquals(1, MissileHitEffects.activeTrailCount());
        assertEquals(1, MissileHitEffects.activeBurstCount());

        for (int i = MissileHitEffects.IGNITION_FLARE.lifeTicks(); i < MissileHitEffects.LINGERING_TRAIL.lifeTicks(); i++) {
            MissileHitEffects.tick();
        }
        assertEquals(0, MissileHitEffects.activeTrailCount());
        assertEquals(1, MissileHitEffects.activeBurstCount());

        for (int i = MissileHitEffects.LINGERING_TRAIL.lifeTicks(); i < MissileHitEffects.CRYSTAL_SPLINTERS.lifeTicks(); i++) {
            MissileHitEffects.tick();
        }
        assertEquals(0, MissileHitEffects.activeBurstCount());
        assertFalse(MissileHitEffects.hasActive());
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
