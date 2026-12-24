package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.life.Full;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.LimitedMap;
import dev.projectneutron.neutron.net.NeutronCloudsPayload;
import dev.projectneutron.neutron.net.NeutronCloudsPayload.Cloud;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.UUID;

/** The smoke of the last shots, and who knows of it: whoever comes near later is told of it once. */
final class Clouds {
    static final int MOST = 512;

    private static final class Kept {
        final ResourceKey<Level> dimension;
        final NeutronFlightsPayload.Round shot;
        /** In ticks in which the game went on. */
        int age;
        /** Shot in this very tick. */
        boolean isNew = true;

        Kept(ResourceKey<Level> dimension, NeutronFlightsPayload.Round shot) {
            this.dimension = dimension;
            this.shot = shot;
        }
    }

    /** A ring: the next one takes the place of the oldest. */
    private final Kept[] all = new Kept[MOST];
    private int next;
    /** Which places of the ring each player has been told of. */
    private final LimitedMap<UUID, BitSet> told;

    Clouds(Lifetime life) {
        told = new LimitedMap<>(life, NeutronSimManager.MOST_PLAYERS, Full.dropOldest());
    }

    void add(ResourceKey<Level> dimension, NeutronFlightsPayload.Round shot) {
        int at = next;
        all[at] = new Kept(dimension, shot);
        told.view().values().forEach(known -> known.clear(at));
        next = (at + 1) % MOST;
    }

    /** These shots have been sent to this player just now, so they need not be told of their smoke. */
    void sent(UUID player, List<NeutronFlightsPayload.Round> rounds) {
        for (int at = 0; at < MOST; at++) {
            Kept kept = all[at];
            if (kept != null && kept.isNew && rounds.stream().anyMatch(round -> round.id() == kept.shot.id())) {
                marksOf(player).set(at);
            }
        }
    }

    private BitSet marksOf(UUID player) {
        BitSet known = told.get(player);
        if (known == null) {
            known = new BitSet(MOST);
            told.put(player, known);
        }
        return known;
    }

    /** What this player has to be told now, the oldest first, at most so much. Not of the shots of this very tick: those are sent themselves, and who missed one hears of its smoke in the next. */
    List<Cloud> newsFor(UUID player, ResourceKey<Level> dimension, Vec3 eye, int most) {
        List<Cloud> some = new ArrayList<>();
        BitSet known = marksOf(player);
        for (int i = 0; i < MOST; i++) {
            int at = (next + i) % MOST;
            Kept kept = all[at];
            if (kept == null || kept.isNew) {
                continue;
            }
            if (!kept.dimension.equals(dimension)) {
                known.clear(at);
            } else if (!known.get(at) && some.size() < most && kept.shot.concerns(eye)) {
                known.set(at);
                some.add(new Cloud(kept.shot.muzzle(), kept.shot.speed().normalize(), kept.shot.gun(), kept.shot.id(), kept.age));
            }
        }
        return some;
    }

    /** All players have been told. @param ran whether time went on in this tick; in a frozen game smoke does not get older */
    void endSync(boolean ran) {
        for (int at = 0; at < MOST; at++) {
            if (all[at] == null) {
                continue;
            }
            all[at].age += ran || all[at].isNew ? 1 : 0;
            all[at].isNew = false;
            if (all[at].age > NeutronCloudsPayload.LASTS) {
                all[at] = null;
            }
        }
    }

    /** So many are remembered. */
    int players() {
        return told.size();
    }

    /** One who has left the server or the dimension: their game has forgotten all smoke. */
    void forget(UUID player) {
        told.remove(player);
    }
}
