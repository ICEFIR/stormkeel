package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.net.ShellFlight;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Pure client-side tracking rules for rounds and missiles, decoupled from rendering so lifecycle expiry, range
 * eviction, dimension switching, disconnects, and bounded capacity can be verified directly in unit tests.
 */
final class ClientMissileTracker {
    /** Drop a missile if nothing has been heard from the server for 25 ticks (1.25 s; server refreshes every 10 ticks). */
    static final int MISSILE_SILENCE_TICKS = NeutronFlightsPayload.MISSILE_REFRESH_TICKS * 2 + 5;
    /** Evict missiles immediately once outside server visibility range. */
    static final double MISSILE_MAX_RANGE = NeutronFlightsPayload.SEEN_FROM;
    static final double MISSILE_MAX_RANGE_SQ = MISSILE_MAX_RANGE * MISSILE_MAX_RANGE;
    /** Hard cap on simultaneously tracked client rounds/missiles. */
    static final int MAX_ACTIVE = NeutronFlightsPayload.MOST;

    static boolean isMissileExpired(int quietTicks) {
        return quietTicks > MISSILE_SILENCE_TICKS;
    }

    static boolean isMissileOutOfRange(Vec3 missileAt, @Nullable Vec3 viewerEye) {
        return viewerEye != null && missileAt.distanceToSqr(viewerEye) > MISSILE_MAX_RANGE_SQ;
    }

    /** Enforces {@link #MAX_ACTIVE} before inserting a new entry, evicting the farthest from the viewer. */
    static <T> void makeRoom(Map<Integer, T> active, java.util.function.Function<T, Vec3> posOf, @Nullable Vec3 viewerEye) {
        if (active.size() < MAX_ACTIVE) {
            return;
        }
        Integer dropKey = null;
        double worstDistSq = -1.0;
        for (Map.Entry<Integer, T> entry : active.entrySet()) {
            double distSq = viewerEye == null ? 0.0 : posOf.apply(entry.getValue()).distanceToSqr(viewerEye);
            if (dropKey == null || distSq > worstDistSq) {
                dropKey = entry.getKey();
                worstDistSq = distSq;
            }
        }
        if (dropKey != null) {
            active.remove(dropKey);
        }
    }

    /** Lightweight headless mirror of client missile tracking for deterministic unit tests. */
    static final class Headless {
        static final class Entry {
            Vec3 at;
            Vec3 speed;
            boolean burns;
            int quietTicks;

            Entry(Vec3 at, Vec3 speed, boolean burns) {
                this.at = at;
                this.speed = speed;
                this.burns = burns;
            }
        }

        private final Map<Integer, Entry> active = new HashMap<>();
        private @Nullable Object worldToken;

        int size() {
            return active.size();
        }

        boolean contains(int id) {
            return active.containsKey(id);
        }

        void accept(Object world, NeutronFlightsPayload payload, @Nullable Vec3 viewerEye) {
            if (worldToken != world) {
                active.clear();
                worldToken = world;
            }
            for (NeutronFlightsPayload.End end : payload.ends()) {
                active.remove(end.id());
            }
            for (NeutronFlightsPayload.Round round : payload.rounds()) {
                if (round.isMissile() && isMissileOutOfRange(round.at(), viewerEye)) {
                    active.remove(round.id());
                    continue;
                }
                Entry existing = active.get(round.id());
                if (existing == null) {
                    makeRoom(active, e -> e.at, viewerEye);
                    active.put(round.id(), new Entry(round.at(), round.speed(), round.isBurning()));
                } else {
                    existing.at = round.at();
                    existing.speed = round.speed();
                    existing.burns = round.isBurning();
                    existing.quietTicks = 0;
                }
            }
        }

        void tick(Object world, @Nullable Vec3 viewerEye) {
            if (worldToken != world) {
                active.clear();
                worldToken = world;
                return;
            }
            active.values().removeIf(entry -> {
                if (isMissileOutOfRange(entry.at, viewerEye)) {
                    return true;
                }
                entry.quietTicks++;
                if (isMissileExpired(entry.quietTicks)) {
                    return true;
                }
                entry.at = entry.at.add(entry.burns ? entry.speed.scale(0.05) : ShellFlight.way(entry.speed));
                if (!entry.burns) {
                    entry.speed = ShellFlight.after(entry.speed);
                }
                return isMissileOutOfRange(entry.at, viewerEye);
            });
        }

        void disconnect() {
            active.clear();
            worldToken = null;
        }
    }
}
