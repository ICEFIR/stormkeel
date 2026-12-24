package dev.projectneutron.neutron.net;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Multiplayer stability & netcode chaos tests (D-008):
 * - 4-tier bandwidth budgeting & cosmetic shedding under salvo saturation.
 * - Client trajectory interpolation, exponential drift blending & stale generation rejection.
 * - Client diegetic prediction reconciliation under packet loss & server rejection.
 * - Late-join battle snapshot wire codec & hostile decode rejection.
 */
class NetStabilityTest {
    @Test
    void p0CriticalEventsPreemptAndCosmeticsShedUnderSalvoSaturation() {
        NetworkBudgetManager mgr = new NetworkBudgetManager(1024);

        for (int i = 0; i < 50; i++) {
            mgr.enqueue(new NetworkBudgetManager.QueuedPacket(
                NetworkBudgetManager.Priority.P3_COSMETIC, 128, "slosh-" + i
            ));
        }
        mgr.enqueue(new NetworkBudgetManager.QueuedPacket(
            NetworkBudgetManager.Priority.P1_GAMEPLAY, 300, "salvo-spawn"
        ));
        mgr.enqueue(new NetworkBudgetManager.QueuedPacket(
            NetworkBudgetManager.Priority.P0_CRITICAL, 400, "shield-break"
        ));

        List<NetworkBudgetManager.QueuedPacket> sent = mgr.drainForTick();
        int totalBytes = sent.stream().mapToInt(NetworkBudgetManager.QueuedPacket::byteSize).sum();

        assertTrue(totalBytes <= 1024, "total bytes must stay within per-tick budget");
        assertEquals("shield-break", sent.get(0).tag());
        assertEquals("salvo-spawn", sent.get(1).tag());
        assertEquals(0, mgr.pendingCount(NetworkBudgetManager.Priority.P3_COSMETIC));
        assertTrue(mgr.droppedCosmeticCount() > 0, "excess P3 cosmetics must shed rather than build backlog");
    }

    @Test
    void clientInterpolatorSmoothlyBlendsDriftAndDropsStaleGenerationsUnderJitter() {
        ClientTrajectoryInterpolator interp = new ClientTrajectoryInterpolator();

        // Initial spawn at tick 10, generation 2, moving +20 m/s on X.
        assertTrue(interp.applyServerState(5, 2, 1, 77L, 10L, 0.0f, 120.0f, 0.0f, 20.0f, 0.0f, 0.0f));

        // Stale packet from old generation 1 must be silently dropped!
        assertFalse(interp.applyServerState(5, 1, 1, 77L, 99L, 999.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f));
        assertEquals(1L, interp.droppedStalePackets());

        // Advance 250ms smoothly at ~120 FPS (30 frames): visual pos should reach x = 5.0.
        for (int f = 0; f < 30; f++) {
            interp.stepRenderFrame(1.0f / 120.0f);
        }
        ClientTrajectoryInterpolator.TrackedActor a = interp.get(5);
        assertEquals(5.0f, a.renderX(), 0.05f);

        // Server P2 drift correction arrives saying true pos is x = 7.0 (2.0 block drift).
        // Must NOT hard-snap; renderX stays continuous at ~5.0 and decays smoothly over 400ms.
        assertTrue(interp.applyServerState(5, 2, 1, 77L, 15L, 7.0f, 120.0f, 0.0f, 20.0f, 0.0f, 0.0f));
        assertEquals(5.0f, a.renderX(), 0.05f, "drift correction must blend smoothly instead of snapping");
        assertTrue(a.driftMagnitude() > 1.8f);

        for (int f = 0; f < 60; f++) {
            interp.stepRenderFrame(1.0f / 120.0f);
        }
        assertTrue(a.driftMagnitude() < 0.08f, "drift must decay exponentially below 0.08 blocks in 500ms");

        // Out-of-order older tick (tick 12 < 15) must be ignored.
        assertFalse(interp.applyServerState(5, 2, 1, 77L, 12L, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f));

        // Large teleport (>24 blocks) snaps immediately.
        assertTrue(interp.applyServerState(5, 2, 1, 77L, 20L, 100.0f, 120.0f, 0.0f, 0.0f, 0.0f, 0.0f));
        assertEquals(0.0f, a.driftMagnitude(), 0.001f);

        // TTL expiry cleans up orphaned actors automatically under permanent packet loss.
        for (int f = 0; f < 50; f++) {
            interp.stepRenderFrame(0.1f);
        }
        assertEquals(0, interp.activeCount());

        // Huge finite coords/velocities & negative remove() must be rejected cleanly; generation history stays bounded.
        assertFalse(interp.applyServerState(9, 1, 1, 0L, 1L, 3.0e38f, 0f, 0f, 0f, 0f, 0f));
        assertFalse(interp.applyServerState(9, 1, 1, 0L, 1L, 0f, 0f, 0f, 3.0e38f, 0f, 0f));
        assertFalse(interp.remove(-1, 0));
        assertFalse(interp.remove(99999, 1));
        for (int s = 0; s < ClientTrajectoryInterpolator.MAX_GENERATION_HISTORY + 200; s++) {
            interp.applyServerState(s, 1, 1, 0L, 1L, 0f, 0f, 0f, 0f, 0f, 0f);
            interp.remove(s, 1);
        }
        assertTrue(
            interp.trackedGenerationHistoryCount() <= ClientTrajectoryInterpolator.MAX_GENERATION_HISTORY,
            "generation history must stay bounded"
        );
    }

    @Test
    void predictionReconcilerHandlesPacketLossAndServerRejectionsCleanly() {
        PredictionReconciler rec = new PredictionReconciler();
        int s1 = rec.recordPredictedAction(1, 1000L);
        int s2 = rec.recordPredictedAction(2, 1050L);
        int s3 = rec.recordPredictedAction(3, 1100L);
        assertEquals(3, rec.pendingCount());

        // Packet for s1 was lost; server acks s2 as REJECTED (e.g., EMP stunned).
        PredictionReconciler.ReconcileOutcome out = rec.reconcile(s2, false, 7);
        assertTrue(out.matched());
        assertFalse(out.accepted());
        assertEquals(2, out.actionKind());
        assertEquals(7, out.reasonCode());
        assertEquals(1, rec.pendingCount(), "s1 and s2 cleared, s3 still pending");
        assertEquals(1L, rec.rejectedCount());

        // s3 accepted.
        PredictionReconciler.ReconcileOutcome out3 = rec.reconcile(s3, true, 0);
        assertTrue(out3.matched() && out3.accepted());
        assertEquals(0, rec.pendingCount());
        assertTrue(s1 < s2 && s2 < s3);

        // 32-bit sequence wraparound (Integer.MAX_VALUE -> Integer.MIN_VALUE) must never stall!
        PredictionReconciler wrap = new PredictionReconciler(Integer.MAX_VALUE);
        int wMax = wrap.recordPredictedAction(1, 10L);
        int wMin = wrap.recordPredictedAction(2, 20L);
        int wNext = wrap.recordPredictedAction(3, 30L);
        assertEquals(Integer.MAX_VALUE, wMax);
        assertEquals(Integer.MIN_VALUE, wMin);
        // Drop wMax in transit; acking wMin must evict wMax cleanly instead of stalling!
        PredictionReconciler.ReconcileOutcome wrappedAck = wrap.reconcile(wMin, true, 0);
        assertTrue(wrappedAck.matched() && wrappedAck.accepted());
        assertEquals(1, wrap.pendingCount());
        assertTrue(wrap.reconcile(wNext, true, 0).matched());
        assertEquals(0, wrap.pendingCount());
    }

    @Test
    void battleSnapshotPayloadRoundTripsAndRejectsHostileCounts() {
        NeutronBattleSnapshotPayload snap = new NeutronBattleSnapshotPayload(
            888L,
            true,
            List.of(new NeutronBattleSnapshotPayload.DrydockHoloDto(42L, 10.5f, 118.0f, -5.5f, 0.60f, 1))
        );
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronBattleSnapshotPayload.STREAM_CODEC.encode(buf, snap);
        NeutronBattleSnapshotPayload decoded = NeutronBattleSnapshotPayload.STREAM_CODEC.decode(buf);

        assertEquals(888L, decoded.serverTick());
        assertTrue(decoded.replaceExisting());
        assertEquals(1, decoded.drydockHolos().size());
        assertEquals(1, decoded.drydockHolos().get(0).empireStyle());

        FriendlyByteBuf hostile = new FriendlyByteBuf(Unpooled.buffer());
        hostile.writeVarLong(1L);
        hostile.writeBoolean(true);
        hostile.writeVarInt(999);
        assertThrows(IllegalArgumentException.class, () -> NeutronBattleSnapshotPayload.STREAM_CODEC.decode(hostile));
    }

    @Test
    void flightsRoundTripAndEndsGoFirst() {
        List<NeutronFlightsPayload.Round> rounds = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            rounds.add(new NeutronFlightsPayload.Round(NeutronFlightsPayload.id(i, 70_000), i % 3, new Vec3(-2.0e7 - 10.0 * i, 64.25, 0.1), new Vec3(130.0, -1.5, 0.25), 0.1f * i));
        }
        List<NeutronFlightsPayload.End> ends = List.of(new NeutronFlightsPayload.End(NeutronFlightsPayload.id(1023, 2), NeutronFlightsPayload.AT_SHIELD, new Vec3(1.0, 2.0, 3.0)));
        List<NeutronFlightsPayload.Hit> hits = List.of(
            new NeutronFlightsPayload.Hit(NeutronFlightsPayload.BROKE, new Vec3(5.0, 6.0, 7.5), new Vec3(1.0, 0.0, 0.0), 30_000),
            new NeutronFlightsPayload.Hit(NeutronFlightsPayload.GLANCED, new Vec3(-2.0e7, 6.0, 7.5), new Vec3(0.0, -1.0, 0.0), -1)
        );
        NeutronFlightsPayload all = new NeutronFlightsPayload(rounds, ends, hits);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronFlightsPayload.STREAM_CODEC.encode(buf, all);
        assertTrue(buf.readableBytes() <= all.wireBytes(), "it must not count itself too small");
        assertEquals(all, NeutronFlightsPayload.STREAM_CODEC.decode(buf));

        // Somebody at the far end sees the last three, and the end in any case.
        NeutronFlightsPayload some = all.within(NeutronFlightsPayload.HEADER_BYTES + NeutronFlightsPayload.END_BYTES + 3 * NeutronFlightsPayload.ROUND_BYTES, new Vec3(-2.1e7, 64.0, 0.0));
        assertEquals(ends, some.ends());
        assertEquals(List.of(rounds.get(9), rounds.get(8), rounds.get(7)), some.rounds());
        assertTrue(some.hits().isEmpty(), "hits come last");
        assertEquals(List.of(hits.get(1)), all.within(all.wireBytes() - NeutronFlightsPayload.HIT_BYTES, new Vec3(-2.1e7, 64.0, 0.0)).hits(), "the nearest hit");
        assertTrue(all.within(0, Vec3.ZERO).isEmpty());

        // A full volley hits more blocks than a client takes in one message, however many bytes there are.
        NeutronFlightsPayload volley = new NeutronFlightsPayload(List.of(), List.of(), Collections.nCopies(3000, hits.getFirst()));
        FriendlyByteBuf much = new FriendlyByteBuf(Unpooled.buffer());
        NeutronFlightsPayload.STREAM_CODEC.encode(much, volley.within(1 << 20, Vec3.ZERO));
        NeutronFlightsPayload seen = NeutronFlightsPayload.STREAM_CODEC.decode(much);
        assertEquals(NeutronFlightsPayload.MOST, seen.hits().size());

        FriendlyByteBuf hostile = new FriendlyByteBuf(Unpooled.buffer());
        hostile.writeVarInt(1 << 28);
        assertThrows(IllegalArgumentException.class, () -> NeutronFlightsPayload.STREAM_CODEC.decode(hostile));
        FriendlyByteBuf nowhere = new FriendlyByteBuf(Unpooled.buffer());
        NeutronFlightsPayload.STREAM_CODEC.encode(nowhere, new NeutronFlightsPayload(List.of(), List.of(new NeutronFlightsPayload.End(1, 1, new Vec3(0.0, Double.NaN, 0.0))), List.of()));
        assertThrows(IllegalArgumentException.class, () -> NeutronFlightsPayload.STREAM_CODEC.decode(nowhere));
        for (float caliber : new float[] {Float.NaN, -0.1f, 1.0e6f}) {
            FriendlyByteBuf monstrous = new FriendlyByteBuf(Unpooled.buffer());
            NeutronFlightsPayload.STREAM_CODEC.encode(monstrous, new NeutronFlightsPayload(List.of(new NeutronFlightsPayload.Round(1, 0, Vec3.ZERO, Vec3.ZERO, caliber)), List.of(), List.of()));
            assertThrows(IllegalArgumentException.class, () -> NeutronFlightsPayload.STREAM_CODEC.decode(monstrous));
        }
    }

    @Test
    void labPayloadsRoundTripAndRejectHostileActionIds() {
        NeutronLabActionPayload action = new NeutronLabActionPayload(
            NeutronLabActionPayload.ACTION_DEMO_CARRIER_VS_AA, 2
        );
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronLabActionPayload.STREAM_CODEC.encode(buf, action);
        NeutronLabActionPayload decoded = NeutronLabActionPayload.STREAM_CODEC.decode(buf);
        assertEquals(NeutronLabActionPayload.ACTION_DEMO_CARRIER_VS_AA, decoded.actionId());
        assertEquals(2, decoded.empireStyle());

        FriendlyByteBuf hostileAction = new FriendlyByteBuf(Unpooled.buffer());
        hostileAction.writeVarInt(999);
        hostileAction.writeByte(0);
        assertThrows(IllegalArgumentException.class, () -> NeutronLabActionPayload.STREAM_CODEC.decode(hostileAction));

        FriendlyByteBuf hostileEmpire = new FriendlyByteBuf(Unpooled.buffer());
        hostileEmpire.writeVarInt(0);
        hostileEmpire.writeByte(99);
        assertThrows(IllegalArgumentException.class, () -> NeutronLabActionPayload.STREAM_CODEC.decode(hostileEmpire));

        NeutronOpenLabPayload open = new NeutronOpenLabPayload(9, 1234L, 42, 3, 1);
        FriendlyByteBuf openBuf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronOpenLabPayload.STREAM_CODEC.encode(openBuf, open);
        NeutronOpenLabPayload decodedOpen = NeutronOpenLabPayload.STREAM_CODEC.decode(openBuf);
        assertEquals(9, decodedOpen.abiVersion());
        assertEquals(1234L, decodedOpen.serverTick());
        assertEquals(42, decodedOpen.lastStepMicros());
        assertEquals(3, decodedOpen.trackedShields());
        assertEquals(1, decodedOpen.trackedDrydocks());

        FriendlyByteBuf hostileOpen = new FriendlyByteBuf(Unpooled.buffer());
        hostileOpen.writeVarInt(9);
        hostileOpen.writeVarLong(1L);
        hostileOpen.writeVarInt(10);
        hostileOpen.writeVarInt(99_999);
        hostileOpen.writeVarInt(0);
        assertThrows(IllegalArgumentException.class, () -> NeutronOpenLabPayload.STREAM_CODEC.decode(hostileOpen));
    }
}
