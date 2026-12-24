package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for client-side missile expiry on dropped ends, immediate range eviction and re-entry,
 * dimension changes, disconnects, and bounded client tracking capacity.
 */
class ClientMissileTrackerTest {
    private static NeutronFlightsPayload missilePayload(int id, Vec3 at, Vec3 speed, boolean burning) {
        int why = NeutronFlightsPayload.FLIES_ON | NeutronFlightsPayload.MISSILE | (burning ? NeutronFlightsPayload.BURNS : 0);
        return new NeutronFlightsPayload(List.of(new NeutronFlightsPayload.Round(id, why, at, speed, 0)), List.of(), List.of());
    }

    @Test
    void droppedEndExpiresMissileAfterSilenceWindow() {
        ClientMissileTracker.Headless tracker = new ClientMissileTracker.Headless();
        Object overworld = new Object();
        Vec3 viewer = new Vec3(0.0, 64.0, 0.0);
        int id = NeutronFlightsPayload.id(1, 1);

        tracker.accept(overworld, missilePayload(id, new Vec3(20.0, 70.0, 0.0), new Vec3(2.0, 0.0, 0.0), true), viewer);
        assertTrue(tracker.contains(id));

        // Still alive up through SILENCE_TICKS (25 ticks = 1.25 s)
        for (int t = 0; t < ClientMissileTracker.MISSILE_SILENCE_TICKS; t++) {
            tracker.tick(overworld, viewer);
            assertTrue(tracker.contains(id), "missile should still extrapolate at quiet tick " + (t + 1));
        }

        // Dropped on the very next silent tick (never lingers for 1,200 ticks)
        tracker.tick(overworld, viewer);
        assertFalse(tracker.contains(id), "missile must expire once silence exceeds window");
        assertEquals(0, tracker.size());
    }

    @Test
    void periodicRefreshKeepsLiveMissileAliveBeyondSilenceWindow() {
        ClientMissileTracker.Headless tracker = new ClientMissileTracker.Headless();
        Object overworld = new Object();
        Vec3 viewer = new Vec3(0.0, 64.0, 0.0);
        int id = NeutronFlightsPayload.id(2, 1);

        tracker.accept(overworld, missilePayload(id, new Vec3(10.0, 70.0, 0.0), new Vec3(1.0, 0.0, 0.0), true), viewer);
        for (int t = 1; t <= 60; t++) {
            if (t % NeutronFlightsPayload.MISSILE_REFRESH_TICKS == 0) {
                tracker.accept(overworld, missilePayload(id, new Vec3(10.0 + t * 0.05, 70.0, 0.0), new Vec3(1.0, 0.0, 0.0), true), viewer);
            }
            tracker.tick(overworld, viewer);
            assertTrue(tracker.contains(id), "refreshed missile must stay tracked at tick " + t);
        }
    }

    @Test
    void leavingRangeEvictsImmediatelyAndReentryRestoresOnRefresh() {
        ClientMissileTracker.Headless tracker = new ClientMissileTracker.Headless();
        Object overworld = new Object();
        Vec3 nearViewer = new Vec3(0.0, 64.0, 0.0);
        Vec3 farViewer = new Vec3(500.0, 64.0, 0.0);
        int id = NeutronFlightsPayload.id(3, 1);

        tracker.accept(overworld, missilePayload(id, new Vec3(40.0, 70.0, 0.0), new Vec3(10.0, 0.0, 0.0), true), nearViewer);
        assertTrue(tracker.contains(id));

        // Viewer leaves 384-block range: evicted immediately on the next tick
        tracker.tick(overworld, farViewer);
        assertFalse(tracker.contains(id), "missile outside 384 blocks must be evicted immediately");

        // Incoming update while still out of range is ignored
        tracker.accept(overworld, missilePayload(id, new Vec3(50.0, 70.0, 0.0), new Vec3(10.0, 0.0, 0.0), true), farViewer);
        assertFalse(tracker.contains(id));

        // Viewer re-enters range and receives server refresh: restored cleanly
        tracker.accept(overworld, missilePayload(id, new Vec3(60.0, 70.0, 0.0), new Vec3(10.0, 0.0, 0.0), true), nearViewer);
        assertTrue(tracker.contains(id), "missile must reappear cleanly on refresh after re-entering range");
    }

    @Test
    void dimensionChangeAndDisconnectClearImmediately() {
        ClientMissileTracker.Headless tracker = new ClientMissileTracker.Headless();
        Object overworld = new Object();
        Object nether = new Object();
        Vec3 viewer = new Vec3(0.0, 64.0, 0.0);
        int id = NeutronFlightsPayload.id(4, 1);

        tracker.accept(overworld, missilePayload(id, new Vec3(20.0, 70.0, 0.0), new Vec3(10.0, 0.0, 0.0), true), viewer);
        assertEquals(1, tracker.size());

        // Dimension change clears at once
        tracker.tick(nether, viewer);
        assertEquals(0, tracker.size(), "dimension switch must clear tracked missiles immediately");

        // Re-track, then disconnect clears at once
        tracker.accept(nether, missilePayload(id, new Vec3(20.0, 70.0, 0.0), new Vec3(10.0, 0.0, 0.0), true), viewer);
        assertEquals(1, tracker.size());
        tracker.disconnect();
        assertEquals(0, tracker.size(), "disconnect must clear tracked missiles immediately");
    }

    @Test
    void clientTrackingCapacityIsStrictlyBoundedAndKeepsNearest() {
        ClientMissileTracker.Headless tracker = new ClientMissileTracker.Headless();
        Object overworld = new Object();
        Vec3 viewer = new Vec3(0.0, 64.0, 0.0);

        // Fill with MAX_ACTIVE missiles from x = 50..350
        List<NeutronFlightsPayload.Round> batch = new ArrayList<>();
        for (int i = 0; i < ClientMissileTracker.MAX_ACTIVE; i++) {
            int id = NeutronFlightsPayload.id(i, 1);
            double x = 50.0 + (i % 300);
            batch.add(new NeutronFlightsPayload.Round(
                id, NeutronFlightsPayload.FLIES_ON | NeutronFlightsPayload.MISSILE | NeutronFlightsPayload.BURNS,
                new Vec3(x, 70.0, 0.0), new Vec3(1.0, 0.0, 0.0), 0
            ));
        }
        tracker.accept(overworld, new NeutronFlightsPayload(batch, List.of(), List.of()), viewer);
        assertEquals(ClientMissileTracker.MAX_ACTIVE, tracker.size());

        // Adding 50 closer missiles keeps size capped at MAX_ACTIVE and retains the close ones
        for (int i = 0; i < 50; i++) {
            int closeId = NeutronFlightsPayload.id(i, 2);
            tracker.accept(overworld, missilePayload(closeId, new Vec3(5.0 + i * 0.1, 70.0, 0.0), new Vec3(1.0, 0.0, 0.0), true), viewer);
            assertEquals(ClientMissileTracker.MAX_ACTIVE, tracker.size());
            assertTrue(tracker.contains(closeId));
        }
    }

    @Test
    void slerpUnitAndLocalJetTiltPreserveExactOrientation() {
        Vec3 mid = MissileRenderer.slerpUnit(new Vec3(0.0, 1.0, 0.0), new Vec3(1.0, 0.0, 0.0), 0.5f);
        assertEquals(Math.sqrt(0.5), mid.x, 1e-4);
        assertEquals(Math.sqrt(0.5), mid.y, 1e-4);
        assertEquals(0.0, mid.z, 1e-4);

        // Nose pointing +X (yaw=90, up=0), exhaust straight aft (-X) -> local (0, 0, -1)
        org.joml.Vector3f straight = MissileRenderer.localJet(new Vec3(-1.0, 0.0, 0.0), 90.0f, 0.0f);
        assertEquals(0.0f, straight.x, 1e-4f);
        assertEquals(0.0f, straight.y, 1e-4f);
        assertEquals(-1.0f, straight.z, 1e-4f);

        // Nose pointing +Y (yaw=90, up=90), TVC exhaust kicked toward +X -> local (0, -sin, -cos)
        Vec3 tilted = new Vec3(0.34, -1.0, 0.0).normalize();
        org.joml.Vector3f local = MissileRenderer.localJet(tilted, 90.0f, 90.0f);
        assertEquals(0.0f, local.x, 1e-4f);
        assertTrue(local.y < -0.3f, "expected TVC jet tilt in local -Y, got " + local);
        assertTrue(local.z < -0.9f, "expected primary exhaust aft in local -Z, got " + local);
    }
}
