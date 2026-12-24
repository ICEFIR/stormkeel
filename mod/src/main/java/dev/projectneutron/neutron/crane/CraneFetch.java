package dev.projectneutron.neutron.crane;

import dev.projectneutron.neutron.crane.CranePlanner.Task;
import dev.projectneutron.neutron.crane.CraneShells.Shell;
import dev.projectneutron.neutron.crane.CraneTrip.Hang;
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
 * lies in its own part of the beam, see {@link CraneShape#from}, and what it can also bring back. So a trip may bring fewer shells than asked for.
 *
 * @param took by grab, the number of the shell it takes
 */
public record CraneFetch(CraneTrip trip, Map<Integer, Integer> took) {
    /** Where the shells go: x and z are the same for all. @param y by grab */
    public record Goal(double x, double z, Map<Integer, Double> y) {}

    /** What stays the same during one plan. `mast`: something is too high to pass over, so ways have to be looked at. */
    private record Job(CraneShape shape, CraneGround field, CraneShells shells, Goal goal, String kind, boolean mast) {}

    /**
     * Null if there is nothing to bring, or no way to do it.
     *
     * @param from    every grab that is to take something must be open. After a break in the middle of a trip the caller sees to that first.
     * @param holding those that hold a shell already. They take nothing and bring what they have, so each needs a goal.
     */
    public static CraneFetch plan(CraneShape shape, CraneGround field, CraneShells shells, Pose from, Set<Integer> holding, Goal goal, String kind) {
        if (!goal.y.keySet().containsAll(holding)) {
            throw new IllegalArgumentException("a grab holds something and has no goal: " + holding + " " + goal);
        }
        boolean mast = CranePlanner.top(shape, field, shape.near(), shape.far(), -shape.side(), shape.side()) > CranePlanner.passes(shape);
        Job job = new Job(shape, field, shells, goal, kind, mast);
        List<Stop> stops = new ArrayList<>();
        Map<Integer, Integer> took = new TreeMap<>();
        Set<Integer> loaded = new TreeSet<>(holding);
        Pose pose = from;
        Stop home = loaded.isEmpty() ? null : home(job, field, pose, loaded);
        while (loaded.size() < goal.y.size()) {
            Next best = null;
            for (double x : lines(job, took)) {
                Next next = next(job, pose, x, loaded, took);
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
            loaded.addAll(best.took.keySet());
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
    private static Set<Double> lines(Job job, Map<Integer, Integer> took) {
        Set<Double> out = new TreeSet<>();
        job.shells.all().stream().filter(shell -> shell.kind().equals(job.kind) && !took.containsValue(shell.id())).forEach(shell -> out.add(shell.x()));
        return out;
    }

    /** The stop at this x that fills the most grabs. Null if none can be filled there. */
    private static Next next(Job job, Pose pose, double x, Set<Integer> loaded, Map<Integer, Integer> took) {
        List<Shell> line = job.shells.all().stream().filter(shell -> shell.x() == x && shell.kind().equals(job.kind) && !took.containsValue(shell.id()))
            .sorted(Comparator.comparingDouble(Shell::y).thenComparingInt(Shell::id)).toList();
        Map<Integer, List<Shell>> fit = new TreeMap<>();
        for (int grab : job.goal.y.keySet()) {
            if (!loaded.contains(grab)) {
                fit.put(grab, line.stream().filter(shell -> CranePlanner.hinders(job.shape, without(job, took, List.of(shell)), grab, x, shell.y(), shell.z()) == null).toList());
            }
        }
        Map<Integer, Shell> most = most(job, pose, x, loaded, took, fit, line);
        if (most.isEmpty()) {
            return null;
        }
        Map<Integer, Task> tasks = new HashMap<>();
        Map<Integer, Integer> mine = new HashMap<>();
        most.forEach((grab, shell) -> {
            tasks.put(grab, new Task(shell.y(), shell.z(), Work.TAKE));
            mine.put(grab, shell.id());
        });
        CraneGround rest = without(job, took, most.values());
        Stop there = CranePlanner.stop(job.shape, without(job, took, List.of()), rest, pose, x, tasks).stop();
        if (there == null) {
            return null;
        }
        CraneTrip trip = new CraneTrip(job.shape, pose, List.of(there));
        Set<Integer> all = new TreeSet<>(loaded);
        all.addAll(mine.keySet());
        Stop home = home(job, rest, trip.at(trip.length()), all);
        return home == null ? null : new Next(trip, mine, home);
    }

    private static CraneGround without(Job job, Map<Integer, Integer> took, Iterable<Shell> also) {
        Set<Integer> gone = new HashSet<>(took.values());
        also.forEach(shell -> gone.add(shell.id()));
        return job.shells.on(job.field, gone);
    }

    private static Stop home(Job job, CraneGround ground, Pose pose, Set<Integer> loaded) {
        Map<Integer, Task> bring = new HashMap<>();
        loaded.forEach(grab -> bring.put(grab, new Task(job.goal.y.get(grab), job.goal.z, Work.WAIT)));
        return CranePlanner.stop(job.shape, ground, ground, pose, job.goal.x, bring).stop();
    }

    /**
     * One shell for as many grabs as can take one at the same time. Of all such choices it is the one in which each grab begins its own part of the
     * line: of nine shells the first, fourth and seventh. So the next trips find as many as this one, and no rest is left at the sides. Where there
     * are fewer shells than grabs, it is the one with the shortest ways to the goals.
     *
     * <p>What two neighbours in a choice need depends on nothing beyond them, see {@link CranePlanner#room}. So the best choice up to a grab is
     * the best up to the one before it and one more, and none has to be tried in vain.
     */
    private static Map<Integer, Shell> most(Job job, Pose pose, double x, Set<Integer> loaded, Map<Integer, Integer> took, Map<Integer, List<Shell>> fit, List<Shell> line) {
        record Choice(int count, double way, int grab, Shell shell, Choice before) {}
        List<Choice> all = new ArrayList<>();      // every one ends with its last grab
        fit.forEach((grab, shells) -> {
            List<Choice> mine = new ArrayList<>();
            for (Shell shell : shells) {
                double way = line.size() < job.shape.grabs() ? Math.abs(shell.y() - job.goal.y.get(grab)) : Math.abs(line.indexOf(shell) - (double) grab * line.size() / job.shape.grabs());
                Choice best = free(job, pose, x, loaded, took, -1, null, grab, shell) ? new Choice(1, way, grab, shell, null) : null;
                for (Choice before : all) {
                    if ((best == null || before.count >= best.count || before.count + 1 == best.count && before.way + way < best.way)
                        && free(job, pose, x, loaded, took, before.grab, before.shell, grab, shell)) {
                        best = new Choice(before.count + 1, before.way + way, grab, shell, before);
                    }
                }
                if (best != null) {
                    mine.add(best);
                }
            }
            all.addAll(mine);
        });
        Choice best = null;
        for (Choice one : all) {
            if ((best == null || one.count > best.count || one.count == best.count && one.way < best.way) && free(job, pose, x, loaded, took, one.grab, one.shell, job.shape.grabs(), null)) {
                best = one;
            }
        }
        Map<Integer, Shell> out = new TreeMap<>();
        for (; best != null; best = best.before) {
            out.put(best.grab, best.shell);
        }
        return out;
    }

    /**
     * Whether two grabs can take these shells together, with no other one between them that takes something, and whether these two and all between
     * them have a free way there and from there to the goals. `a` is null for the end of the beam at the lowest y, `b` for the other one.
     */
    private static boolean free(Job job, Pose pose, double x, Set<Integer> loaded, Map<Integer, Integer> took, int grabA, Shell a, int grabB, Shell b) {
        if (a != null && b != null && b.y() - a.y() < (grabB - grabA) * job.shape.apart() - CraneShape.TOUCH) {
            return false;
        }
        if (!job.mast) {
            return true;
        }
        Map<Integer, Double> wishes = new HashMap<>(), goals = new HashMap<>();
        loaded.forEach(grab -> goals.put(grab, job.goal.y.get(grab)));
        List<Shell> two = new ArrayList<>();
        if (a != null) {
            wishes.put(grabA, a.y());
            goals.put(grabA, job.goal.y.get(grabA));
            two.add(a);
        }
        if (b != null) {
            wishes.put(grabB, b.y());
            goals.put(grabB, job.goal.y.get(grabB));
            two.add(b);
        }
        double[] now = pose.grabs().stream().mapToDouble(Hang::y).toArray(), there = CranePlanner.room(job.shape, now, wishes);
        double[] home = there == null ? null : CranePlanner.room(job.shape, there, goals);
        if (home == null) {
            return false;
        }
        CraneGround before = without(job, took, List.of()), after = without(job, took, two);
        for (int g = Math.max(0, grabA); g <= Math.min(job.shape.grabs() - 1, grabB); g++) {
            if (CranePlanner.top(job.shape, before, pose.x(), x, now[g], there[g]) > CranePlanner.passes(job.shape)
                || CranePlanner.top(job.shape, after, x, job.goal.x, there[g], home[g]) > CranePlanner.passes(job.shape)) {
                return false;
            }
        }
        return true;
    }
}
