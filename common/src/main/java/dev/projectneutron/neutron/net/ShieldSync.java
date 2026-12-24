package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Push;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Strength;
import dev.projectneutron.neutron.sim.SheetWay;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    /** The sheets that move otherwise than was told, by shield and sheet. What each does is asked when it is told. */
    private final Map<Long, Push> pushes = new LinkedHashMap<>();
    private boolean reset;

    /** Another dimension: nothing the player knows is there. */
    public void forgetAll() {
        known.clear();
        gone.clear();
        unplaced.clear();
        untold.clear();
        hits.clear();
        pushes.clear();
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

    /** A sheet of this shield is to go somewhere else. */
    public void pushed(Push push) {
        if (known.containsKey(push.id())) {
            pushes.remove((long) push.id() << 8 | push.sheet());
            pushes.put((long) push.id() << 8 | push.sheet(), push);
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
     * @param now       a shield as it is now, or null if it is no more
     * @param pushedNow its sheets of light that are not at rest
     */
    public @Nullable NeutronShieldsPayload next(int bytes, IntFunction<@Nullable Dome> now, IntFunction<List<Push>> pushedNow) {
        hits.sort(Comparator.comparingDouble(Candidate::away).thenComparingDouble(candidate -> -candidate.hit.matters()));
        List<Hit> hitsNow = new ArrayList<>(hits.stream().map(Candidate::hit).toList());
        hits.clear();
        if (!reset && gone.isEmpty() && unplaced.isEmpty() && untold.isEmpty() && hitsNow.isEmpty() && pushes.isEmpty()) {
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
        Int2ObjectMap<List<Push>> moving = new Int2ObjectOpenHashMap<>(); // asked for once
        List<Dome> placed = new ArrayList<>();
        for (IntIterator it = unplaced.iterator(); it.hasNext(); it.remove()) {
            Dome dome = now.apply(it.nextInt());
            if (dome != null && dome.wireBytes() > left[0]) {
                break; // it waits for the next message
            }
            if (dome != null) {
                placed.add(dome);
                known.put(dome.id(), dome);
                // With its place all its sheets are at rest again for the player, so all that are not have to be told.
                pushes.values().removeIf(push -> push.id() == dome.id());
                moving.computeIfAbsent(dome.id(), pushedNow::apply).forEach(this::pushed);
                untold.remove(dome.id());
                left[0] -= dome.wireBytes();
            }
        }
        tell(told, left, now, false);
        pushes.values().removeIf(push -> !known.containsKey(push.id()));
        List<Push> pushed = new ArrayList<>();
        for (var it = pushes.values().iterator(); it.hasNext() && left[0] >= NeutronShieldsPayload.PUSH_BYTES && pushed.size() < NeutronShieldsPayload.MAX_HITS; it.remove()) {
            Push push = it.next();
            pushed.add(asItIs(push, moving.computeIfAbsent(push.id(), pushedNow::apply)));
            left[0] -= NeutronShieldsPayload.PUSH_BYTES;
        }
        hitsNow.removeIf(hit -> !known.containsKey(hit.id()) || unplaced.contains(hit.id())); // on its old body it would be seen elsewhere
        hitsNow.subList(Math.min(hitsNow.size(), Math.min(NeutronShieldsPayload.MAX_HITS, left[0] / NeutronShieldsPayload.HIT_BYTES)), hitsNow.size()).clear();
        boolean first = reset;
        reset = false;
        return first || !told.isEmpty() || !goneNow.isEmpty() || !placed.isEmpty() || !hitsNow.isEmpty() || !pushed.isEmpty()
            ? new NeutronShieldsPayload(first, goneNow, placed, told, hitsNow, pushed) : null;
    }

    /** It may have waited here for some ticks. One that is not moved any more is at its place. */
    private static Push asItIs(Push push, List<Push> moving) {
        return moving.stream().filter(now -> now.sheet() == push.sheet()).findFirst().orElseGet(() -> Push.of(push.id(), push.sheet(), SheetWay.REST));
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
