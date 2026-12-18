package dev.projectneutron.neutron.net;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Multiplayer stability tests for per-player bandwidth budgeting & cosmetic shedding (D-008).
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
}
