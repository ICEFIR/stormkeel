package dev.projectneutron.neutron.crane;

import dev.projectneutron.neutron.crane.CraneShells.Shell;
import dev.projectneutron.neutron.crane.CraneTrip.Grab;
import dev.projectneutron.neutron.crane.CraneTrip.Hang;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import dev.projectneutron.neutron.crane.CraneTrip.Stop;
import dev.projectneutron.neutron.crane.CraneTrip.Work;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * One crane at work: where it is, what hangs in its grabs, and where every shell of its deck is. A shell is always in exactly one place, on
 * deck, in a grab or in a tray, and keeps its number.
 *
 * <p>While a trip runs nothing here changes. Where the crane is and which shell it has already lifted follows from the trip and the clock, so
 * the server and the players work out the same, and nothing is sent. Only when a trip ends or is broken off the server writes down what became of it.
 */
public final class CraneWork {
    /** What the one lever of the crane says. */
    public enum Order { READY, STOP }

    /** Of one read from the world, until {@link #wake}: no tick is after it, so the crane stands. */
    private static final long ASLEEP = Long.MAX_VALUE;

    /** A shell as one sees it. @param grab the one it hangs in, else -1. `tray`: the one it lies in, else -1; then the tray says where it is.
     *  The place in the shell itself counts only for one on deck. */
    public record Seen(Shell shell, int grab, int tray) {}

    private final CraneKind kind;
    private final CraneShells deck;
    private final Map<Integer, Shell> held = new TreeMap<>(), trays = new TreeMap<>();
    private Order order = Order.READY;
    private Pose rest;
    private CraneTrip trip;
    /** By grab, what it takes on this trip. */
    private Map<Integer, Integer> takes = Map.of();
    private long since;
    /** Of a trip from the world: how much of it had passed. */
    private long passed;

    public CraneWork(CraneKind kind) {
        this.kind = kind;
        this.deck = new CraneShells(kind.shellLong(), kind.shellRound());
        this.rest = CranePlanner.parked(kind.shape(), kind.x());
    }

    /** What lies on deck and is not on its way. For looking only; {@link #put} and {@link #take} change it. */
    public CraneShells deck() {
        return deck;
    }

    public Order order() {
        return order;
    }

    public boolean busy() {
        return trip != null;
    }

    /** By grab, what hangs in it since the last trip ended. */
    public Map<Integer, Shell> held() {
        return Collections.unmodifiableMap(held);
    }

    /** By grab, what lies in its tray. */
    public Map<Integer, Shell> trays() {
        return Collections.unmodifiableMap(trays);
    }

    private double gone(double tick) {
        return since == ASLEEP ? passed : Math.max(0, tick - since);
    }

    public Pose at(double tick) {
        return trip == null ? rest : trip.at(gone(tick));
    }

    /** Every shell there is, and who has it at this tick. */
    public List<Seen> seen(double tick) {
        List<Seen> out = new ArrayList<>();
        Map<Integer, Integer> lifted = new HashMap<>();
        Set<Integer> set = new HashSet<>();
        works(tick, (grab, work) -> {
            if (work == Work.TAKE) {
                lifted.put(takes.get(grab), grab);
            } else if (work == Work.SET) {
                set.add(grab);
            }
        });
        deck.all().forEach(shell -> out.add(new Seen(shell, lifted.getOrDefault(shell.id(), -1), -1)));
        held.forEach((grab, shell) -> out.add(set.contains(grab) ? new Seen(shell, -1, grab) : new Seen(shell, grab, -1)));
        trays.forEach((grab, shell) -> out.add(new Seen(shell, -1, grab)));
        return out;
    }

    private interface Did {
        void did(int grab, Work work);
    }

    /** What the grabs have done on this trip by now. */
    private void works(double tick, Did did) {
        for (int i = 0; trip != null && i < trip.stops().size() && trip.done(i) <= gone(tick); i++) {
            List<Grab> grabs = trip.stops().get(i).grabs();
            for (int g = 0; g < grabs.size(); g++) {
                did.did(g, grabs.get(g).work());
            }
        }
    }

    // What follows is for the server alone. Each returns whether anything changed, and so has to be told.

    public boolean order(Order next) {
        boolean other = order != next;
        order = next;
        return other;
    }

    /** Lays a new shell on deck. Returns its number, or 0 if there is no room, or if it would lie in the way down into the trays. Whoever calls this breaks off the trip first, see {@link #cut}. */
    public int put(String of, double x, double y, double z) {
        idle();
        CraneShape shape = kind.shape();
        boolean way = Math.abs(x - kind.x()) < shape.longHalf() + kind.shellLong() && kind.trays().stream().anyMatch(tray -> Math.abs(y - tray) < shape.wideHalf() + kind.shellRound());
        return way ? 0 : deck.put(of, x, y, z);
    }

    /** Takes a shell off the deck for good. Null if it does not lie there. */
    public Shell take(int id) {
        idle();
        return deck.take(id);
    }

    /** The guns take what lies in this tray. Null if it is empty. */
    public Shell feed(int tray) {
        return trays.remove(tray);
    }

    private void idle() {
        if (trip != null) {
            throw new IllegalStateException("the crane is on its way with this deck");
        }
    }

    /**
     * The next thing to do by itself, if it stands still: shells into the trays; what hangs in the grabs over the trays; new shells for the empty trays.
     *
     * @param field     all that stands there but shells
     * @param traysFree whether nothing of the guns is in the way right over the trays
     */
    public boolean next(CraneField field, boolean traysFree, long now) {
        if (trip != null || order == Order.STOP) {
            return false;
        }
        CraneDeck all = new CraneDeck(kind.shape(), field, deck);
        if (!held.isEmpty() && over()) {
            return traysFree && held.keySet().stream().noneMatch(trays::containsKey) && go(new CraneTrip(kind.shape(), rest, List.of(down(), up())), Map.of(), now);
        }
        Map<Integer, Double> goals = new TreeMap<>();
        for (int g = 0; g < kind.trays().size(); g++) {
            if (held.containsKey(g) || !trays.containsKey(g)) {
                goals.put(g, kind.trays().get(g));
            }
        }
        CraneFetch fetch = goals.isEmpty() ? null : CraneFetch.plan(all, rest, held.keySet(), new CraneFetch.Goal(kind.x(), kind.above(), goals), kind.ammunition());
        return fetch != null && go(fetch.trip(), fetch.took(), now);
    }

    /** Whether every grab that holds something hangs over its tray. */
    private boolean over() {
        return rest.x() == kind.x() && held.keySet().stream().allMatch(g -> rest.grabs().get(g).y() == kind.trays().get(g) && rest.grabs().get(g).z() == kind.above());
    }

    /** From right above into the trays. No ground is asked: a tray holds the shell between its walls, and whoever draws the machine has proved that way. No shell can be laid there, see {@link #put}. */
    private Stop down() {
        List<Grab> grabs = new ArrayList<>();
        for (int g = 0; g < rest.grabs().size(); g++) {
            grabs.add(held.containsKey(g) ? new Grab(kind.trays().get(g), kind.tray(), Work.SET) : new Grab(rest.grabs().get(g).y(), 0, Work.NOTHING));
        }
        return new Stop(kind.x(), kind.above(), grabs);
    }

    /** And up again, so that the guns have room. */
    private Stop up() {
        return new Stop(kind.x(), kind.above(), rest.grabs().stream().map(grab -> new Grab(grab.y(), 0, Work.NOTHING)).toList());
    }

    /** Whether a grab is in a tray at this tick or on its way in or out: nothing of the guns may move there then. */
    public boolean inTrays(double tick) {
        return trip != null && trip.stops().getFirst().grabs().stream().anyMatch(grab -> grab.work() == Work.SET) || at(tick).grabs().stream().anyMatch(grab -> grab.z() < kind.above()) && at(tick).x() == kind.x();
    }

    /** Whether there is anything to do by itself: only then is it worth looking at the deck. */
    public boolean wants() {
        return trip == null && order != Order.STOP && (!held.isEmpty() || trays.size() < kind.trays().size() && deck.all().stream().anyMatch(shell -> shell.kind().equals(kind.ammunition())));
    }

    /** The shells that this trip fetches, and which it has not lifted yet. So one can show on deck what the crane will do next. */
    public Set<Integer> wanted(double tick) {
        Set<Integer> out = new HashSet<>(takes.values());
        works(tick, (grab, work) -> out.remove(work == Work.TAKE ? takes.get(grab) : null));
        return out;
    }

    private boolean go(CraneTrip next, Map<Integer, Integer> take, long now) {
        if (next.length() == 0) {
            return false;
        }
        trip = next;
        takes = Map.copyOf(take);
        since = now;
        return true;
    }

    /** Every tick: writes down what became of a trip that is over. */
    public boolean tick(long now) {
        return trip != null && gone(now) >= trip.length() && end(now);
    }

    /**
     * Breaks the trip off where the crane is now; what it has lifted by then hangs in the grabs. Not while a grab moves its jaws: a shell is held
     * or it is not. Then nothing happens, and one asks again a tick later. True if the crane stands still after this.
     */
    public boolean cut(long now) {
        if (trip == null) {
            return true;
        }
        return at(now).grabs().stream().allMatch(grab -> grab.shut() == 0 || grab.shut() == 1) && end(now);
    }

    private boolean end(long now) {
        Pose stands = at(now);
        works(now, (grab, work) -> {
            if (work == Work.TAKE) {
                Shell shell = deck.take(takes.get(grab));
                held.put(grab, new Shell(shell.id(), shell.kind(), 0, 0, 0));      // from now on the grab says where it is
            } else if (work == Work.SET && held.containsKey(grab)) {
                trays.put(grab, held.remove(grab));
            }
        });
        rest = stands;
        trip = null;
        takes = Map.of();
        return true;
    }

    /** The time in between has not been: somebody was in the way. */
    public void shift(long ticks) {
        if (since != ASLEEP) {
            since += ticks;
        }
    }

    /** What was read from the world goes on from here. */
    public void wake(long now) {
        if (since == ASLEEP) {
            since = now - passed;
        }
    }

    /** For the players: with the tick at which the trip began, so one who comes late sees the same. */
    public CompoundTag tell() {
        return write(false, 0);
    }

    /** For the world: with how much of the trip has passed. The rest of it begins at {@link #wake}. */
    public CompoundTag save(long now) {
        return write(true, now);
    }

    private CompoundTag write(boolean world, long now) {
        CompoundTag tag = deck.save();
        tag.putString("order", order.name());
        tag.put("held", write(held));
        tag.put("trays", write(trays));
        tag.put("rest", write(trip == null ? rest : trip.start()));
        if (trip != null) {
            ListTag stops = new ListTag();
            for (Stop stop : trip.stops()) {
                CompoundTag one = new CompoundTag();
                one.putDouble("x", stop.x());
                one.putDouble("clear", stop.clear());
                ListTag grabs = new ListTag();
                for (Grab grab : stop.grabs()) {
                    CompoundTag to = new CompoundTag();
                    to.putDouble("y", grab.y());
                    to.putDouble("z", grab.z());
                    to.putString("work", grab.work().name());
                    grabs.add(to);
                }
                one.put("grabs", grabs);
                stops.add(one);
            }
            tag.put("stops", stops);
            CompoundTag take = new CompoundTag();
            takes.forEach((grab, id) -> take.putInt(String.valueOf(grab), id));
            tag.put("takes", take);
            if (world) {
                tag.putLong("passed", (long) gone(now));
            } else {
                tag.putLong("since", since);
            }
        }
        return tag;
    }

    private static CompoundTag write(Map<Integer, Shell> shells) {
        CompoundTag out = new CompoundTag();
        shells.forEach((grab, shell) -> {
            CompoundTag one = new CompoundTag();
            one.putInt("id", shell.id());
            one.putString("kind", shell.kind());
            out.put(String.valueOf(grab), one);
        });
        return out;
    }

    private static CompoundTag write(Pose pose) {
        CompoundTag out = new CompoundTag();
        out.putDouble("x", pose.x());
        ListTag grabs = new ListTag();
        for (Hang grab : pose.grabs()) {
            CompoundTag one = new CompoundTag();
            one.putDouble("y", grab.y());
            one.putDouble("z", grab.z());
            one.putDouble("shut", grab.shut());
            grabs.add(one);
        }
        out.put("grabs", grabs);
        return out;
    }

    /**
     * Reads both kinds. Takes what makes sense and loses no shell for the rest: if the trip does not fit this kind of crane, because its file has
     * changed or the save is damaged, the crane stands where it began, or parked, and what was in its grabs then is still in them.
     */
    public static CraneWork read(CraneKind kind, CompoundTag tag) {
        CraneWork out = new CraneWork(kind);
        out.deck.load(tag);
        out.order = Order.STOP.name().equals(tag.getString("order")) ? Order.STOP : Order.READY;
        Set<Integer> known = new HashSet<>();
        out.deck.all().forEach(shell -> known.add(shell.id()));
        read(tag.getCompound("held"), kind, known, out.held);
        read(tag.getCompound("trays"), kind, known, out.trays);
        out.deck.given(known);
        try {
            Pose start = pose(tag.getCompound("rest"));
            if (!kind.shape().holds(start)) {
                throw new IllegalArgumentException("no place for this crane");
            }
            CraneTrip trip = tag.contains("stops") ? out.trip(start, tag) : null;
            out.rest = start;
            out.trip = trip;
        } catch (IllegalArgumentException wrong) {
            out.trip = null;
            out.takes = Map.of();
        }
        if (out.trip == null) {        // a grab is shut if and only if it holds something
            List<Hang> grabs = new ArrayList<>();
            for (int g = 0; g < out.rest.grabs().size(); g++) {
                grabs.add(new Hang(out.rest.grabs().get(g).y(), out.rest.grabs().get(g).z(), out.held.containsKey(g) ? 1 : 0));
            }
            out.rest = new Pose(out.rest.x(), grabs);
        }
        return out;
    }

    private CraneTrip trip(Pose start, CompoundTag tag) {
        List<Stop> stops = new ArrayList<>();
        Map<Integer, Integer> take = new HashMap<>();
        Set<Integer> full = new HashSet<>(held.keySet());
        for (int g = 0; g < start.grabs().size(); g++) {
            must(start.grabs().get(g).shut() == (full.contains(g) ? 1 : 0));
        }
        Pose at = start;
        for (Tag one : tag.getList("stops", Tag.TAG_COMPOUND)) {
            List<Grab> grabs = new ArrayList<>();
            for (Tag to : ((CompoundTag) one).getList("grabs", Tag.TAG_COMPOUND)) {
                CompoundTag grab = (CompoundTag) to;
                grabs.add(new Grab(grab.getDouble("y"), grab.getDouble("z"), Work.valueOf(grab.getString("work"))));
            }
            Stop stop = new Stop(((CompoundTag) one).getDouble("x"), ((CompoundTag) one).getDouble("clear"), grabs);
            must(grabs.size() == start.grabs().size() && stop.clear() >= -1000 && stop.clear() <= kind.shape().high());
            for (int g = 0; g < grabs.size(); g++) {
                if (grabs.get(g).work() == Work.TAKE) {
                    Shell shell = deck.get(tag.getCompound("takes").getInt(String.valueOf(g)));
                    must(shell != null && full.add(g) && !take.containsValue(shell.id()) && shell.x() == stop.x() && shell.y() == grabs.get(g).y() && shell.z() == grabs.get(g).z());
                    take.put(g, shell.id());
                } else if (grabs.get(g).work() == Work.SET) {
                    must(full.remove(g) && !trays.containsKey(g) && stop.x() == kind.x() && grabs.get(g).y() == kind.trays().get(g) && grabs.get(g).z() == kind.tray());
                }
            }
            stops.add(stop);
            CraneTrip next = new CraneTrip(kind.shape(), at, List.of(stop));
            at = next.at(next.length());
            must(kind.shape().holds(at));
        }
        CraneTrip out = new CraneTrip(kind.shape(), start, stops);
        takes = Map.copyOf(take);
        since = tag.contains("since") ? tag.getLong("since") : ASLEEP;
        passed = Math.clamp(tag.getLong("passed"), 0, out.length());
        return out;
    }

    private static void must(boolean right) {
        if (!right) {
            throw new IllegalArgumentException("no trip of this crane");
        }
    }

    private static void read(CompoundTag from, CraneKind kind, Collection<Integer> known, Map<Integer, Shell> to) {
        for (int g = 0; g < kind.trays().size(); g++) {
            CompoundTag one = from.getCompound(String.valueOf(g));
            if (one.getInt("id") > 0 && !one.getString("kind").isEmpty() && !known.contains(one.getInt("id"))) {
                known.add(one.getInt("id"));
                to.put(g, new Shell(one.getInt("id"), one.getString("kind"), 0, 0, 0));
            }
        }
    }

    private static Pose pose(CompoundTag tag) {
        List<Hang> grabs = new ArrayList<>();
        for (Tag one : tag.getList("grabs", Tag.TAG_COMPOUND)) {
            grabs.add(new Hang(((CompoundTag) one).getDouble("y"), ((CompoundTag) one).getDouble("z"), ((CompoundTag) one).getDouble("shut")));
        }
        return new Pose(tag.getDouble("x"), grabs);
    }
}
