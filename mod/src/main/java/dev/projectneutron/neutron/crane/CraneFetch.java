package dev.projectneutron.neutron.crane;

import dev.projectneutron.neutron.crane.CranePlanner.Place;
import dev.projectneutron.neutron.crane.CraneShells.Shell;
import dev.projectneutron.neutron.crane.CraneTrip.Hang;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import dev.projectneutron.neutron.crane.CraneTrip.Stop;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * One trip that fetches a shell for each of some grabs, each from wherever one lies, and brings all of them to one line behind the guns.
 *
 * <p>It brings as many as there is any way to bring of those that lie free when it begins. A grab gets only what lies in its own part of the beam,
 * see {@link CraneShape#from}.
 *
 * <p>Promised are two things: nothing is touched, and no way would bring more. That several shells are taken at one stop is only a preference:
 * of the choices it looks at, it takes the one that fills the most grabs, and then the one it reaches sooner. There may be a trip with fewer stops.
 *
 * @param took by grab, the number of the shell it takes
 */
public record CraneFetch(CraneTrip trip, Map<Integer, Integer> took) {
    /** Where the shells go: x and z are the same for all. @param y by grab. `down`: they are set down there, else the grabs hold them */
    public record Goal(double x, double z, Map<Integer, Double> y, boolean down) {}

    /**
     * Null if there is nothing to bring, or no way to do it.
     *
     * @param from    every grab that is to take something must be open. After a break in the middle of a trip the caller sees to that first.
     * @param holding those that hold a shell already. They take nothing and bring what they have, so each needs a goal.
     * @param which   the shells that may be fetched
     */
    public static CraneFetch plan(CraneDeck deck, Pose from, Set<Integer> holding, Goal goal, Predicate<Shell> which) {
        check(deck.shape(), from, holding, goal);
        Map<Integer, List<Shell>> can = can(deck, from, holding, goal, which);
        if (can == null) {
            return null;
        }
        List<Stop> stops = new ArrayList<>();
        Map<Integer, Integer> took = new TreeMap<>();
        Pose pose = from;
        for (Map<Integer, Shell> all = pairs(can); !all.isEmpty(); all = pairs(can)) {
            Map<Integer, Shell> best = null;
            CraneTrip way = null;
            for (double x : new TreeSet<>(can.values().stream().flatMap(List::stream).map(Shell::x).toList())) {
                Map<Integer, Shell> here = together(deck.shape(), x, can, all, goal);
                if (here.isEmpty()) {
                    continue;
                }
                CraneTrip next = new CraneTrip(deck.shape(), pose, List.of(stop(deck, took, pose, here)));
                if (best == null || here.size() > best.size() || here.size() == best.size() && next.length() < way.length()) {
                    best = here;
                    way = next;
                }
            }
            stops.addAll(way.stops());
            pose = way.at(way.length());
            for (Map.Entry<Integer, Shell> one : best.entrySet()) {
                took.put(one.getKey(), one.getValue().id());
                can.remove(one.getKey());
                can.replaceAll((grab, shells) -> shells.stream().filter(shell -> shell != one.getValue()).toList());
            }
        }
        if (took.isEmpty() && holding.isEmpty()) {
            return null;
        }
        Map<Integer, Place> bring = new HashMap<>();
        goal.y.forEach((grab, y) -> {
            if (took.containsKey(grab) || holding.contains(grab)) {
                bring.put(grab, new Place(y, goal.z, goal.down));
            }
        });
        stops.add(sure(CranePlanner.go(deck, Set.copyOf(took.values()), pose, goal.x, bring)));
        return new CraneFetch(new CraneTrip(deck.shape(), from, stops), took);
    }

    private static void check(CraneShape shape, Pose from, Set<Integer> holding, Goal goal) {
        boolean right = shape.holds(from) && goal.x >= shape.near() && goal.x <= shape.far() && goal.z >= shape.low() && goal.z <= shape.high() && goal.y.keySet().containsAll(holding);
        for (Map.Entry<Integer, Double> one : goal.y.entrySet()) {
            int grab = one.getKey();
            right = right && grab >= 0 && grab < shape.grabs() && one.getValue() >= shape.from(grab) && one.getValue() <= shape.to(grab)
                && (holding.contains(grab) || from.grabs().get(grab).shut() == 0);
        }
        if (!right || CranePlanner.room(shape, from.grabs().stream().mapToDouble(Hang::y).toArray(), goal.y) == null) {
            throw new IllegalArgumentException("no crane can do this: " + from + ", holding " + holding + ", " + goal);
        }
    }

    /**
     * Which shells each empty grab could fetch and bring to its goal. Null if what hangs in the others cannot be brought. This alone decides what
     * can be done: as nothing on the free stretch of the rails is too high to pass over, no grab ever takes another one's way.
     */
    private static Map<Integer, List<Shell>> can(CraneDeck deck, Pose from, Set<Integer> holding, Goal goal, Predicate<Shell> which) {
        Map<Integer, List<Shell>> out = new TreeMap<>();
        boolean home = deck.rolls(from.x(), goal.x);
        Map<Double, Boolean> rolls = new HashMap<>();
        for (Map.Entry<Integer, Double> one : goal.y.entrySet()) {
            int grab = one.getKey();
            boolean free = home && deck.hinders(grab, goal.x, one.getValue(), goal.z, List.of()) == null;
            if (!holding.contains(grab)) {
                out.put(grab, !free ? List.of() : deck.shells().all().stream().filter(shell -> which.test(shell)
                    && deck.hinders(grab, shell.x(), shell.y(), shell.z(), List.of(shell.id())) == null
                    && rolls.computeIfAbsent(shell.x(), x -> deck.rolls(from.x(), x))).toList());
            } else if (!free) {
                return null;
            }
        }
        return out;
    }

    /** As many grabs as possible, each with a shell of its own. */
    private static Map<Integer, Shell> pairs(Map<Integer, List<Shell>> can) {
        Map<Integer, Shell> out = new TreeMap<>();
        can.keySet().forEach(grab -> pair(can, grab, out, new HashSet<>()));
        return out;
    }

    /** Finds a shell for this grab, if need be by giving others another one. */
    private static boolean pair(Map<Integer, List<Shell>> can, int grab, Map<Integer, Shell> out, Set<Shell> asked) {
        for (Shell shell : can.get(grab)) {
            if (asked.add(shell)) {
                Integer has = out.entrySet().stream().filter(one -> one.getValue() == shell).map(Map.Entry::getKey).findFirst().orElse(null);
                if (has == null || pair(can, has, out, asked)) {
                    out.put(grab, shell);
                    return true;
                }
            }
        }
        return false;
    }

    /** What to take at this x: the most that go together, if the rest of the trip then still finds as many as it can; else what `all` has there, which may be nothing. */
    private static Map<Integer, Shell> together(CraneShape shape, double x, Map<Integer, List<Shell>> can, Map<Integer, Shell> all, Goal goal) {
        Map<Integer, List<Shell>> here = new TreeMap<>(), rest = new TreeMap<>(can), sure = new TreeMap<>();
        can.forEach((grab, shells) -> here.put(grab, shells.stream().filter(shell -> shell.x() == x).toList()));
        Map<Integer, Shell> most = most(shape, here, goal);
        rest.keySet().removeAll(most.keySet());
        rest.replaceAll((grab, shells) -> shells.stream().filter(shell -> !most.containsValue(shell)).toList());
        if (most.size() + pairs(rest).size() == all.size()) {
            return most;
        }
        all.forEach((grab, shell) -> sure.put(grab, shell.x() == x ? List.of(shell) : List.of()));
        return most(shape, sure, goal);
    }

    private static Stop stop(CraneDeck deck, Map<Integer, Integer> took, Pose pose, Map<Integer, Shell> each) {
        Map<Integer, Integer> ids = new HashMap<>();
        each.forEach((grab, shell) -> ids.put(grab, shell.id()));
        return sure(CranePlanner.take(deck, Set.copyOf(took.values()), pose, ids));
    }

    private static Stop sure(CranePlanner.Found found) {
        if (found.stop() == null) {
            throw new IllegalStateException("a way that was free is not: " + found.wrong());
        }
        return found.stop();
    }

    /**
     * One shell for as many grabs as can take one at the same time. Of all such choices it is the one in which each grab begins its own part of the
     * line: of nine shells the first, fourth and seventh. So the next trips find as many as this one, and no rest is left at the sides. Where there
     * are fewer shells than grabs, it is the one with the shortest ways to the goals.
     */
    private static Map<Integer, Shell> most(CraneShape shape, Map<Integer, List<Shell>> fit, Goal goal) {
        record Choice(int count, double way, int grab, Shell shell, Choice before) {}
        List<Shell> line = fit.values().stream().flatMap(List::stream).distinct().sorted(Comparator.comparingDouble(Shell::y).thenComparingInt(Shell::id)).toList();
        List<Choice> all = new ArrayList<>();      // every one ends with its last grab
        fit.forEach((grab, shells) -> {
            List<Choice> mine = new ArrayList<>();
            for (Shell shell : shells) {
                double way = line.size() < shape.grabs() ? Math.abs(shell.y() - goal.y.get(grab)) : Math.abs(line.indexOf(shell) - (double) grab * line.size() / shape.grabs());
                Choice best = null;
                for (Choice before : all) {
                    if (shell.y() - before.shell.y() >= (grab - before.grab) * shape.apart() - CraneShape.TOUCH
                        && (best == null || before.count > best.count || before.count == best.count && before.way < best.way)) {
                        best = before;
                    }
                }
                mine.add(new Choice(best == null ? 1 : best.count + 1, best == null ? way : best.way + way, grab, shell, best));
            }
            all.addAll(mine);
        });
        Choice best = null;
        for (Choice one : all) {
            if (best == null || one.count > best.count || one.count == best.count && one.way < best.way) {
                best = one;
            }
        }
        Map<Integer, Shell> out = new TreeMap<>();
        for (; best != null; best = best.before) {
            out.put(best.grab, best.shell);
        }
        return out;
    }
}
