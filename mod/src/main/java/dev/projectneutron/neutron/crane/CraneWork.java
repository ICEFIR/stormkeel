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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/**
 * One crane at work: where it is, what hangs in its grabs, and where every shell of its deck is. A shell is always in exactly one place, on
 * deck, in a grab, in a tray or in the store, and keeps its number. Only {@link #settle} puts one anywhere, and refuses what a place cannot take;
 * then the shell is left over until there is another place for it.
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

    /** A shell as one sees it. @param grab the one it hangs in, else -1. `tray`: the one it lies in, else -1; then the tray says where it is.
     *  The place in the shell itself counts only for one on deck. */
    public record Seen(Shell shell, int grab, int tray) {}

    /** Of equally good places for shells on deck it looks at so many before it takes the nearest. */
    private static final int ENOUGH = 12;

    private final CraneKind kind;
    private CraneShells deck;
    private final Map<Integer, Shell> held = new TreeMap<>(), trays = new TreeMap<>();
    private final List<Shell> left = new ArrayList<>(), stored = new ArrayList<>();      // what is left over comes back in this order, and the store gives its first one first
    private Order order = Order.READY;
    private Pose rest;
    private CraneTrip trip;
    /** By grab, what it takes on this trip. */
    private Map<Integer, Integer> takes = Map.of();
    private long since;
    /** At the last decision a shell could not come up under the hatch, for a grab hangs there. */
    private boolean inItsWay;
    /** The lever has been turned: what it does now it does not finish. */
    private boolean anew;
    /** It only rolls home, and stops for anything else there is to do. */
    private boolean homeward;

    public CraneWork(CraneKind kind) {
        this.kind = kind;
        this.deck = new CraneShells(kind.shellLong(), kind.shellRound());
        this.rest = kind.home() == null ? CranePlanner.parked(kind.shape(), kind.x()) : home();
    }

    private Pose home() {
        return new Pose(kind.home(), kind.trays().stream().map(y -> new Hang(y, kind.shape().high(), 0)).toList());
    }

    /** Whether it has a place to rest and stands elsewhere, with nothing in its grabs. */
    private boolean away() {
        return kind.home() != null && held.isEmpty() && !(rest.x() == kind.home() && IntStream.range(0, rest.grabs().size()).allMatch(g ->
            rest.grabs().get(g).y() == kind.trays().get(g) && rest.grabs().get(g).z() == kind.shape().high()));
    }

    /** Up, and to where it rests. */
    private boolean goHome(CraneField field, long now) {
        homeward = away() && new CraneDeck(kind.shape(), field, deck, kind.cradles()).rolls(rest.x(), kind.home())
            && go(new CraneTrip(kind.shape(), rest, List.of(new Stop(kind.home(), kind.shape().high(), kind.trays().stream().map(y -> new Grab(y, 0, Work.NOTHING)).toList()))), Map.of(), now);
        return homeward;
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
        return Math.max(0, tick - since);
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
    private boolean place(int grab, Spot spot) {
        return kind.cradles().contains(spot) || kind.store() != null && kind.store().place(grab).equals(spot);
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
        anew |= other && trip != null;
        return other;
    }

    /** Lays a new shell on deck. Returns its number, or 0 if there is no room, or if it would lie in the way down into the trays. Whoever calls this breaks off the trip first, see {@link #cut}. */
    public int put(String of, double x, double y, double z) {
        idle();
        int id = deck.number();
        return !of.isEmpty() && settle(new Shell(id, of, x, y, z), Place.DECK, 0) ? id : 0;
    }

    /** Takes a shell off the deck for good. Null if it does not lie there. */
    public Shell take(int id) {
        idle();
        return deck.take(id);
    }

    /** Puts a new shell into the store. Returns its number, or 0 if there is no store. */
    public int stock(String of) {
        int id = deck.number();
        anew |= homeward;
        return !of.isEmpty() && settle(new Shell(id, of, 0, 0, 0), Place.STORE, 0) ? id : 0;
    }

    private enum Place { DECK, GRAB, TRAY, STORE, LEFT }

    /**
     * The only way for a shell to get anywhere. False if this place cannot take it, and then nothing has happened: a grab and a tray hold one, a tray only
     * what the guns can fire, and on deck two never lie in one place nor any in the way to the trays. Whoever calls it has taken the shell from where it was.
     *
     * @param at the number of the grab or tray. On deck the shell itself says where it lies
     */
    private boolean settle(Shell shell, Place to, int at) {
        Shell bare = at(shell, 0, 0, 0);
        return shell.id() > 0 && switch (to) {
            case DECK -> !kind.inWay(shell.x(), shell.y()) && deck.lay(shell);
            case GRAB -> at >= 0 && at < kind.trays().size() && held.putIfAbsent(at, bare) == null;
            case TRAY -> at >= 0 && at < kind.trays().size() && ammunition(shell) && trays.putIfAbsent(at, bare) == null;
            case STORE -> kind.store() != null && stored.add(bare);
            case LEFT -> left.add(shell);
        };
    }

    private void settleOrLeave(Shell shell, Place to, int at) {
        if (!settle(shell, to, at)) {
            settle(shell, Place.LEFT, 0);
        }
    }

    private boolean ammunition(Shell shell) {
        return shell.kind().equals(kind.ammunition());
    }

    /** Whether this shell lies ready under the hatch, and so belongs to the store. */
    private boolean ready(Shell shell) {
        return kind.store() != null && shell.x() == kind.store().x() && shell.z() == kind.store().z() && kind.store().places().contains(shell.y());
    }

    /** The guns take what lies in this tray. Null if it is empty. */
    public Shell feed(int tray) {
        anew |= homeward;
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
        return order != Order.STOP && (work(field, traysFree, now) || goHome(field, now) || clearsTheHatch(now)) || laid;
    }

    private boolean clearsTheHatch(long now) {
        homeward = holdsTheHatch() && rise(now);
        return homeward;
    }

    /** The hatch as it would be with some shells laid ready, and the trip planned over just that deck. */
    private record Plan(CraneShells deck, List<Shell> stored, CraneFetch fetch, int preferred) {
        boolean better(@Nullable Plan than) {
            return than == null || fetch.took().size() > than.fetch.took().size() || fetch.took().size() == than.fetch.took().size()
                && (preferred > than.preferred || preferred == than.preferred && fetch.trip().length() < than.fetch.trip().length());
        }
    }

    /**
     * In this order: down into the trays; shells for empty trays; what hangs in a grab and no tray can take goes away; then the deck is filled or cleared.
     * Whichever way the lever stands, no tray stays empty while there is any shell for it: the lever only says where to look first.
     */
    private boolean work(CraneField field, boolean traysFree, long now) {
        inItsWay = false;
        Set<Integer> bring = new TreeSet<>(), spare = new TreeSet<>(), foreign = new TreeSet<>();
        held.forEach((grab, shell) -> (ammunition(shell) ? trays.containsKey(grab) ? spare : bring : foreign).add(grab));
        if (!bring.isEmpty() && bring.stream().allMatch(this::over)) {
            return traysFree && go(new CraneTrip(kind.shape(), rest, List.of(down(bring), up())), Map.of(), now);
        }
        if (go(feed(field, bring), now)) {
            return true;
        }
        Set<Integer> all = new TreeSet<>(spare);
        all.addAll(foreign);
        boolean goes = order == Order.CLEAR ? go(stow(field, all, true), now) || go(fill(field, all, false), now)
            : go(stow(field, foreign, false), now) || go(fill(field, spare, true), now) || go(stow(field, spare, false), now) || go(fill(field, foreign, false), now);
        return goes || inItsWay && rise(now);
    }

    /** Straight up, with whatever it holds. */
    private boolean rise(long now) {
        return go(new CraneTrip(kind.shape(), rest, List.of(new Stop(rest.x(), kind.shape().high(), rest.grabs().stream().map(grab -> new Grab(grab.y(), 0, Work.NOTHING)).toList()))), Map.of(), now);
    }

    /** Whether it hangs in a hatch that could shut. With nothing to do it rises out of it, also if it has no place to rest at. */
    private boolean holdsTheHatch() {
        return ahead() > 0 && below(rest);
    }

    /** Whether a grab hangs so low that a shell which comes up under the hatch there would run into it. Then the crane rises first. */
    private boolean stands(Spot spot) {
        CraneShape shape = kind.shape();
        return Math.abs(spot.x() - rest.x()) < shape.longHalf() + kind.shellLong() - CraneShape.TOUCH && rest.grabs().stream().anyMatch(grab ->
            Math.abs(spot.y() - grab.y()) < shape.wideHalf() + kind.shellRound() - CraneShape.TOUCH && grab.z() - shape.feet() < spot.z() + kind.shellRound() - CraneShape.TOUCH);
    }

    /**
     * The deck with shells from the store under the hatch for just these grabs, and all others stowed. Null if there are too few or one finds no room.
     * Nothing has changed by that until {@link #go(Plan, long)}: a trip is planned over the very deck on which it then runs.
     */
    private @Nullable Plan serve(Set<Integer> grabs) {
        CraneShells next = deck.copy();
        List<Shell> below = new ArrayList<>(stored);
        for (Shell shell : deck.all()) {
            if (ready(shell) && !(ammunition(shell) && grabs.contains(kind.store().places().indexOf(shell.y())))) {
                below.addFirst(at(next.take(shell.id()), 0, 0, 0));
            }
        }
        for (int grab : grabs) {
            Spot spot = kind.store().place(grab);
            if (next.all().stream().noneMatch(shell -> ready(shell) && shell.y() == spot.y())) {
                Shell shell = below.stream().filter(this::ammunition).findFirst().orElse(null);
                if (shell == null) {
                    return null;
                }
                if (stands(spot)) {
                    inItsWay = true;
                    return null;
                }
                if (!next.lay(at(shell, spot.x(), spot.y(), spot.z()))) {
                    return null;
                }
                below.remove(shell);
            }
        }
        return new Plan(next, below, null, 0);
    }

    private Map<Integer, Double> places(Collection<Integer> grabs, List<Double> ys) {
        Map<Integer, Double> out = new TreeMap<>();
        grabs.forEach(grab -> out.put(grab, ys.get(grab)));
        return out;
    }

    /** A trip over this deck to a line that lies across the rails. What hangs in grabs whose place is closed rides along. Null if there is none. */
    private @Nullable Plan over(@Nullable Plan served, CraneField field, Set<Integer> loaded, CraneFetch.Goal goal, Predicate<Shell> which, Predicate<Shell> preferred) {
        if (served == null) {
            return null;
        }
        CraneDeck all = new CraneDeck(kind.shape(), field, served.deck, kind.cradles());
        Set<Integer> bring = new TreeSet<>(loaded);
        bring.removeIf(grab -> !goal.y().containsKey(grab) || all.hinders(grab, goal.x(), goal.y().get(grab), goal.z(), List.of()) != null);
        Map<Integer, Double> places = new TreeMap<>(goal.y());
        places.keySet().removeIf(grab -> loaded.contains(grab) && !bring.contains(grab));
        CraneFetch fetch = CraneFetch.plan(all, rest, bring, new CraneFetch.Goal(goal.x(), goal.z(), places, goal.down()), which);
        return fetch == null || fetch.trip().length() == 0 ? null : new Plan(served.deck, served.stored, fetch, (int) fetch.took().values().stream().filter(id -> preferred.test(served.deck.get(id))).count());
    }

    /** Shells for the empty trays: as many as there is any way to bring, and of those as many as possible from where the lever says. */
    private @Nullable Plan feed(CraneField field, Set<Integer> bring) {
        Set<Integer> fetch = new TreeSet<>(), goals = new TreeSet<>(bring);
        for (int g = 0; g < kind.trays().size(); g++) {
            if (!trays.containsKey(g) && !held.containsKey(g)) {
                fetch.add(g);
            }
        }
        goals.addAll(fetch);
        if (goals.isEmpty()) {
            return null;
        }
        CraneFetch.Goal guns = new CraneFetch.Goal(kind.x(), kind.above(), places(goals, kind.trays()), false);
        Predicate<Shell> preferred = shell -> ready(shell) == (order == Order.CLEAR);
        Plan best = null;
        for (Set<Integer> served : kind.store() == null ? List.of(Set.<Integer>of()) : some(fetch, order == Order.CLEAR)) {
            for (Predicate<Shell> which : List.<Predicate<Shell>>of(shell -> ammunition(shell) && preferred.test(shell), this::ammunition)) {
                Plan plan = over(serve(served), field, bring, guns, which, preferred);
                best = plan != null && plan.better(best) ? plan : best;
                if (best != null && best.preferred == fetch.size()) {
                    return best;
                }
            }
        }
        return best;
    }

    /** Every choice of these grabs, the fewest or the most first. */
    private static List<Set<Integer>> some(Set<Integer> grabs, boolean mostFirst) {
        List<Integer> all = List.copyOf(grabs);
        List<Set<Integer>> out = new ArrayList<>();
        for (int bits = 0; bits < 1 << all.size(); bits++) {
            Set<Integer> one = new TreeSet<>();
            for (int i = 0; i < all.size(); i++) {
                if ((bits >> i & 1) == 1) {
                    one.add(all.get(i));
                }
            }
            out.add(one);
        }
        out.sort(Comparator.comparingInt((Set<Integer> one) -> mostFirst ? -one.size() : one.size()));
        return out;
    }

    /** Into the store: what hangs in these grabs, and if the deck is to be cleared, what lies there. */
    private @Nullable Plan stow(CraneField field, Set<Integer> loaded, boolean deckToo) {
        Set<Integer> grabs = new TreeSet<>(loaded);
        for (int g = 0; deckToo && g < kind.trays().size(); g++) {
            if (!held.containsKey(g)) {
                grabs.add(g);
            }
        }
        if (kind.store() == null || grabs.isEmpty()) {
            return null;
        }
        Plan clear = serve(Set.of()), plan = over(clear, field, loaded, new CraneFetch.Goal(kind.store().x(), kind.store().z(), places(grabs, kind.store().places()), true), shell -> deckToo, shell -> true);
        return plan != null || !deckToo ? plan : off(clear, field);
    }

    /** What lies over the hatch itself, which is free for it once it hangs in the grab. */
    private @Nullable Plan off(Plan clear, CraneField field) {
        Plan best = null;
        for (Shell shell : clear.deck.all()) {
            for (int g = 0; g < kind.trays().size(); g++) {
                Plan plan = held.containsKey(g) ? null : alone(clear, field, g, shell, kind.store().place(g));
                best = plan != null && plan.better(best) ? plan : best;
            }
        }
        return best;
    }

    /** One grab takes one shell to one place, which only that shell may cover. {@link CraneFetch} wants all places to be free before the trip begins, so what it cannot do is tried like this. */
    private @Nullable Plan alone(Plan served, CraneField field, int grab, Shell shell, Spot to) {
        CraneDeck all = new CraneDeck(kind.shape(), field, served.deck, kind.cradles());
        Stop take = CranePlanner.take(all, Set.of(), rest, Map.of(grab, shell.id())).stop();
        if (take == null) {
            return null;
        }
        CraneTrip up = new CraneTrip(kind.shape(), rest, List.of(take));
        Stop set = CranePlanner.go(all, Set.of(shell.id()), up.at(up.length()), to.x(), Map.of(grab, new CranePlanner.Place(to.y(), to.z(), true))).stop();
        return set == null ? null : new Plan(served.deck, served.stored, new CraneFetch(new CraneTrip(kind.shape(), rest, List.of(take, set)), Map.of(grab, shell.id())), 1);
    }

    /** Onto the cradles: what hangs in these grabs, and if the deck is to be made ready, shells from the store. The most that one line takes, and of those the shortest way. */
    private @Nullable Plan fill(CraneField field, Set<Integer> loaded, boolean fromStore) {
        long below = !fromStore || kind.store() == null ? 0 : Stream.concat(stored.stream(), deck.all().stream().filter(this::ready)).filter(this::ammunition).count();
        CraneDeck empty = new CraneDeck(kind.shape(), field, kind.store() == null ? deck : serve(Set.of()).deck, kind.cradles());
        Map<Integer, List<Spot>> free = new TreeMap<>();
        for (int g = 0; g < kind.trays().size(); g++) {
            int grab = g;
            if (loaded.contains(g) || below > 0 && !held.containsKey(g)) {
                free.put(g, kind.cradles().stream().filter(spot -> empty.hinders(grab, spot.x(), spot.y(), spot.z(), List.of()) == null).toList());
            }
        }
        List<Map<Integer, Spot>> choices = new ArrayList<>();
        for (Spot line : kind.cradles().stream().map(spot -> new Spot(spot.x(), 0, spot.z())).distinct().toList()) {
            choose(free, line, 0, -kind.shape().side(), below, new TreeMap<>(), choices);
        }
        choices.sort(Comparator.comparingInt((Map<Integer, Spot> one) -> -worth(one)));
        Plan best = null;
        int looks = 0;
        for (Map<Integer, Spot> one : choices) {
            if (best != null && (looks++ >= ENOUGH || worth(one) < best.preferred)) {
                break;
            }
            Set<Integer> served = new TreeSet<>(one.keySet()), bring = new TreeSet<>(one.keySet());
            served.removeAll(held.keySet());
            bring.retainAll(held.keySet());
            Map<Integer, Double> ys = new TreeMap<>();
            one.forEach((grab, spot) -> ys.put(grab, spot.y()));
            Spot line = one.values().iterator().next();
            Plan plan = over(kind.store() == null ? new Plan(deck, stored, null, 0) : serve(served), field, bring, new CraneFetch.Goal(line.x(), line.z(), ys, true), this::ready, shell -> true);
            if (plan != null && plan.fetch.took().size() == served.size() && plan.fetch.trip().stops().getLast().grabs().stream().filter(grab -> grab.work() == Work.SET).count() == one.size()) {
                plan = new Plan(plan.deck, plan.stored, plan.fetch, worth(one));
                best = plan.better(best) ? plan : best;
            }
        }
        for (Map.Entry<Integer, List<Spot>> one : best != null || below == 0 ? Set.<Map.Entry<Integer, List<Spot>>>of() : free.entrySet()) {
            Plan served = held.containsKey(one.getKey()) ? null : serve(Set.of(one.getKey()));
            for (Spot spot : served == null ? List.<Spot>of() : one.getValue()) {
                Shell shell = served.deck.all().stream().filter(this::ready).findFirst().orElseThrow();
                Plan plan = alone(served, field, one.getKey(), shell, spot);
                best = plan != null && plan.better(best) ? plan : best;
            }
        }
        return best;
    }

    /** What already hangs in a grab counts more than anything that could be fetched. */
    private int worth(Map<Integer, Spot> choice) {
        return choice.keySet().stream().mapToInt(grab -> held.containsKey(grab) ? 10 : 1).sum();
    }

    /**
     * Every way to give grabs a place in this line.
     *
     * @param least where the next grab may stand at the least, for those before it. One without work needs its room between the others all the same
     * @param below how many shells there still are in the store
     */
    private void choose(Map<Integer, List<Spot>> free, Spot line, int grab, double least, long below, Map<Integer, Spot> chosen, List<Map<Integer, Spot>> out) {
        double apart = kind.shape().apart();
        if (grab == kind.trays().size()) {
            if (!chosen.isEmpty()) {
                out.add(new TreeMap<>(chosen));
            }
            return;
        }
        choose(free, line, grab + 1, least + apart, below, chosen, out);
        boolean loaded = held.containsKey(grab);
        for (Spot spot : loaded || below > 0 ? free.getOrDefault(grab, List.of()) : List.<Spot>of()) {
            if (spot.x() == line.x() && spot.z() == line.z() && spot.y() >= least - CraneShape.TOUCH) {
                chosen.put(grab, spot);
                choose(free, line, grab + 1, spot.y() + apart, loaded ? below : below - 1, chosen, out);
                chosen.remove(grab);
            }
        }
    }

    private boolean go(@Nullable Plan plan, long now) {
        if (plan == null || !go(plan.fetch.trip(), plan.fetch.took(), now)) {
            return false;
        }
        deck = plan.deck;
        if (plan.stored != stored) {
            stored.clear();
            stored.addAll(plan.stored);
        }
        return true;
    }

    /**
     * Finds a place for what is left over: its old one, the store, or the first one on deck from which a grab could fetch it. True if any found one.
     * All shells are of one size: where one has found nothing on the whole deck, the next need not look.
     */
    private boolean lay(CraneField field) {
        boolean room = true;
        List<Shell> all = List.copyOf(left);
        left.clear();
        for (Shell shell : all) {
            if (!(reached(field, shell.x(), shell.y(), shell.z()) && settle(shell, Place.DECK, 0) || settle(shell, Place.STORE, 0) || room && (room = lay(field, shell)))) {
                settle(shell, Place.LEFT, 0);
            }
        }
        return left.size() < all.size();
    }

    private boolean lay(CraneField field, Shell shell) {
        CraneShape shape = kind.shape();
        for (double x = Math.ceil(shape.near()); x <= shape.far(); x++) {
            for (double y = Math.ceil(-shape.side()); y <= shape.side(); y++) {
                double z = kind.lies(field, x, y);
                if (reached(field, x, y, z) && settle(at(shell, x, y, z), Place.DECK, 0)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean reached(CraneField field, double x, double y, double z) {
        CraneDeck all = new CraneDeck(kind.shape(), field, deck, kind.cradles());
        for (int g = 0; g < kind.shape().grabs(); g++) {
            Hang grab = rest.grabs().get(g);
            if (Math.abs(x - rest.x()) < kind.shape().longHalf() + kind.shellLong() && Math.abs(y - grab.y()) < kind.shape().wideHalf() + kind.shellRound()) {
                return false;       // the crane itself is there
            }
        }
        return IntStream.range(0, kind.shape().grabs()).anyMatch(g -> all.hinders(g, x, y, z, List.of()) == null);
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
        return away() || holdsTheHatch() || inTrays(since) || !left.isEmpty() || !held.isEmpty() || shells && trays.size() < kind.trays().size()
            || order == Order.CLEAR && kind.store() != null && !deck.all().stream().allMatch(this::ready)
            || order == Order.READY && !kind.cradles().isEmpty() && kind.store() != null && (!stored.isEmpty() || deck.all().stream().anyMatch(this::ready));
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
        since = now + waitsForTheHatch(next);
        return true;
    }

    private boolean below(Pose at) {
        return at.grabs().stream().anyMatch(grab -> grab.z() - kind.shape().feet() < 0);
    }

    /** Whether some part of a grab is below deck. There the hatch is open, whatever it did before. */
    public boolean inHatch(double tick) {
        return kind.store() != null && below(at(tick));
    }

    /**
     * How long before the first whole tick at which a grab is below deck the hatch begins to open. It crosses the deck somewhere in the tick before that
     * one, so the hatch is open a tick earlier.
     */
    private int ahead() {
        return kind.store() == null || kind.store().opens() == 0 ? 0 : kind.store().opens() + 1;
    }

    /** A trip that would go down into the store sooner than the hatch can open begins so much later. Where a grab hangs in the hatch, it is open. */
    private int waitsForTheHatch(CraneTrip next) {
        for (int tick = 0; tick < ahead(); tick++) {
            if (below(next.at(tick))) {
                return tick == 0 ? 0 : ahead() - tick;
            }
        }
        return 0;
    }

    /**
     * Whether the hatch of the store is to be open or opening at this tick: a grab is below deck, or will be by the time that the hatch has opened. This
     * follows from the trip alone, and if that is broken off the hatch does what the crane then does.
     */
    public boolean opensHatch(double tick) {
        if (ahead() == 0 || trip == null) {
            return ahead() > 0 && below(rest);
        }
        for (int in = 0; in <= ahead(); in++) {
            if (below(at(tick + in))) {
                return true;
            }
        }
        return false;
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
                settleOrLeave(deck.take(takes.get(grab)), Place.GRAB, grab);      // from now on the grab says where it is
            } else if (place.work() == Work.SET && held.containsKey(grab)) {
                settleOrLeave(at(held.remove(grab), stop.x(), place.y(), place.z()), tray(stop, grab, place) ? Place.TRAY : Place.DECK, grab);
            }
        });
        rest = stands;
        trip = null;
        takes = Map.of();
        homeward = false;
        return true;
    }

    /** The time in between has not been: somebody was in the way. */
    public void shift(long ticks) {
        since += ticks;
    }

    /** For the players: with the trip and the tick at which it began, so one who comes late sees the same. What nobody sees is left out. */
    public CompoundTag tell() {
        CompoundTag tag = whole();
        tag.remove("left");
        tag.remove("stored");
        return tag;
    }

    /** All that there is, with the trip. */
    private CompoundTag whole() {
        CompoundTag tag = write();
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
            tag.putLong("since", since);
        }
        return tag;
    }

    /** For the world: where the crane and every shell are at this moment, and no trip. Whoever reads it plans anew from there. All of it is said by one copy, whose trip ends here. */
    public CompoundTag save(long now) {
        if (trip == null) {
            return write();
        }
        CraneWork then = hear(kind, whole());
        then.end(now);
        return then.write();
    }

    private static ListTag list(List<Shell> shells) {
        ListTag out = new ListTag();
        shells.forEach(shell -> out.add(CraneShells.write(shell)));
        return out;
    }

    private CompoundTag write() {
        CompoundTag tag = deck.save();
        tag.putString("order", order.name());
        tag.put("held", write(held));
        tag.put("trays", write(trays));
        tag.put("rest", write(trip == null ? rest : trip.start()));
        tag.put("left", list(left));
        tag.put("stored", list(stored));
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

    /** What {@link #tell} said. */
    public static CraneWork hear(CraneKind kind, CompoundTag tag) {
        CraneWork out = read(kind, tag);
        try {
            if (tag.contains("stops")) {
                Pose start = pose(tag.getCompound("rest"));
                must(kind.shape().holds(start));
                out.trip = out.trip(start, tag);
            }
        } catch (IllegalArgumentException wrong) {
            out.trip = null;
            out.takes = Map.of();
        }
        return out;
    }

    /**
     * What the world has saved, whatever is in it, and also what another kind of crane has written. Every shell goes through {@link #settle} as in play,
     * and one whose place is not there or taken is left over. The crane stands, parked if its place makes no sense, and does what the lever says from there.
     */
    public static CraneWork read(CraneKind kind, CompoundTag tag) {
        CraneWork out = new CraneWork(kind);
        out.deck.load(tag).forEach(out.left::add);
        List.copyOf(out.deck.all()).stream().filter(shell -> kind.inWay(shell.x(), shell.y())).forEach(shell -> out.settle(out.deck.take(shell.id()), Place.LEFT, 0));      // the trays may be elsewhere now
        out.order = Arrays.stream(Order.values()).filter(order -> order.name().equals(tag.getString("order"))).findFirst().orElse(Order.READY);
        Set<Integer> known = new HashSet<>();
        out.deck.all().forEach(shell -> known.add(shell.id()));
        out.left.forEach(shell -> known.add(shell.id()));
        for (String list : List.of("left", "stored")) {
            for (Tag one : tag.getList(list, Tag.TAG_COMPOUND)) {
                Shell shell = CraneShells.read((CompoundTag) one);
                if (shell != null && known.add(shell.id())) {
                    out.settleOrLeave(shell, list.equals("stored") ? Place.STORE : Place.LEFT, 0);
                }
            }
        }
        out.read(tag.getCompound("held"), known, Place.GRAB);
        out.read(tag.getCompound("trays"), known, Place.TRAY);
        out.deck.given(known);
        Pose stands = pose(tag.getCompound("rest"));
        stands = kind.shape().holds(stands) ? stands : out.rest;
        List<Hang> grabs = new ArrayList<>();
        for (int g = 0; g < stands.grabs().size(); g++) {        // a grab is shut if and only if it holds something
            grabs.add(new Hang(stands.grabs().get(g).y(), stands.grabs().get(g).z(), out.held.containsKey(g) ? 1 : 0));
        }
        out.rest = new Pose(stands.x(), grabs);
        return out;
    }

    private CraneTrip trip(Pose start, CompoundTag tag) {
        List<Stop> stops = new ArrayList<>();
        Map<Integer, Integer> take = new HashMap<>();
        Set<Integer> full = new HashSet<>(held.keySet()), filled = new HashSet<>(trays.keySet());      // which grabs and trays have a shell by then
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
                    must(full.remove(g) && (tray(stop, g, grabs.get(g)) ? filled.add(g) : place(g, new Spot(stop.x(), grabs.get(g).y(), grabs.get(g).z()))));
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
        since = tag.getLong("since");
        return out;
    }

    private static void must(boolean right) {
        if (!right) {
            throw new IllegalArgumentException("no trip of this crane");
        }
    }

    /** What hangs in grabs or lies in trays. If this kind has no such grab, it is left over. */
    private void read(CompoundTag from, Collection<Integer> known, Place to) {
        for (String key : from.getAllKeys().stream().sorted().toList()) {
            CompoundTag one = from.getCompound(key);
            int id = one.getInt("id");
            if (id > 0 && id < Integer.MAX_VALUE && !one.getString("kind").isEmpty() && !known.contains(id)) {
                known.add(id);
                settleOrLeave(new Shell(id, one.getString("kind"), 0, 0, 0), to, key.matches("[0-9]") ? Integer.parseInt(key) : -1);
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
