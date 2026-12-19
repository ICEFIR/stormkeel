package dev.projectneutron.neutron.net;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * High-framerate client trajectory interpolator & exponential drift blender (D-007, D-008).
 *
 * Bridges 20 Hz server simulation ticks (and 2–5 Hz quantized `P2` drift corrections) to 60–240 FPS
 * rendering without snapping or vanilla entity spam:
 * - Enforces generational handle ordering using a bounded LRU generation table.
 * - Rejects non-finite or out-of-range world coordinates/velocities so integrated render vertices
 *   can never overflow to `NaN` or `Infinity`.
 * - Integrates velocity continuously between ticks and decays positional drift smoothly over `120 ms`
 *   (snapping cleanly only past `HARD_SNAP_DISTANCE` = 24 blocks to handle teleports).
 */
public final class ClientTrajectoryInterpolator {
    public static final int MAX_TRACKED_ACTORS = 512;
    public static final int MAX_GENERATION_HISTORY = MAX_TRACKED_ACTORS * 4;
    public static final float MAX_COORD_ABS = 30_000_000.0f;
    public static final float MAX_VELOCITY_ABS = 10_000.0f;
    public static final float DRIFT_DECAY_TAU_SECONDS = 0.12f;
    public static final float HARD_SNAP_DISTANCE_SQ = 24.0f * 24.0f;
    public static final float DEFAULT_TTL_SECONDS = 4.0f;

    public static final class TrackedActor {
        public final int slot;
        public final int generation;
        public final int kind;
        public final long subLevelId;
        public long lastServerTick;
        public float posX, posY, posZ;
        public float velX, velY, velZ;
        public float errX, errY, errZ;
        public float ageSinceSyncSec;

        TrackedActor(
            int slot,
            int generation,
            int kind,
            long subLevelId,
            long serverTick,
            float x,
            float y,
            float z,
            float vx,
            float vy,
            float vz
        ) {
            this.slot = slot;
            this.generation = generation;
            this.kind = kind;
            this.subLevelId = subLevelId;
            this.lastServerTick = serverTick;
            this.posX = x;
            this.posY = y;
            this.posZ = z;
            this.velX = vx;
            this.velY = vy;
            this.velZ = vz;
        }

        public float renderX() {
            return posX + errX;
        }

        public float renderY() {
            return posY + errY;
        }

        public float renderZ() {
            return posZ + errZ;
        }

        public float driftMagnitude() {
            return (float) Math.sqrt(errX * errX + errY * errY + errZ * errZ);
        }
    }

    private final Map<Integer, TrackedActor> actors = new HashMap<>();
    private final Map<Integer, Integer> highestGeneration = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Integer> eldest) {
            return size() > MAX_GENERATION_HISTORY;
        }
    };
    private long droppedStalePackets = 0L;

    /**
     * Apply an authoritative server spawn or `P2` drift correction for `(slot, generation)`.
     * Returns `false` if the packet was stale (old generation / out-of-order tick) or out of bounds.
     */
    public boolean applyServerState(
        int slot,
        int generation,
        int kind,
        long subLevelId,
        long serverTick,
        float x,
        float y,
        float z,
        float vx,
        float vy,
        float vz
    ) {
        if (slot < 0 || generation < 0
            || !isValidCoord(x) || !isValidCoord(y) || !isValidCoord(z)
            || !isValidVel(vx) || !isValidVel(vy) || !isValidVel(vz)) {
            return false;
        }

        Integer prevGen = highestGeneration.get(slot);
        if (prevGen != null && generation < prevGen) {
            droppedStalePackets++;
            return false;
        }

        TrackedActor existing = actors.get(slot);
        if (existing != null && existing.generation == generation) {
            if (serverTick < existing.lastServerTick) {
                droppedStalePackets++;
                return false;
            }
            float curRenderX = existing.renderX();
            float curRenderY = existing.renderY();
            float curRenderZ = existing.renderZ();
            float dx = curRenderX - x;
            float dy = curRenderY - y;
            float dz = curRenderZ - z;
            float errSq = dx * dx + dy * dy + dz * dz;

            existing.posX = x;
            existing.posY = y;
            existing.posZ = z;
            existing.velX = vx;
            existing.velY = vy;
            existing.velZ = vz;
            existing.lastServerTick = serverTick;
            existing.ageSinceSyncSec = 0.0f;

            if (!Float.isFinite(errSq) || errSq > HARD_SNAP_DISTANCE_SQ) {
                existing.errX = 0.0f;
                existing.errY = 0.0f;
                existing.errZ = 0.0f;
            } else {
                existing.errX = dx;
                existing.errY = dy;
                existing.errZ = dz;
            }
            return true;
        }

        if (existing == null && actors.size() >= MAX_TRACKED_ACTORS) {
            return false;
        }

        highestGeneration.put(slot, generation);
        actors.put(slot, new TrackedActor(slot, generation, kind, subLevelId, serverTick, x, y, z, vx, vy, vz));
        return true;
    }

    /**
     * Advance all tracked actors smoothly at render framerate (`dtSeconds`, e.g., `1/144s`) and
     * decay drift corrections exponentially over `DRIFT_DECAY_TAU_SECONDS`.
     */
    public void stepRenderFrame(float dtSeconds) {
        if (!Float.isFinite(dtSeconds) || dtSeconds <= 0.0f) {
            return;
        }
        float dt = Math.min(dtSeconds, 0.25f);
        float decay = (float) Math.exp(-dt / DRIFT_DECAY_TAU_SECONDS);

        Iterator<Map.Entry<Integer, TrackedActor>> it = actors.entrySet().iterator();
        while (it.hasNext()) {
            TrackedActor a = it.next().getValue();
            a.posX += a.velX * dt;
            a.posY += a.velY * dt;
            a.posZ += a.velZ * dt;
            a.errX *= decay;
            a.errY *= decay;
            a.errZ *= decay;
            a.ageSinceSyncSec += dt;
            if (a.ageSinceSyncSec > DEFAULT_TTL_SECONDS
                || !Float.isFinite(a.renderX())
                || !Float.isFinite(a.renderY())
                || !Float.isFinite(a.renderZ())) {
                it.remove();
            }
        }
    }

    public boolean remove(int slot, int generation) {
        if (slot < 0 || generation < 0) {
            return false;
        }
        Integer prevGen = highestGeneration.get(slot);
        if (prevGen != null && generation < prevGen) {
            droppedStalePackets++;
            return false;
        }
        if (prevGen != null || actors.containsKey(slot)) {
            highestGeneration.put(slot, Math.max(generation, prevGen != null ? prevGen : 0));
        }
        return actors.remove(slot) != null;
    }

    public TrackedActor get(int slot) {
        return actors.get(slot);
    }

    public Collection<TrackedActor> activeActors() {
        return Collections.unmodifiableCollection(actors.values());
    }

    public int activeCount() {
        return actors.size();
    }

    public int trackedGenerationHistoryCount() {
        return highestGeneration.size();
    }

    public long droppedStalePackets() {
        return droppedStalePackets;
    }

    public void clear() {
        actors.clear();
        highestGeneration.clear();
        droppedStalePackets = 0L;
    }

    private static boolean isValidCoord(float v) {
        return Float.isFinite(v) && Math.abs(v) <= MAX_COORD_ABS;
    }

    private static boolean isValidVel(float v) {
        return Float.isFinite(v) && Math.abs(v) <= MAX_VELOCITY_ABS;
    }
}
