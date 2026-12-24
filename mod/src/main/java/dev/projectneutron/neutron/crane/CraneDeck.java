package dev.projectneutron.neutron.crane;

import dev.projectneutron.neutron.crane.CraneKind.Spot;
import java.util.Collection;
import java.util.List;

/**
 * What a crane has under it: all that stands there and every shell that lies there. This alone says what is in the way, for each part of each
 * trip. Nothing is left out but what hangs in a grab already, and for the last straight way down the shell it goes down to, or the timbers of the
 * cradle that carry it.
 *
 * @param cradles the crane's own, by the middle of the shell that lies there
 */
public record CraneDeck(CraneShape shape, CraneField field, CraneShells shells, List<Spot> cradles) {
    /** Without any cradles. */
    public CraneDeck(CraneShape shape, CraneField field, CraneShells shells) {
        this(shape, field, shells, List.of());
    }

    /**
     * The highest thing under a grab on its way from one corner to another, with all that lies between them: portal and grab need not keep step.
     *
     * @param gone the numbers of the shells that do not lie there any more
     */
    double under(double x0, double x1, double y0, double y1, Collection<Integer> gone) {
        double left = Math.min(x0, x1) - shape.longHalf(), right = Math.max(x0, x1) + shape.longHalf();
        double low = Math.min(y0, y1) - shape.wideHalf(), up = Math.max(y0, y1) + shape.wideHalf();
        return Math.max(field.top(left, right, low, up), shells.top(left, right, low, up, gone));
    }

    /**
     * Whether the crane can roll from one place to another. What is too high for a grab to pass over closes the way over the whole beam, as a
     * thing on the rails does, whichever grab would meet it. So the crane has one stretch of its rails on which it is free, and beyond it nothing
     * is reached. All shells count.
     */
    boolean rolls(double from, double to) {
        if (!on(from, shape.near(), shape.far()) || !on(to, shape.near(), shape.far())
            || under(from, to, -shape.side(), shape.side(), List.of()) > shape.high() - shape.feet() - CraneShape.GAP) {
            return false;
        }
        double x0 = Math.min(from, to) - shape.legLong(), x1 = Math.max(from, to) + shape.legLong();
        return from == to || highest(x0, x1, -shape.legTo(), -shape.legFrom()) <= shape.rail() && highest(x0, x1, shape.legFrom(), shape.legTo()) <= shape.rail()
            && highest(x0, x1, -shape.legTo(), shape.legTo()) <= shape.beam();
    }

    private double highest(double x0, double x1, double y0, double y1) {
        return Math.max(field.top(x0, x1, y0, y1), shells.top(x0, x1, y0, y1, List.of()));
    }

    /** Why this grab cannot go down to this place from right above it; null if it can. Whether the crane can roll there is not asked here. */
    String hinders(int grab, double x, double y, double z, Collection<Integer> gone) {
        if (grab < 0 || grab >= shape.grabs() || !(on(x, shape.near(), shape.far()) && on(y, shape.from(grab), shape.to(grab)) && on(z, shape.low(), shape.high()))) {
            return CranePlanner.OUT_OF_REACH;
        }
        double feet = z - shape.feet();
        return under(x, x, y, y, gone) > feet && !(cradle(x, y, z) && besideTimbers(x, y, z, gone) <= feet) ? CranePlanner.COVERED : null;
    }

    private boolean cradle(double x, double y, double z) {
        return cradles.stream().anyMatch(at -> Math.abs(at.x() - x) < CraneShape.TOUCH && Math.abs(at.y() - y) < CraneShape.TOUCH && Math.abs(at.z() - z) < CraneShape.TOUCH);
    }

    /**
     * The highest thing under a grab that stands right over one of its cradles, but for what carries the shell there: the feet reach in beside that. This
     * is for that one grab on its straight way down and up again. A leg, a grab that passes and one that goes down beside it see the timbers as they are.
     */
    private double besideTimbers(double x, double y, double z, Collection<Integer> gone) {
        double left = x - shape.longHalf(), right = x + shape.longHalf(), low = y - shape.wideHalf(), up = y + shape.wideHalf();
        return Math.max(field.topBeside(left, right, low, up, shells.under(x, y), z - shells.roundHalf()), shells.top(left, right, low, up, gone));
    }

    private static boolean on(double value, double least, double most) {
        return value >= least - CraneShape.TOUCH && value <= most + CraneShape.TOUCH;
    }
}
