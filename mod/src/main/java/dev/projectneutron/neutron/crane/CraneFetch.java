package dev.projectneutron.neutron.crane;

import dev.projectneutron.neutron.crane.CranePlanner.Task;
import dev.projectneutron.neutron.crane.CraneShells.Shell;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import dev.projectneutron.neutron.crane.CraneTrip.Stop;
import dev.projectneutron.neutron.crane.CraneTrip.Work;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * One trip that fetches a shell for each of some grabs, each from wherever one lies, and brings all of them to one line behind the guns.
 *
 * <p>The portal stops where it can fill the most grabs at once; of two such places it takes the one it reaches sooner. A grab gets only what
 * lies in its own part of the beam, see {@link CraneShape#from}. So a trip may bring fewer shells than asked for.
 *
 * @param took by grab, the number of the shell it takes
 */
public record CraneFetch(CraneTrip trip, Map<Integer, Integer> took) {
    /** Where the shells go: x and z are the same for all. @param y by grab */
    public record Goal(double x, double z, Map<Integer, Double> y) {}

    /** Null if no shell can be brought to any of them. */
    public static CraneFetch plan(CraneShape shape, CraneGround field, CraneShells shells, Pose from, Goal goal, String kind) {
        List<Stop> stops = new ArrayList<>();
        Map<Integer, Integer> took = new TreeMap<>();
        Set<Integer> empty = new TreeSet<>(goal.y.keySet());
        Pose pose = from;
        Stop home = null;
        while (!empty.isEmpty()) {
            Next best = null;
            for (double x : lines(shells, kind, took)) {
                Next next = next(shape, field, shells, pose, x, kind, empty, took, goal);
                if (next != null && (best == null || next.took.size() > best.took.size() || next.took.size() == best.took.size() && next.trip.length() < best.trip.length())) {
                    best = next;
                }
            }
            if (best == null) {
                break;
            }
            stops.addAll(best.trip.stops());
            home = best.home;
            took.putAll(best.took);
            empty.removeAll(best.took.keySet());
            pose = best.trip.at(best.trip.length());
        }
        if (home == null) {
            return null;
        }
        stops.add(home);
        return new CraneFetch(new CraneTrip(shape, from, stops), took);
    }

    /** One stop more, what is taken there, and from there the way to the goals with all that was taken so far. */
    private record Next(CraneTrip trip, Map<Integer, Integer> took, Stop home) {}

    /** Along the rails, every place at which shells of this kind lie. */
    private static Set<Double> lines(CraneShells shells, String kind, Map<Integer, Integer> took) {
        Set<Double> out = new TreeSet<>();
        shells.all().stream().filter(shell -> shell.kind().equals(kind) && !took.containsValue(shell.id())).forEach(shell -> out.add(shell.x()));
        return out;
    }

    /** The stop at this x that fills the most grabs. Null if none can be filled there. */
    private static Next next(CraneShape shape, CraneGround field, CraneShells shells, Pose pose, double x, String kind, Set<Integer> empty, Map<Integer, Integer> took, Goal goal) {
        List<Shell> line = shells.all().stream().filter(shell -> shell.x() == x && shell.kind().equals(kind) && !took.containsValue(shell.id()))
            .sorted(Comparator.comparingDouble(Shell::y).thenComparingInt(Shell::id)).toList();
        Map<Integer, List<Shell>> fit = new TreeMap<>();
        for (int grab : empty) {
            fit.put(grab, line.stream().filter(shell -> {
                Set<Integer> gone = new HashSet<>(took.values());
                gone.add(shell.id());
                return CranePlanner.hinders(shape, shells.on(field, gone), grab, x, shell.y(), shell.z()) == null;
            }).toList());
        }
        Map<Integer, Shell> most = most(shape, fit, line, goal);
        Next next = most.isEmpty() ? null : take(shape, field, shells, pose, x, most, took, goal);
        for (int grab : empty) {        // if a way is blocked, the first that can be had alone
            for (Shell shell : fit.get(grab)) {
                next = next == null ? take(shape, field, shells, pose, x, Map.of(grab, shell), took, goal) : next;
            }
        }
        return next;
    }

    /** Null if the way there is blocked, or the way from there to the goals. */
    private static Next take(CraneShape shape, CraneGround field, CraneShells shells, Pose pose, double x, Map<Integer, Shell> each, Map<Integer, Integer> took, Goal goal) {
        Map<Integer, Integer> mine = new HashMap<>(), all = new HashMap<>(took);
        Map<Integer, Task> tasks = new HashMap<>(), bring = new HashMap<>();
        each.forEach((grab, shell) -> {
            mine.put(grab, shell.id());
            tasks.put(grab, new Task(shell.y(), shell.z(), Work.TAKE));
        });
        all.putAll(mine);
        all.keySet().forEach(grab -> bring.put(grab, new Task(goal.y.get(grab), goal.z, Work.WAIT)));
        CraneGround rest = shells.on(field, all.values());
        Stop there = CranePlanner.stop(shape, rest, pose, x, tasks).stop();
        if (there == null) {
            return null;
        }
        CraneTrip trip = new CraneTrip(shape, pose, List.of(there));
        Stop home = CranePlanner.stop(shape, rest, trip.at(trip.length()), goal.x, bring).stop();
        return home == null ? null : new Next(trip, mine, home);
    }

    /**
     * One shell for as many grabs as can take one at the same time. Of all such choices it is the one in which each grab begins its own part of the
     * line: of nine shells the first, fourth and seventh. So the next trips find as many as this one, and no rest is left at the sides. Where there
     * are fewer shells than grabs, it is the one with the shortest ways to the goals.
     */
    private static Map<Integer, Shell> most(CraneShape shape, Map<Integer, List<Shell>> fit, List<Shell> line, Goal goal) {
        record Choice(int count, double way, int grab, Shell shell, Choice before) {}
        List<Choice> all = new ArrayList<>();      // every one ends with its last grab
        fit.forEach((grab, shells) -> {
            List<Choice> mine = new ArrayList<>();
            for (Shell shell : shells) {
                Choice best = null;
                for (Choice before : all) {
                    if (shell.y() - before.shell.y() >= (grab - before.grab) * shape.apart()
                        && (best == null || before.count > best.count || before.count == best.count && before.way < best.way)) {
                        best = before;
                    }
                }
                double way = line.size() < shape.grabs() ? Math.abs(shell.y() - goal.y.get(grab)) : Math.abs(line.indexOf(shell) - (double) grab * line.size() / shape.grabs());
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
