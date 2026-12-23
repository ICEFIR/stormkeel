package dev.projectneutron.neutron.net;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What one connected player has been told, and the bytes left for them this tick (D-008).
 *
 * <p>Payloads name ships by id, and a client can only place an id it has the ship UUID for. Everything sent to a
 * player is therefore limited to the ships this class says they {@link #knows}.
 */
public final class PlayerSyncState {
    /** Share of the tick budget for ship ids, so a crowded harbour cannot hold back combat events. */
    public static final int SHIP_ID_BYTES_PER_TICK = 1024;

    /** After so many blocks a player may see other shields. */
    private static final double SHIELDS_STEP = 8.0;
    /** Shields on the ground are told so far off that none comes into sight before the next look. */
    public static final double SHIELDS_TOLD = NeutronShieldsPayload.SEEN_FROM + 4.0 * SHIELDS_STEP;

    private final Set<Long> knownShips = new LinkedHashSet<>();
    private int remainingBytes;
    private boolean snapshotStale = true;
    private ResourceKey<Level> dimension;
    private final ShieldSync shields = new ShieldSync();
    private boolean shieldsStale = true;
    private ResourceKey<Level> shieldDimension;
    /** Where the player was when they were last told which shields are around. */
    private Vec3 shieldsFrom = Vec3.ZERO;
    private List<NeutronBattleSnapshotPayload.DrydockHoloDto> sentHolos = List.of();

    public void beginTick(int budgetBytes) {
        remainingBytes = budgetBytes;
    }

    public int remainingBytes() {
        return remainingBytes;
    }

    public void spend(int bytes) {
        remainingBytes = Math.max(0, remainingBytes - bytes);
    }

    /** Whether the player can place this ship. Terrain needs no introduction. */
    public boolean knows(long shipId) {
        return shipId == 0L || knownShips.contains(shipId);
    }

    /**
     * Move the player's known ships towards the ones they track, new ships first, as far as this tick's share
     * allows. The caller sends the result before anything else.
     */
    public NeutronShipIdsPayload syncShips(Map<Long, UUID> trackedShips) {
        int share = Math.min(SHIP_ID_BYTES_PER_TICK, remainingBytes) - NeutronShipIdsPayload.HEADER_BYTES;
        List<NeutronShipIdsPayload.Entry> added = new ArrayList<>();
        for (Map.Entry<Long, UUID> ship : trackedShips.entrySet()) {
            if (share < NeutronShipIdsPayload.ENTRY_BYTES) {
                break;
            }
            if (!knownShips.contains(ship.getKey())) {
                added.add(new NeutronShipIdsPayload.Entry(ship.getKey(), ship.getValue()));
                share -= NeutronShipIdsPayload.ENTRY_BYTES;
            }
        }
        List<Long> retired = new ArrayList<>();
        for (long shipId : knownShips) {
            if (share < NeutronShipIdsPayload.RETIRED_BYTES) {
                break;
            }
            if (!trackedShips.containsKey(shipId)) {
                retired.add(shipId);
                share -= NeutronShipIdsPayload.RETIRED_BYTES;
            }
        }
        return record(new NeutronShipIdsPayload(added, retired));
    }

    /**
     * Introduce tracked ships that this tick's cues need. A critical cue brings its ship's id along whatever the
     * budget; any other cue only if the id still fits.
     */
    public NeutronShipIdsPayload introduceShips(Set<Long> critical, Set<Long> other, Map<Long, UUID> trackedShips) {
        List<NeutronShipIdsPayload.Entry> added = new ArrayList<>();
        int left = remainingBytes - NeutronShipIdsPayload.HEADER_BYTES;
        for (Set<Long> ships : List.of(critical, other)) {
            for (long shipId : ships) {
                UUID uuid = trackedShips.get(shipId);
                boolean pending = uuid != null && !knownShips.contains(shipId) && (ships == critical || !critical.contains(shipId));
                if (pending && (ships == critical || NeutronShipIdsPayload.ENTRY_BYTES <= left)) {
                    added.add(new NeutronShipIdsPayload.Entry(shipId, uuid));
                    left -= NeutronShipIdsPayload.ENTRY_BYTES;
                }
            }
        }
        return record(new NeutronShipIdsPayload(added, List.of()));
    }

    private NeutronShipIdsPayload record(NeutronShipIdsPayload payload) {
        if (!payload.isEmpty()) {
            payload.ships().forEach(ship -> knownShips.add(ship.id()));
            payload.retired().forEach(knownShips::remove);
            spend(payload.wireBytes());
            snapshotStale = true;
            shieldsStale = true;
        }
        return payload;
    }

    /** Whether the last snapshot may be out of date for a player now in this dimension, however they got there. */
    public boolean needsSnapshot(ResourceKey<Level> current) {
        if (current != dimension) {
            dimension = current;
            snapshotStale = true;
        }
        return snapshotStale;
    }

    /** The shields this player was told of. */
    public ShieldSync shields() {
        return shields;
    }

    /** Whether the player may see other shields than before: other ships, another place or dimension. Asks once. */
    public boolean needsShields(ResourceKey<Level> current, Vec3 from) {
        double moved = from.distanceToSqr(shieldsFrom);
        if (moved >= SHIELDS_STEP * SHIELDS_STEP) {
            shieldsStale = true;
        }
        // Whoever comes from far off, as from another dimension, does not see the shields rise that were there before.
        if (current != shieldDimension || moved > SHIELDS_TOLD * SHIELDS_TOLD) {
            if (shieldDimension != null) {
                shields.forgetAll();
            }
            shieldDimension = current;
            shieldsStale = true;
        }
        boolean stale = shieldsStale;
        shieldsStale = false;
        if (stale) {
            shieldsFrom = from;
        }
        return stale;
    }

    /** Record a rebuilt snapshot. Returns whether it differs from the last one sent and has to go out. */
    public boolean updateSnapshot(NeutronBattleSnapshotPayload snapshot) {
        snapshotStale = false;
        if (snapshot.drydockHolos().equals(sentHolos)) {
            return false;
        }
        sentHolos = snapshot.drydockHolos();
        spend(snapshot.wireBytes());
        return true;
    }
}
