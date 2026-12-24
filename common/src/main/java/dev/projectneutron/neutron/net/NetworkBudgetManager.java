package dev.projectneutron.neutron.net;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 4-tier per-player per-tick packet byte budget scheduler (D-008).
 *
 * Guarantees massive swarm missile salvos and fluid slosh updates never overflow Netty buffers
 * or drop critical P0 combat events (shield breaks, EMP, interceptions, detonations).
 */
public final class NetworkBudgetManager {
    public enum Priority {
        /** Shield breaks, EMP triggers, interceptions, detonations, meltdowns. */
        P0_CRITICAL,
        /** Compact salvo spawns, target-lock updates, fluid hull breaches. */
        P1_GAMEPLAY,
        /** Quantized drift corrections (2-5 Hz). */
        P2_CORRECTION,
        /** Cosmetic fluid sloshing ripples and distant VFX (shed first under load). */
        P3_COSMETIC
    }

    public record QueuedPacket(Priority priority, int byteSize, String tag) {}

    private final int maxBytesPerTick;
    private final Map<Priority, ArrayDeque<QueuedPacket>> queues = new EnumMap<>(Priority.class);
    private long droppedCosmeticCount = 0L;

    public NetworkBudgetManager(int maxBytesPerTick) {
        if (maxBytesPerTick <= 0) {
            throw new IllegalArgumentException("maxBytesPerTick must be positive");
        }
        this.maxBytesPerTick = maxBytesPerTick;
        for (Priority p : Priority.values()) {
            queues.put(p, new ArrayDeque<>());
        }
    }

    public void enqueue(QueuedPacket packet) {
        queues.get(packet.priority()).addLast(packet);
    }

    /**
     * Drain packets for one server tick up to `maxBytesPerTick`, strictly respecting P0 -> P3 order.
     * Any P3 cosmetic packets left over past budget are shed immediately to prevent backlog growth.
     */
    public List<QueuedPacket> drainForTick() {
        List<QueuedPacket> sent = new ArrayList<>();
        int remaining = maxBytesPerTick;

        for (Priority p : Priority.values()) {
            ArrayDeque<QueuedPacket> q = queues.get(p);
            while (!q.isEmpty()) {
                QueuedPacket next = q.peekFirst();
                if (next.byteSize() <= remaining || (p == Priority.P0_CRITICAL && sent.isEmpty())) {
                    q.removeFirst();
                    sent.add(next);
                    remaining = Math.max(0, remaining - next.byteSize());
                } else {
                    break;
                }
            }
        }

        ArrayDeque<QueuedPacket> cosmetic = queues.get(Priority.P3_COSMETIC);
        droppedCosmeticCount += cosmetic.size();
        cosmetic.clear();
        return sent;
    }

    public long droppedCosmeticCount() {
        return droppedCosmeticCount;
    }

    public int pendingCount(Priority priority) {
        return queues.get(priority).size();
    }
}
