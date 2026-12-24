package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.life.Full;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.LimitedMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * What one connected player has been told, and the bytes left for them this tick (D-008).
 *
 * <p>Payloads name ships by id, and a client can only place an id it has the ship UUID for. Everything sent to a
 * player is therefore limited to the ships this class says they {@link #knows}.
 */
public final class PlayerSyncState implements AutoCloseable {
    /** Share of the tick budget for ship ids, so a crowded harbour cannot hold back combat events. */
    public static final int SHIP_ID_BYTES_PER_TICK = 1024;

    /** So many ships a player knows at once. What happens to further ones is not shown to them until others are forgotten. */
    public static final int MOST_SHIPS = 8192;

    /** After so many blocks a player may see other shields. */
    private static final double SHIELDS_STEP = 8.0;
    /** Shields on the ground are told so far off that none comes into sight before the next look. */
    public static final double SHIELDS_TOLD = NeutronShieldsPayload.SEEN_FROM + 4.0 * SHIELDS_STEP;

    /** The ships a player is told of from now on, and those no longer. How a client learns which are meant is up to {@link Ships}. */
    public record ShipNews(List<Long> more, List<Long> noLonger) {
        /** The most that this may take on the wire: two lengths, a number and a name for each new ship, a number for each other. */
        public static final int HEADER_BYTES = 6;
        public static final int MORE_BYTES = 24;
        public static final int NO_LONGER_BYTES = 8;

        public boolean isEmpty() {
            return more.isEmpty() && noLonger.isEmpty();
        }

        public int bytes() {
            return HEADER_BYTES + more.size() * MORE_BYTES + noLonger.size() * NO_LONGER_BYTES;
        }
    }

    private final Lifetime life;
    private final LimitedMap<Long, Long> knownShips;
    private int remainingBytes;
    private int shipChanges;
    private final ShieldSync shields = new ShieldSync();
    private boolean shieldsStale = true;
    private ResourceKey<Level> shieldDimension;
    /** Where the player was when they were last told which shields are around. */
    private Vec3 shieldsFrom = Vec3.ZERO;

    /** Lasts until it is closed, at the latest until the lifetime around it ends. */
    public PlayerSyncState(Lifetime around) {
        life = around.within("what a player knows", 1);
        knownShips = new LimitedMap<>(life, MOST_SHIPS, Full.refuseNew());
    }

    @Override
    public void close() {
        life.close();
    }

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
        return shipId == 0L || knownShips.get(shipId) != null;
    }

    /**
     * Move the player's known ships towards the ones they track, new ships first, as far as this tick's share
     * allows. A quarter of it is for those to forget, if there are any: so each new one can pay for an old one, and the number does not grow
     * however fast the player flies past others. The caller passes the result on before anything else.
     */
    public ShipNews syncShips(LongSet tracked) {
        int share = Math.max(0, Math.min(SHIP_ID_BYTES_PER_TICK, remainingBytes) - ShipNews.HEADER_BYTES);
        List<Long> gone = knownShips.view().keySet().stream().filter(ship -> !tracked.contains((long) ship)).limit(share / ShipNews.NO_LONGER_BYTES).toList();
        int leaving = Math.min(gone.size(), share / 4 / ShipNews.NO_LONGER_BYTES);
        int room = Math.min(MOST_SHIPS - knownShips.size() + leaving, (share - leaving * ShipNews.NO_LONGER_BYTES) / ShipNews.MORE_BYTES);
        if (gone.size() > leaving) {
            room = Math.min(room, leaving); // one for one
        }
        List<Long> more = tracked.longStream().filter(ship -> knownShips.get(ship) == null).limit(Math.max(0, room)).boxed().toList();
        List<Long> noLonger = gone.subList(0, Math.min(gone.size(), (share - more.size() * ShipNews.MORE_BYTES) / ShipNews.NO_LONGER_BYTES));
        return record(new ShipNews(more, noLonger));
    }

    /**
     * Introduce tracked ships that this tick's cues need. A critical cue brings its ship along whatever the
     * budget; any other cue only if it still fits.
     */
    public ShipNews introduceShips(Set<Long> critical, Set<Long> other, LongSet tracked) {
        List<Long> more = new ArrayList<>(), noLonger = new ArrayList<>();
        int left = remainingBytes - ShipNews.HEADER_BYTES;
        int room = MOST_SHIPS - knownShips.size();
        Iterator<Long> gone = knownShips.view().keySet().stream().filter(ship -> !tracked.contains((long) ship)).iterator();
        for (Set<Long> ships : List.of(critical, other)) {
            for (long ship : ships) {
                boolean isCritical = ships == critical;
                boolean pending = tracked.contains(ship) && knownShips.get(ship) == null && (isCritical || !critical.contains(ship));
                if (!pending || !isCritical && (room == 0 || left < ShipNews.MORE_BYTES) || room == 0 && !gone.hasNext()) {
                    continue;
                }
                if (room == 0) {
                    noLonger.add(gone.next()); // makes room at once
                    left -= ShipNews.NO_LONGER_BYTES;
                } else {
                    room--;
                }
                more.add(ship);
                left -= ShipNews.MORE_BYTES;
            }
        }
        return record(new ShipNews(more, noLonger));
    }

    private ShipNews record(ShipNews news) {
        if (!news.isEmpty()) {
            news.noLonger().forEach(knownShips::remove); // first, as a client does it: there may be room only after that
            news.more().forEach(ship -> knownShips.put(ship, ship));
            spend(news.bytes());
            shipChanges++;
            shieldsStale = true;
        }
        return news;
    }

    /** Goes up whenever the player gets to know other ships than before. */
    public int shipChanges() {
        return shipChanges;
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
}
