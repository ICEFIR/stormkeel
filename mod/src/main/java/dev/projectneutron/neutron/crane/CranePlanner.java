package dev.projectneutron.neutron.crane;

import dev.projectneutron.neutron.crane.CraneTrip.Grab;
import dev.projectneutron.neutron.crane.CraneTrip.Hang;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import dev.projectneutron.neutron.crane.CraneTrip.Stop;
import dev.projectneutron.neutron.crane.CraneTrip.Work;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Finds the way of a crane to any place: up, over, down. It goes as low as it can over what stands below, so a tidy deck is a fast deck. It
 * looks for no way round: if something on the straight way is too high, there is none.
 */
public final class CranePlanner {
    /** What a grab shall do at a place. */
    public record Task(double y, double z, Work work) {}

    /** The next stop, or why there is none, for the one who looks at the crane. Exactly one of the two is null. */
    public record Found(Stop stop, String wrong) {
        static Found no(String wrong) {
            return new Found(null, wrong);
        }
    }

    public static final String OUT_OF_REACH = "out of reach", TOO_CLOSE = "too close together", COVERED = "place covered", BLOCKED = "way blocked";

    private CranePlanner() {}

    /**
     * The stop at which these grabs do their work together, all others making room.
     *
     * @param field without what is to be taken there
     * @param tasks by the number of the grab
     */
    public static Found stop(CraneShape shape, CraneGround field, Pose from, double x, Map<Integer, Task> tasks) {
        for (Map.Entry<Integer, Task> task : tasks.entrySet()) {
            String wrong = hinders(shape, field, task.getKey(), x, task.getValue().y, task.getValue().z);
            if (wrong != null) {
                return Found.no(wrong);
            }
        }
        if (!(x >= shape.near() && x <= shape.far())) {
            return Found.no(OUT_OF_REACH);
        }
        double[] ys = room(shape, from, tasks);
        if (ys == null) {
            return Found.no(TOO_CLOSE);
        }
        double most = Double.NEGATIVE_INFINITY;
        for (int g = 0; g < shape.grabs(); g++) {
            most = Math.max(most, top(shape, field, from.x(), x, from.grabs().get(g).y(), ys[g]));
        }
        double clear = Math.max(most + CraneShape.GAP, CraneShape.PEOPLE) + shape.feet();
        if (clear > shape.high() || !rolls(shape, field, from.x(), x)) {
            return Found.no(BLOCKED);
        }
        List<Grab> grabs = new ArrayList<>();
        for (int g = 0; g < shape.grabs(); g++) {
            Task task = tasks.get(g);
            grabs.add(task == null ? new Grab(ys[g], 0, Work.NOTHING) : new Grab(ys[g], task.z, task.work));
        }
        return new Found(new Stop(x, clear, grabs), null);
    }

    /** Why this grab cannot go down to this place, wherever the crane is now; null if it can. */
    public static String hinders(CraneShape shape, CraneGround field, int grab, double x, double y, double z) {
        if (grab < 0 || grab >= shape.grabs() || !(x >= shape.near() && x <= shape.far() && y >= shape.from(grab) && y <= shape.to(grab) && z <= shape.high() && z >= -1000)) {
            return OUT_OF_REACH;
        }
        return top(shape, field, x, x, y, y) > z - shape.feet() ? COVERED : null;
    }

    /** Whether nothing stands before the legs or as high as the beam. A crane that does not roll is where it is. */
    private static boolean rolls(CraneShape shape, CraneGround field, double from, double to) {
        double x0 = Math.min(from, to) - shape.legLong(), x1 = Math.max(from, to) + shape.legLong();
        return from == to || field.top(x0, x1, -shape.legTo(), shape.legTo()) <= shape.beam()
            && field.top(x0, x1, -shape.legTo(), -shape.legFrom()) <= 0 && field.top(x0, x1, shape.legFrom(), shape.legTo()) <= 0;
    }

    /** The highest thing that a grab passes over on its way, with all that lies between the two corners: portal and grab need not keep step. */
    private static double top(CraneShape shape, CraneGround field, double x0, double x1, double y0, double y1) {
        return field.top(Math.min(x0, x1) - shape.longHalf(), Math.max(x0, x1) + shape.longHalf(), Math.min(y0, y1) - shape.wideHalf(), Math.max(y0, y1) + shape.wideHalf());
    }

    /** Where every grab goes: those with a task to their place, the others as little as they must. Null if two of them have no room. */
    private static double[] room(CraneShape shape, Pose from, Map<Integer, Task> tasks) {
        int n = shape.grabs();
        double[] most = new double[n], ys = new double[n];
        for (int g = n - 1; g >= 0; g--) {
            most[g] = g == n - 1 ? shape.side() : most[g + 1] - shape.apart();
            if (tasks.containsKey(g)) {
                if (tasks.get(g).y > most[g]) {
                    return null;
                }
                most[g] = tasks.get(g).y;
            }
        }
        for (int g = 0; g < n; g++) {
            double least = g == 0 ? -shape.side() : ys[g - 1] + shape.apart(), wish = tasks.containsKey(g) ? tasks.get(g).y : from.grabs().get(g).y();
            if (least > most[g]) {
                return null;
            }
            ys[g] = Math.min(Math.max(wish, least), most[g]);
        }
        return ys;
    }

    /** All grabs high up, as near to the middle as they may, and open. */
    public static Pose parked(CraneShape shape, double x) {
        List<Hang> grabs = new ArrayList<>();
        for (int g = 0; g < shape.grabs(); g++) {
            grabs.add(new Hang((g - (shape.grabs() - 1) / 2.0) * shape.apart(), shape.high(), 0));
        }
        return new Pose(x, grabs);
    }
}
