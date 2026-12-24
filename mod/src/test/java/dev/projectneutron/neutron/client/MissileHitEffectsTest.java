package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.ryanhcode.sable.companion.math.Pose3d;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MissileHitEffectsTest {
    @AfterEach
    void cleanup() {
        MissileHitEffects.clear();
    }

    @Test
    void pieceTableCoversAllKindsAndSampleMatchesIntermediateDrawValues() {
        assertEquals(9, MissileHitEffects.TABLE.size());
        for (MissileHitEffects.PieceSpec spec : MissileHitEffects.SPECS) {
            assertTrue(MissileHitEffects.TABLE.containsKey(spec.kind()));
            assertTrue(spec.count() >= 1, spec.kind());
            assertTrue(spec.lifeTicks() >= 1, spec.kind());
            assertTrue(spec.riseTicks() >= 0 && spec.riseTicks() < spec.lifeTicks(), spec.kind());
            assertTrue(spec.sizeStart() > 0.0f && spec.sizeEnd() > 0.0f, spec.kind());
            assertTrue(spec.sizeCurve() > 0.0f, spec.kind());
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
        // Intermediate ring radius uses PieceSpec.sizeCurve (0.65) directly via sample().
        MissileHitEffects.Sample midRing = MissileHitEffects.sample(MissileHitEffects.WALL_RING, 6.0f);
        float expectedRingR = 0.55f + (4.90f - 0.55f) * (float) Math.pow(0.5, 0.65);
        assertEquals(expectedRingR, midRing.size(), 1e-4f);

        // Intermediate lingering trail vertex distinguishes spatial position (tail vs head) from age.
        MissileHitEffects.Sample headAtHalfLife = MissileHitEffects.sampleTrailVertex(1.0f, 6.5f, false);
        MissileHitEffects.Sample tailAtHalfLife = MissileHitEffects.sampleTrailVertex(0.2f, 6.5f, false);
        assertTrue(headAtHalfLife.size() > 0.25f && headAtHalfLife.size() < 0.34f);
        assertTrue(headAtHalfLife.alpha() > 0.0f && headAtHalfLife.alpha() < MissileHitEffects.LINGERING_TRAIL.alphaStart());
        assertEquals(0.0f, tailAtHalfLife.alpha(), 1e-5f, "tail behind tailCut must already be faded out at half-life");
        MissileHitEffects.Sample solidHead = MissileHitEffects.sampleTrailVertex(1.0f, 6.5f, true);
        assertTrue(solidHead.size() < headAtHalfLife.size(), "shader-pack solid trail tapers thinner as it ages");
    }

    @Test
    void shellRendererTickOrderPreservesFirstFrameAgeZeroThroughPeakAndExpiry() {
        Deque<Vec3> trail = new ArrayDeque<>();
        trail.addLast(new Vec3(10, -50, 0));
        trail.addLast(new Vec3(30, -52, 0));

        // Calls the exact production helper ShellRenderer.stepActiveTick so reversing production order fails this test.
        ShellRenderer.stepActiveTick(() -> {
            MissileHitEffects.spawnIgnition(new Vec3(1, 2, 3));
            MissileHitEffects.spawnBurstAtGround(new Vec3(54, -55, 0), new Vec3(-1, 0, 0), -59.0);
            MissileHitEffects.keepTrail(trail, new Vec3(54, -55, 0));
        });

        assertEquals(0, MissileHitEffects.newestBurstAge(), "burst must render at age 0 on its first frame");
        assertEquals(0, MissileHitEffects.newestTrailAge(), "lingering trail must render at age 0 on its first frame");

        ShellRenderer.stepActiveTick(() -> {});
        ShellRenderer.stepActiveTick(() -> {});
        assertEquals(2, MissileHitEffects.newestBurstAge());
        assertEquals(MissileHitEffects.STAR_FACETS.alphaStart(),
            MissileHitEffects.sample(MissileHitEffects.STAR_FACETS, MissileHitEffects.newestBurstAge()).alpha(), 1e-4f);

        for (int i = 2; i < MissileHitEffects.LINGERING_TRAIL.lifeTicks() - 1; i++) {
            ShellRenderer.stepActiveTick(() -> {});
        }
        assertEquals(1, MissileHitEffects.activeTrailCount());
        assertEquals(12, MissileHitEffects.newestTrailAge());
        ShellRenderer.stepActiveTick(() -> {});
        assertEquals(0, MissileHitEffects.activeTrailCount());

        for (int i = MissileHitEffects.LINGERING_TRAIL.lifeTicks(); i < MissileHitEffects.CRYSTAL_SPLINTERS_CYAN.lifeTicks() - 1; i++) {
            ShellRenderer.stepActiveTick(() -> {});
        }
        assertEquals(1, MissileHitEffects.activeBurstCount());
        ShellRenderer.stepActiveTick(() -> {});
        assertEquals(0, MissileHitEffects.activeBurstCount());
        assertFalse(MissileHitEffects.hasActive());
    }

    @Test
    void undersideHitAndPartialFencePostOnlyClipIntersectedSurfaces() {
        // Ceiling at y=64..65, isolated centered fence post at (10.375..10.625, 60..61.5, 10.375..10.625), floor at y=54..55.
        AABB ceiling = new AABB(10.0, 64.0, 10.0, 11.0, 65.0, 11.0);
        AABB fencePost = new AABB(10.375, 60.0, 10.375, 10.625, 61.5, 10.625);
        AABB floor = new AABB(9.0, 54.0, 9.0, 12.0, 55.0, 12.0);
        MissileHitEffects.WorldClipper rayScene = (from, to) -> {
            Vec3 best = null;
            double bestDist2 = Double.POSITIVE_INFINITY;
            for (AABB box : new AABB[]{ceiling, fencePost, floor}) {
                Optional<Vec3> hit = box.clip(from, to);
                if (hit.isPresent()) {
                    double d2 = hit.get().distanceToSqr(from);
                    if (d2 < bestDist2) {
                        bestDist2 = d2;
                        best = hit.get();
                    }
                }
            }
            return best == null ? null : new SubLevelAdapter.WorldHit(best, new Vec3(0, 1, 0));
        };

        // Off-center probe at (10.1, 64.0, 10.1) misses the centered fence post and lands on the true floor at y=55.
        Vec3 offCenterHit = new Vec3(10.1, 64.0, 10.1);
        double floorY = MissileHitEffects.findFloorBelow(offCenterHit, new Vec3(0, -1, 0), rayScene);
        assertEquals(55.0, floorY, 1e-6, "off-center ray must bypass the fence post and hit the real floor at y=55");

        MissileHitEffects.spawnBurstAtGround(offCenterHit, new Vec3(0, -1, 0), floorY);
        assertEquals(12, MissileHitEffects.visibleSplintersAt(0.0f));
        assertEquals(12, MissileHitEffects.visibleSplintersAt(2.0f));
        assertEquals(12, MissileHitEffects.visibleSplintersAt(5.0f));

        // Centered probe at (10.5, 64.0, 10.5) genuinely hits the fence post top at y=61.5.
        double postTop = MissileHitEffects.findFloorBelow(new Vec3(10.5, 64.0, 10.5), new Vec3(0, -1, 0), rayScene);
        assertEquals(61.5, postTop, 1e-6);
    }

    @Test
    void openAirBurstHasNoInventedFloorAndDoesNotCutOffFallingSplinters() {
        double floorY = MissileHitEffects.findFloorBelow(new Vec3(0.0, 120.0, 0.0), new Vec3(-1.0, 0.0, 0.0), (a, b) -> null);
        assertTrue(Double.isNaN(floorY), "open-air burst must not invent a phantom floor");

        MissileHitEffects.spawnBurstAtGround(new Vec3(0.0, 120.0, 0.0), new Vec3(-1.0, 0.0, 0.0), floorY);
        assertTrue(Double.isNaN(MissileHitEffects.newestBurstGroundY()));
        assertEquals(12, MissileHitEffects.visibleSplintersAt(0.0f));
        assertEquals(12, MissileHitEffects.visibleSplintersAt(10.0f));
        assertEquals(12, MissileHitEffects.visibleSplintersAt(16.0f));
    }

    @Test
    void nearbyRotatedShipHitStaysWithinClientRangeAndTransformsFaceNormal() {
        // A Sable ship stored in a plot 20M blocks away, drawn at world (40, 64, 0) rotated 90 deg around Y.
        Vector3d plotCenter = new Vector3d(20_000_000.0, 64.0, 20_000_000.0);
        Pose3d rotatedShip = new Pose3d(
            new Vector3d(40.0 - plotCenter.x, 0.0, -plotCenter.z),
            new Quaterniond().rotateY(Math.toRadians(90.0)),
            plotCenter,
            new Vector3d(1.0)
        );
        Vec3 rawPlotHit = new Vec3(20_000_000.0, 64.0, 20_000_000.0);
        Vec3 localWestNormal = new Vec3(-1.0, 0.0, 0.0);

        SubLevelAdapter.WorldHit shipHit = SubLevelAdapter.transformHit(rotatedShip, rawPlotHit, localWestNormal);
        Vec3 viewer = new Vec3(0.0, 64.0, 20.0);
        assertTrue(ClientMissileTracker.isMissileOutOfRange(rawPlotHit, viewer), "raw plot coordinate would fail range check");
        assertEquals(40.0, shipHit.point().x, 1e-4);
        assertEquals(64.0, shipHit.point().y, 1e-4);
        assertEquals(0.0, shipHit.point().z, 1e-4);
        // Rotating (-1, 0, 0) by +90 deg around Y gives (0, 0, +1).
        assertEquals(0.0, shipHit.normal().x, 1e-6);
        assertEquals(0.0, shipHit.normal().y, 1e-6);
        assertEquals(1.0, shipHit.normal().z, 1e-6);

        Vec3 heading = new Vec3(1.0, 0.0, 0.0);
        Vec3 clipped = ShellRenderer.clippedMissilePos(new Vec3(42.0, 64.0, 0.0), heading, shipHit);
        assertFalse(ClientMissileTracker.isMissileOutOfRange(clipped, viewer),
            "projected world hit on a nearby ship must stay inside client range");
        assertEquals(40.0 - MissileRenderer.LENGTH * 0.45, clipped.x, 1e-4);

        // Floor scan above a ship deck at y=60.2 finds the deck through WorldClipper.
        double deckY = MissileHitEffects.findFloorBelow(shipHit.point(), shipHit.normal(),
            (from, to) -> new SubLevelAdapter.WorldHit(new Vec3(from.x, 60.2, from.z), new Vec3(0, 1, 0)));
        assertEquals(60.2, deckY, 1e-6);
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
