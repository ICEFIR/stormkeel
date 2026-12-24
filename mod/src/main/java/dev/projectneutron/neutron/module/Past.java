package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.List;

/** Where a machine and its ship were in the last ticks. */
final class Past {
    /** `places` counts from the corner of the foot, `ship` says where that was. */
    record At(Pose ship, List<Pose> places) {}

    private static final int MOST = 13;
    private final List<At> ticks = new ArrayList<>();   // the newest first
    private long newest;

    /** Counts once for each tick; after a gap it begins anew. */
    void add(long tick, Pose ship, List<Pose> places) {
        if (!ticks.isEmpty() && tick == newest) {
            return;
        }
        if (tick != newest + 1) {
            ticks.clear();
        }
        newest = tick;
        ticks.addFirst(new At(ship, places));
        if (ticks.size() > MOST) {
            ticks.removeLast();
        }
    }

    /**
     * What somebody saw whose word of it took so many ticks, there and back. People are drawn on a ship as it was a tick before the parts on it,
     * so of the ship an earlier moment counts. What is older than all that is known is taken as the oldest.
     */
    At ago(int late) {
        return ticks.isEmpty() ? new At(null, List.of()) : new At(tick(late + 1).ship, tick(late).places);
    }

    private At tick(int back) {
        return ticks.get(Math.min(back, ticks.size() - 1));
    }

    void clear() {
        ticks.clear();
    }
}
