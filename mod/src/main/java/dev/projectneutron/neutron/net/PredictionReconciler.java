package dev.projectneutron.neutron.net;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Lightweight client-side prediction tracker for tactile `D-016` diegetic interactions
 * (valves, shield dials, cannon breeches, handheld EMP launcher).
 *
 * Keeps at most `MAX_PENDING` in-flight client actions keyed by wrap-safe 32-bit `clientInputSeq`,
 * allowing instant client audio/animation feedback with soft reconciliation when the server
 * rejects an action (e.g., barrel overheated, EMP stunned, or ammo empty).
 */
public final class PredictionReconciler {
    public static final int MAX_PENDING = 64;

    public record PendingAction(int inputSeq, int actionKind, long clientTimestampMs) {}

    public record ReconcileOutcome(boolean matched, boolean accepted, int actionKind, int reasonCode) {}

    private final Deque<PendingAction> pending = new ArrayDeque<>(MAX_PENDING);
    private int nextSeq = 1;
    private long rejectedCount = 0L;

    public PredictionReconciler() {}

    /** Package-private constructor for wraparound testing near `Integer.MAX_VALUE`. */
    PredictionReconciler(int initialSeq) {
        this.nextSeq = initialSeq;
    }

    public int recordPredictedAction(int actionKind, long nowMs) {
        int seq = nextSeq++;
        while (pending.size() >= MAX_PENDING) {
            pending.removeFirst();
        }
        pending.addLast(new PendingAction(seq, actionKind, nowMs));
        return seq;
    }

    /**
     * Reconcile an authoritative server response for `ackSeq` using wrap-safe modular signed difference
     * (`(headSeq - ackSeq) < 0`), preventing stalls across 32-bit sequence wraparound.
     */
    public ReconcileOutcome reconcile(int ackSeq, boolean accepted, int reasonCode) {
        while (!pending.isEmpty()) {
            PendingAction head = pending.peekFirst();
            int diff = head.inputSeq() - ackSeq;
            if (diff < 0) {
                pending.removeFirst();
            } else if (diff == 0) {
                pending.removeFirst();
                if (!accepted) {
                    rejectedCount++;
                }
                return new ReconcileOutcome(true, accepted, head.actionKind(), reasonCode);
            } else {
                break;
            }
        }
        if (!accepted) {
            rejectedCount++;
        }
        return new ReconcileOutcome(false, accepted, 0, reasonCode);
    }

    public int pendingCount() {
        return pending.size();
    }

    public long rejectedCount() {
        return rejectedCount;
    }

    public void clear() {
        pending.clear();
        rejectedCount = 0L;
    }
}
