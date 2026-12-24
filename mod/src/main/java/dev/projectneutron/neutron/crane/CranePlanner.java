package dev.projectneutron.neutron.crane;

import dev.projectneutron.neutron.crane.CraneShells.Shell;
import dev.projectneutron.neutron.crane.CraneTrip.Grab;
import dev.projectneutron.neutron.crane.CraneTrip.Hang;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import dev.projectneutron.neutron.crane.CraneTrip.Stop;
import dev.projectneutron.neutron.crane.CraneTrip.Work;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds the way of a crane to any place: up, over, down. It goes as low as it can over what stands below, so a tidy deck is a fast deck. It
 * looks for no way round. What is in the way, {@link CraneDeck} says.
 */
public final class CranePlanner {
    /** Where a grab goes. @param open whether it opens its jaws there; else it keeps them as they are */
    public record Place(double y, double z, boolean open) {}

    /** The next stop, or why there is none, for the one who looks at the crane. Exactly one of the two is null. */
    public record Found(Stop stop, String wrong) {
        static Found no(String wrong) {
            return new Found(null, wrong);
        }
    }

    public static final String OUT_OF_REACH = "out of reach", TOO_CLOSE = "too close together", COVERED = "place covered", BLOCKED = "way blocked";

    private CranePlanner() {}

    /**
     * The stop at which these grabs take these shells together, all others making room. Only the numbers are said: where a shell lies the deck
     * knows, so nobody can send a grab beside it. A shell that does not lie there, or not in one line with the others, is out of reach.
     *
     * @param gone   the shells of the list that hang in a grab by then
     * @param from   as {@link CraneShape#holds} wants it. The grabs that are to take something must be open.
     * @param shells by the number of the grab, that of the shell
     */
    public static Found take(CraneDeck deck, Set<Integer> gone, Pose from, Map<Integer, Integer> shells) {
        check(deck.shape(), from);
        Map<Integer, Grab> grabs = new HashMap<>();
        double x = Double.NaN;
        for (Map.Entry<Integer, Integer> one : shells.entrySet()) {
            Shell shell = gone.contains(one.getValue()) ? null : deck.shells().get(one.getValue());
            if (shell == null || !grabs.isEmpty() && shell.x() != x) {
                return Found.no(OUT_OF_REACH);
            }
            x = shell.x();
            Set<Integer> besides = new HashSet<>(gone);
            besides.add(shell.id());
            String wrong = deck.hinders(one.getKey(), x, shell.y(), shell.z(), besides);
            if (wrong != null) {
                return Found.no(wrong);
            }
            if (from.grabs().get(one.getKey()).shut() != 0) {
                throw new IllegalArgumentException("grab " + one.getKey() + " is not open and cannot take anything");
            }
            grabs.put(one.getKey(), new Grab(shell.y(), shell.z(), Work.TAKE));
        }
        return stop(deck, gone, from, x, grabs);
    }

    /**
     * The stop at which these grabs go down to these places, all others making room. Every shell that lies there is in the way.
     *
     * @param gone   the shells of the list that hang in a grab by then
     * @param from   as {@link CraneShape#holds} wants it
     * @param places by the number of the grab
     */
    public static Found go(CraneDeck deck, Set<Integer> gone, Pose from, double x, Map<Integer, Place> places) {
        check(deck.shape(), from);
        Map<Integer, Grab> grabs = new HashMap<>();
        for (Map.Entry<Integer, Place> one : places.entrySet()) {
            Place place = one.getValue();
            String wrong = deck.hinders(one.getKey(), x, place.y, place.z, gone);
            if (wrong != null) {
                return Found.no(wrong);
            }
            grabs.put(one.getKey(), new Grab(place.y, place.z, place.open ? Work.SET : Work.WAIT));
        }
        return stop(deck, gone, from, x, grabs);
    }

    private static void check(CraneShape shape, Pose from) {
        if (!shape.holds(from)) {
            throw new IllegalArgumentException("a crane cannot stand like this: " + from);
        }
    }

    /** Every grab with work has a free way down. What is left is the way there. */
    private static Found stop(CraneDeck deck, Set<Integer> gone, Pose from, double x, Map<Integer, Grab> work) {
        CraneShape shape = deck.shape();
        Map<Integer, Double> wishes = new HashMap<>();
        work.forEach((grab, place) -> wishes.put(grab, place.y()));
        double[] now = from.grabs().stream().mapToDouble(Hang::y).toArray(), ys = room(shape, now, wishes);
        if (ys == null) {
            return Found.no(TOO_CLOSE);
        }
        if (!deck.rolls(from.x(), x)) {
            return Found.no(x >= shape.near() && x <= shape.far() ? BLOCKED : OUT_OF_REACH);
        }
        double most = Double.NEGATIVE_INFINITY;
        List<Grab> grabs = new ArrayList<>();
        for (int g = 0; g < shape.grabs(); g++) {
            most = Math.max(most, deck.under(from.x(), x, now[g], ys[g], gone));
            grabs.add(work.containsKey(g) ? new Grab(ys[g], work.get(g).z(), work.get(g).work()) : new Grab(ys[g], 0, Work.NOTHING));
        }
        return new Found(new Stop(x, Math.max(most + CraneShape.GAP, CraneShape.PEOPLE) + shape.feet(), grabs), null);
    }

    /**
     * Where every grab goes: those with a wish to that y, the others as little as they must. Null if two of them have no room.
     */
    static double[] room(CraneShape shape, double[] now, Map<Integer, Double> wishes) {
        int n = shape.grabs();
        double[] most = new double[n], ys = new double[n];
        for (int g = n - 1; g >= 0; g--) {
            most[g] = g == n - 1 ? shape.side() : most[g + 1] - shape.apart();
            if (wishes.containsKey(g)) {
                if (wishes.get(g) > most[g] + CraneShape.TOUCH) {
                    return null;
                }
                most[g] = wishes.get(g);
            }
        }
        for (int g = 0; g < n; g++) {
            double least = g == 0 ? -shape.side() : ys[g - 1] + shape.apart();
            if (least > most[g] + CraneShape.TOUCH) {
                return null;
            }
            ys[g] = wishes.containsKey(g) ? most[g] : Math.min(Math.max(now[g], least), most[g]);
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
