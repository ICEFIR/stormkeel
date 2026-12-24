package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Strength;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntFunction;

/**
 * The shields one player has been told about, and what still has to be said. Each shield waits at most once, however
 * often it changed, and is told as it is when its turn comes: breaks first, then what is gone, new ones, other steps, and last where they were hit, the nearest first.
 */
public final class ShieldSync {
    private record Candidate(Hit hit, double away) {}

    /** What the player was told of each shield, with the step at that time. */
    private final Int2ObjectMap<Dome> known = new Int2ObjectOpenHashMap<>();
    private final IntLinkedOpenHashSet gone = new IntLinkedOpenHashSet();
    private final IntLinkedOpenHashSet unplaced = new IntLinkedOpenHashSet();
    private final IntLinkedOpenHashSet untold = new IntLinkedOpenHashSet();
    private final List<Candidate> hits = new ArrayList<>();
    private boolean reset;

    /** Another dimension: nothing the player knows is there. */
    public void forgetAll() {
        known.clear();
        gone.clear();
        unplaced.clear();
        untold.clear();
        hits.clear();
        reset = true;
    }

    /** Everything the player can see now. */
    public void see(List<Dome> visible) {
        IntLinkedOpenHashSet left = new IntLinkedOpenHashSet(known.keySet());
        unplaced.clear();
        for (Dome dome : visible) {
            Dome told = known.get(dome.id());
            left.remove(dome.id());
            gone.remove(dome.id());
            if (told == null || !told.equals(dome.withStep(told.step()))) {
                unplaced.add(dome.id());
            } else if (told.step() != dome.step()) {
                untold.add(dome.id());
            }
        }
        gone.addAll(left);
    }

    /** This shield has another strength. */
    public void changed(int id) {
        if (known.containsKey(id)) {
            untold.add(id);
        }
    }

    /**
     * Told with the next message or never: a hit is only worth seeing at once.
     *
     * @param away how far the player is from the shield, below 0 inside it. If not all find room, the nearest do, and of one shield the heaviest.
     */
    public void hit(Hit hit, double away) {
        if (away < NeutronShieldsPayload.SEEN_FROM && known.containsKey(hit.id())) {
            hits.add(new Candidate(hit, away));
        }
    }

    /**
     * As much as fits into this many bytes; null if there is nothing to say or no room for it.
     *
     * @param now a shield as it is now, or null if it is no more
     */
    public @Nullable NeutronShieldsPayload next(int bytes, IntFunction<@Nullable Dome> now) {
        hits.sort(Comparator.comparingDouble(Candidate::away).thenComparingDouble(candidate -> -candidate.hit.matters()));
        List<Hit> hitsNow = new ArrayList<>(hits.stream().map(Candidate::hit).toList());
        hits.clear();
        if (!reset && gone.isEmpty() && unplaced.isEmpty() && untold.isEmpty() && hitsNow.isEmpty()) {
            return null;
        }
        int[] left = {bytes - NeutronShieldsPayload.HEADER_BYTES};
        if (left[0] < 0) {
            return null;
        }
        List<Strength> told = new ArrayList<>();
        tell(told, left, now, true);
        List<Integer> goneNow = new ArrayList<>();
        for (IntIterator it = gone.iterator(); it.hasNext() && left[0] >= NeutronShieldsPayload.GONE_BYTES; it.remove()) {
            int id = it.nextInt();
            goneNow.add(id);
            known.remove(id);
            left[0] -= NeutronShieldsPayload.GONE_BYTES;
        }
        List<Dome> placed = new ArrayList<>();
        for (IntIterator it = unplaced.iterator(); it.hasNext(); it.remove()) {
            Dome dome = now.apply(it.nextInt());
            if (dome != null && dome.wireBytes() > left[0]) {
                break; // it waits for the next message
            }
            if (dome != null) {
                placed.add(dome);
                known.put(dome.id(), dome);
                untold.remove(dome.id());
                left[0] -= dome.wireBytes();
            }
        }
        tell(told, left, now, false);
        hitsNow.removeIf(hit -> !known.containsKey(hit.id()) || unplaced.contains(hit.id())); // on its old body it would be seen elsewhere
        hitsNow.subList(Math.min(hitsNow.size(), Math.min(NeutronShieldsPayload.MAX_HITS, left[0] / NeutronShieldsPayload.HIT_BYTES)), hitsNow.size()).clear();
        boolean first = reset;
        reset = false;
        return first || !told.isEmpty() || !goneNow.isEmpty() || !placed.isEmpty() || !hitsNow.isEmpty()
            ? new NeutronShieldsPayload(first, goneNow, placed, told, hitsNow) : null;
    }

    private void tell(List<Strength> told, int[] left, IntFunction<@Nullable Dome> now, boolean breaksOnly) {
        for (IntIterator it = untold.iterator(); it.hasNext() && left[0] >= NeutronShieldsPayload.STRENGTH_BYTES; ) {
            int id = it.nextInt();
            Dome dome = now.apply(id);
            Dome before = known.get(id);
            if (dome == null || before == null || dome.step() == before.step()) {
                it.remove();
            } else if (!breaksOnly || dome.step() == NeutronShieldsPayload.STEP_BROKEN) {
                told.add(new Strength(id, dome.step()));
                known.put(id, before.withStep(dome.step()));
                left[0] -= NeutronShieldsPayload.STRENGTH_BYTES;
                it.remove();
            }
        }
    }
}
