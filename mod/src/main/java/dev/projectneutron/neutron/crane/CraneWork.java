package dev.projectneutron.neutron.crane;

import dev.projectneutron.neutron.crane.CraneKind.Spot;
import dev.projectneutron.neutron.crane.CraneShells.Shell;
import dev.projectneutron.neutron.crane.CraneTrip.Grab;
import dev.projectneutron.neutron.crane.CraneTrip.Hang;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import dev.projectneutron.neutron.crane.CraneTrip.Stop;
import dev.projectneutron.neutron.crane.CraneTrip.Work;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * One crane at work: where it is, what hangs in its grabs, and where every shell of its deck is. A shell is always in exactly one place, on
 * deck, in a grab or in a tray, and keeps its number. If a change of the file takes its place away, it is left over until there is another one.
 *
 * <p>While a trip runs nothing here changes. Where the crane is and which shell it has already lifted follows from the trip and the clock, so
 * the server and the players work out the same, and nothing is sent. Only when a trip ends or is broken off the server writes down what became of it.
 */
public final class CraneWork {
    /**
     * What the one lever of the crane says. READY: shells lie ready on deck, and the guns are fed from there; that is fast. CLEAR: the guns are fed from
     * the store, and what lies on deck is stowed; that is safe. STOP: the crane stands still, but for coming up out of the trays.
     */
    public enum Order { READY, CLEAR, STOP }

    /** Of one read from the world, until {@link #wake}: no tick is after it, so the crane stands. */
    private static final long ASLEEP = Long.MAX_VALUE;

    /** A shell as one sees it. @param grab the one it hangs in, else -1. `tray`: the one it lies in, else -1; then the tray says where it is.
     *  The place in the shell itself counts only for one on deck. */
    public record Seen(Shell shell, int grab, int tray) {}

    private final CraneKind kind;
    private final CraneShells deck;
    private final Map<Integer, Shell> held = new TreeMap<>(), trays = new TreeMap<>();
    private final List<Shell> left = new ArrayList<>(), stored = new ArrayList<>();
    private Order order = Order.READY;
    private Pose rest;
    private CraneTrip trip;
    /** By grab, what it takes on this trip. */
    private Map<Integer, Integer> takes = Map.of();
    private long since;
    /** The lever has been turned: what it does now it does not finish. */
    private boolean anew;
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

    public CraneKind kind() {
        return kind;
    }

    /** Shells for which there was no place after a change of the file. They come back as soon as there is one. */
    public List<Shell> left() {
        return Collections.unmodifiableList(left);
    }

    /** What is in the store and does not lie ready under the hatch. */
    public List<Shell> stored() {
        return Collections.unmodifiableList(stored);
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
        Map<Integer, Seen> down = new HashMap<>();
        works(tick, (stop, grab, place) -> {
            if (place.work() == Work.TAKE) {
                lifted.put(takes.get(grab), grab);
            } else if (place.work() == Work.SET) {
                Shell shell = held.containsKey(grab) ? held.get(grab) : deck.get(takes.get(grab));
                down.put(shell.id(), tray(stop, grab, place) ? new Seen(shell, -1, grab) : new Seen(at(shell, stop.x(), place.y(), place.z()), -1, -1));
            }
        });
        deck.all().forEach(shell -> out.add(down.getOrDefault(shell.id(), new Seen(shell, lifted.getOrDefault(shell.id(), -1), -1))));
        held.forEach((grab, shell) -> out.add(down.getOrDefault(shell.id(), new Seen(shell, grab, -1))));
        trays.forEach((grab, shell) -> out.add(new Seen(shell, -1, grab)));
        return out;
    }

    private static Shell at(Shell shell, double x, double y, double z) {
        return new Shell(shell.id(), shell.kind(), x, y, z);
    }

    /** Whether this is the place of a tray, and not one on deck or in the store. */
    private boolean tray(Stop stop, int grab, Grab place) {
        return stop.x() == kind.x() && place.y() == kind.trays().get(grab) && place.z() == kind.tray();
    }

    /** Whether the crane sets shells down here by itself: on a cradle or into the store. */
    private boolean place(Stop stop, Grab place) {
        Spot spot = new Spot(stop.x(), place.y(), place.z());
        return kind.cradles().contains(spot) || kind.store() != null && kind.store().ready().contains(spot);
    }

    private interface Did {
        void did(Stop stop, int grab, Grab place);
    }

    /** What the grabs have done on this trip by now. */
    private void works(double tick, Did did) {
        for (int i = 0; trip != null && i < trip.stops().size() && trip.done(i) <= gone(tick); i++) {
            List<Grab> grabs = trip.stops().get(i).grabs();
            for (int g = 0; g < grabs.size(); g++) {
                did.did(trip.stops().get(i), g, grabs.get(g));
            }
        }
    }

    // What follows is for the server alone. Each returns whether anything changed, and so has to be told.

    public boolean order(Order next) {
        boolean other = order != next;
        order = next;
        anew |= other;
        return other;
    }

    /** Lays a new shell on deck. Returns its number, or 0 if there is no room, or if it would lie in the way down into the trays. Whoever calls this breaks off the trip first, see {@link #cut}. */
    public int put(String of, double x, double y, double z) {
        idle();
        return kind.inWay(x, y) ? 0 : deck.put(of, x, y, z);
    }

    /** Takes a shell off the deck for good. Null if it does not lie there. */
    public Shell take(int id) {
        idle();
        return deck.take(id);
    }

    /** Puts a new shell into the store. Returns its number, or 0 if there is no store or no room in it. */
    public int stock(String of) {
        int id = kind.store() == null || of.isEmpty() || room() < 1 ? 0 : deck.number();
        if (id > 0) {
            stored.add(new Shell(id, of, 0, 0, 0));
        }
        return id;
    }

    /** How many shells the store can still take. */
    private int room() {
        return kind.store().holds() - stored.size() - (int) deck.all().stream().filter(this::ready).count();
    }

    /** Whether this shell lies ready under the hatch. */
    private boolean ready(Shell shell) {
        return kind.store() != null && kind.store().ready().contains(new Spot(shell.x(), shell.y(), shell.z()));
    }

    /** The next shells of the store are brought under the hatch. */
    private boolean serve() {
        boolean told = false;
        for (Spot spot : kind.store() == null ? List.<Spot>of() : kind.store().ready()) {
            Shell next = stored.stream().filter(this::ammunition).findFirst().orElse(null);
            if (next != null && deck.lay(at(next, spot.x(), spot.y(), spot.z()))) {
                stored.remove(next);
                told = true;
            }
        }
        return told;
    }

    /** What lies under the hatch is stowed, so that there is room for more. Returns what lay there. */
    private List<Shell> stow() {
        List<Shell> all = deck.all().stream().filter(this::ready).toList();
        List<Shell> stowed = all.subList(0, Math.clamp(kind.store().holds() - stored.size(), 0, all.size()));
        stowed.forEach(shell -> stored.add(at(deck.take(shell.id()), 0, 0, 0)));
        return stowed;
    }

    private boolean ammunition(Shell shell) {
        return shell.kind().equals(kind.ammunition());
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
     * The next thing to do by itself, if it stands still: out of the trays; shells into the trays; what hangs in the grabs over the trays; new
     * shells for the empty trays. The first of these it does whatever the lever says, for a grab in a tray holds up the guns.
     *
     * @param field     all that stands there but shells
     * @param traysFree whether nothing of the guns is in the way right over the trays
     */
    public boolean next(CraneField field, boolean traysFree, long now) {
        if (trip != null) {
            return false;
        }
        if (inTrays(now)) {
            return go(new CraneTrip(kind.shape(), rest, List.of(up())), Map.of(), now);
        }
        boolean laid = lay(field);
        return order != Order.STOP && work(field, traysFree, now) || laid;
    }

    /**
     * In this order: down into the trays; shells for empty trays; what hangs in a grab whose tray is full goes back; then the deck is filled or cleared.
     * Whichever way the lever stands, no tray stays empty while there is any shell for it: the lever only says where to look first.
     */
    private boolean work(CraneField field, boolean traysFree, long now) {
        Set<Integer> bring = new TreeSet<>(held.keySet());
        bring.removeAll(trays.keySet());
        if (!bring.isEmpty() && bring.stream().allMatch(this::over)) {
            return traysFree && go(new CraneTrip(kind.shape(), rest, List.of(down(bring), up())), Map.of(), now);
        }
        CraneDeck all = new CraneDeck(kind.shape(), field, deck);
        Map<Integer, Double> goals = new TreeMap<>();
        for (int g = 0; g < kind.trays().size(); g++) {
            if (!trays.containsKey(g)) {
                goals.put(g, kind.trays().get(g));
            }
        }
        boolean told = false;
        if (!goals.isEmpty()) {
            CraneFetch.Goal guns = new CraneFetch.Goal(kind.x(), kind.above(), goals, false);
            told = order == Order.CLEAR && serve();
            CraneFetch fetch = CraneFetch.plan(all, rest, bring, guns, shell -> ammunition(shell) && ready(shell) == (order == Order.CLEAR));
            if (fetch == null || fetch.took().size() + bring.size() < goals.size()) {
                told |= serve();
                CraneFetch any = CraneFetch.plan(all, rest, bring, guns, this::ammunition);
                fetch = fetch == null || any != null && any.took().size() > fetch.took().size() ? any : fetch;
            }
            if (fetch != null) {
                return go(fetch.trip(), fetch.took(), now);
            }
        }
        if (!bring.isEmpty()) {
            return told;        // the way to the trays is closed, and it keeps what it holds
        }
        return order == Order.READY ? fill(all, now) || (!held.isEmpty() && clear(all, now)) || told : clear(all, now) || (!held.isEmpty() && fill(all, now)) || told;
    }

    /** Fills the cradles on deck from the store, or with what hangs in the grabs. */
    private boolean fill(CraneDeck all, long now) {
        List<Spot> free = kind.cradles().stream().filter(spot -> deck.fits(spot.x(), spot.y(), spot.z())).toList();
        boolean told = !free.isEmpty() && held.size() < kind.trays().size() && serve();
        return carry(all, free, this::ready, now) || told;
    }

    /** Stows what lies on deck, and what hangs in the grabs. */
    private boolean clear(CraneDeck all, long now) {
        if (kind.store() == null || held.isEmpty() && deck.all().stream().allMatch(this::ready)) {
            return false;
        }
        List<Shell> stowed = stow();
        if (carry(all, kind.store().ready().stream().limit(Math.max(0, room())).toList(), shell -> !ready(shell), now)) {
            return true;
        }
        for (Shell shell : stowed) {        // nothing comes, so nothing has changed
            stored.removeLast();
            deck.lay(shell);
        }
        return false;
    }

    /** One trip to one line of these places, the one that takes the most. What hangs in the grabs comes first. */
    private boolean carry(CraneDeck all, List<Spot> free, Predicate<Shell> which, long now) {
        CraneFetch best = null;
        for (double x : new TreeSet<>(free.stream().map(Spot::x).toList())) {
            for (double z : new TreeSet<>(free.stream().filter(spot -> spot.x() == x).map(Spot::z).toList())) {
                List<Double> ys = free.stream().filter(spot -> spot.x() == x && spot.z() == z).map(Spot::y).sorted().toList();
                Map<Integer, Double> goals = share(all, x, z, ys, 0, -kind.shape().side());
                if (goals.keySet().containsAll(held.keySet())) {
                    CraneFetch fetch = CraneFetch.plan(all, rest, held.keySet(), new CraneFetch.Goal(x, z, goals, true), which);
                    best = fetch != null && (best == null || fetch.took().size() > best.took().size()) ? fetch : best;
                }
            }
        }
        return best != null && go(best.trip(), best.took(), now);
    }

    /**
     * By grab, a place in this line for as many as can stand there together; first of all for those that hold something.
     *
     * @param least where this grab may stand at the least, for those before it. One that gets no place needs its room between the others all the same.
     */
    private Map<Integer, Double> share(CraneDeck all, double x, double z, List<Double> ys, int grab, double least) {
        if (grab == kind.shape().grabs()) {
            return Map.of();
        }
        double apart = kind.shape().apart();
        Map<Integer, Double> best = share(all, x, z, ys, grab + 1, least + apart);
        for (double y : ys) {
            if (y < least - CraneShape.TOUCH || all.hinders(grab, x, y, z, List.of()) != null) {
                continue;
            }
            Map<Integer, Double> one = new TreeMap<>(share(all, x, z, ys, grab + 1, y + apart));
            one.put(grab, y);
            if (worth(one) > worth(best)) {
                best = one;
            }
        }
        return best;
    }

    private int worth(Map<Integer, Double> goals) {
        return goals.keySet().stream().mapToInt(grab -> held.containsKey(grab) ? 10 : 1).sum();
    }

    /** Finds a place on deck for what is left over: its old one, or the first one from which a grab could fetch it. True if any found one. */
    private boolean lay(CraneField field) {
        return left.removeIf(shell -> lay(field, shell));
    }

    private boolean lay(CraneField field, Shell shell) {
        CraneShape shape = kind.shape();
        if (reached(field, shell.x(), shell.y(), shell.z()) && deck.lay(shell)) {
            return true;
        }
        for (double x = Math.ceil(shape.near()); x <= shape.far(); x++) {
            for (double y = Math.ceil(-shape.side()); y <= shape.side(); y++) {
                double z = field.top(x - kind.shellLong(), x + kind.shellLong(), y - kind.shellRound(), y + kind.shellRound()) + kind.lies();
                if (reached(field, x, y, z) && deck.lay(new Shell(shell.id(), shell.kind(), x, y, z))) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean reached(CraneField field, double x, double y, double z) {
        CraneDeck all = new CraneDeck(kind.shape(), field, deck);
        for (int g = 0; g < kind.shape().grabs(); g++) {
            Hang grab = rest.grabs().get(g);
            if (Math.abs(x - rest.x()) < kind.shape().longHalf() + kind.shellLong() && Math.abs(y - grab.y()) < kind.shape().wideHalf() + kind.shellRound()) {
                return false;       // the crane itself is there
            }
        }
        return !kind.inWay(x, y) && IntStream.range(0, kind.shape().grabs()).anyMatch(g -> all.hinders(g, x, y, z, List.of()) == null);
    }

    /** Whether this grab hangs right over its tray. */
    private boolean over(int grab) {
        return rest.x() == kind.x() && rest.grabs().get(grab).y() == kind.trays().get(grab) && rest.grabs().get(grab).z() == kind.above();
    }

    /** From right above into the trays. No ground is asked: a tray holds the shell between its walls, and whoever draws the machine has proved that way. No shell can be laid there, see {@link #put}. */
    private Stop down(Set<Integer> bring) {
        List<Grab> grabs = new ArrayList<>();
        for (int g = 0; g < rest.grabs().size(); g++) {
            grabs.add(bring.contains(g) ? new Grab(kind.trays().get(g), kind.tray(), Work.SET) : new Grab(rest.grabs().get(g).y(), 0, Work.NOTHING));
        }
        return new Stop(kind.x(), kind.above(), grabs);
    }

    /** And up again, so that the guns have room. */
    private Stop up() {
        return new Stop(kind.x(), kind.above(), rest.grabs().stream().map(grab -> new Grab(grab.y(), 0, Work.NOTHING)).toList());
    }

    /** Whether a grab is in a tray at this tick or on its way in or out: nothing of the guns may move there then. */
    public boolean inTrays(double tick) {
        return trip != null && down(trip.stops().getFirst()) || at(tick).grabs().stream().anyMatch(grab -> grab.z() < kind.above()) && at(tick).x() == kind.x();
    }

    private boolean down(Stop stop) {
        return IntStream.range(0, stop.grabs().size()).anyMatch(g -> stop.grabs().get(g).work() == Work.SET && tray(stop, g, stop.grabs().get(g)));
    }

    /** Whether there is anything to do by itself: only then is it worth looking at the deck. */
    public boolean wants() {
        if (trip != null || order == Order.STOP) {
            return trip == null && (inTrays(since) || !left.isEmpty());
        }
        boolean shells = !stored.isEmpty() || !deck.all().isEmpty();
        return inTrays(since) || !left.isEmpty() || !held.isEmpty() || shells && trays.size() < kind.trays().size()
            || order == Order.CLEAR && kind.store() != null && !deck.all().stream().allMatch(this::ready) && room() > 0
            || order == Order.READY && (!stored.isEmpty() || deck.all().stream().anyMatch(this::ready)) && kind.cradles().stream().anyMatch(spot -> deck.fits(spot.x(), spot.y(), spot.z()));
    }

    /** The shells that this trip fetches, and which it has not lifted yet. So one can show on deck what the crane will do next. */
    public Set<Integer> wanted(double tick) {
        Set<Integer> out = new HashSet<>(takes.values());
        works(tick, (stop, grab, place) -> out.remove(place.work() == Work.TAKE ? takes.get(grab) : null));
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

    /** Every tick: writes down what became of a trip that is over, or that the lever has ended. */
    public boolean tick(long now) {
        boolean ends = trip != null && gone(now) >= trip.length() && end(now) || anew && trip != null && cut(now);
        anew &= trip != null;
        return ends;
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
        works(now, (stop, grab, place) -> {
            if (place.work() == Work.TAKE) {
                held.put(grab, at(deck.take(takes.get(grab)), 0, 0, 0));      // from now on the grab says where it is
            } else if (place.work() == Work.SET && held.containsKey(grab)) {
                Shell shell = held.remove(grab);
                if (tray(stop, grab, place)) {
                    trays.put(grab, shell);
                } else if (!deck.lay(at(shell, stop.x(), place.y(), place.z()))) {
                    left.add(shell);
                }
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
        ListTag over = new ListTag();
        left.forEach(shell -> over.add(CraneShells.write(shell)));
        tag.put("left", over);
        ListTag below = new ListTag();
        stored.forEach(shell -> below.add(CraneShells.write(shell)));
        tag.put("stored", below);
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
     * Reads both kinds, whatever is in them, and also what another kind of crane has written. No shell is lost by it: one without a place is left
     * over. If the trip does not fit this kind, the crane stands where it began, or else parked, and what was in its grabs then is still there.
     */
    public static CraneWork read(CraneKind kind, CompoundTag tag) {
        CraneWork out = new CraneWork(kind);
        out.left.addAll(out.deck.load(tag));
        List.copyOf(out.deck.all()).stream().filter(shell -> kind.inWay(shell.x(), shell.y())).forEach(shell -> out.left.add(out.deck.take(shell.id())));      // the trays may be elsewhere now
        out.order = Arrays.stream(Order.values()).filter(order -> order.name().equals(tag.getString("order"))).findFirst().orElse(Order.READY);
        Set<Integer> known = new HashSet<>();
        out.deck.all().forEach(shell -> known.add(shell.id()));
        out.left.forEach(shell -> known.add(shell.id()));
        for (String list : List.of("left", "stored")) {
            for (Tag one : tag.getList(list, Tag.TAG_COMPOUND)) {
                Shell shell = CraneShells.read((CompoundTag) one);
                if (shell != null && known.add(shell.id())) {
                    (list.equals("stored") && kind.store() != null && out.stored.size() < kind.store().holds() ? out.stored : out.left).add(shell);
                }
            }
        }
        out.read(tag.getCompound("held"), known, out.held);
        out.read(tag.getCompound("trays"), known, out.trays);
        out.deck.given(known);
        try {
            Pose start = pose(tag.getCompound("rest"));
            must(kind.shape().holds(start));
            out.rest = start;
            out.trip = tag.contains("stops") ? out.trip(start, tag) : null;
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
                    must(full.remove(g) && (tray(stop, g, grabs.get(g)) ? !trays.containsKey(g) : place(stop, grabs.get(g))));
                }
            }
            stops.add(stop);
            must(Double.isFinite(stop.x()));
            CraneTrip next = new CraneTrip(kind.shape(), at, List.of(stop));
            at = next.at(next.length());
            must(kind.shape().holds(at));
        }
        must(!stops.isEmpty());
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

    /** What hangs in grabs or lies in trays. If this kind has no such grab, it is left over. */
    private void read(CompoundTag from, Collection<Integer> known, Map<Integer, Shell> to) {
        for (String key : from.getAllKeys().stream().sorted().toList()) {
            CompoundTag one = from.getCompound(key);
            int id = one.getInt("id");
            if (id > 0 && id < Integer.MAX_VALUE && !one.getString("kind").isEmpty() && !known.contains(id)) {
                known.add(id);
                Shell shell = new Shell(id, one.getString("kind"), 0, 0, 0);
                int grab = key.matches("[0-9]") ? Integer.parseInt(key) : -1;
                if (grab >= 0 && grab < kind.trays().size()) {
                    to.put(grab, shell);
                } else {
                    left.add(shell);
                }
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
