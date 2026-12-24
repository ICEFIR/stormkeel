package dev.projectneutron.neutron.crane;

import java.util.List;

/**
 * One kind of crane together with what it feeds: behind each gun a tray, and each grab has its own.
 *
 * @param shellLong  half the length of a shell, `shellRound`: half its thickness
 * @param ammunition the kind of shell that the guns take
 * @param x          where the portal stands over the trays, `above`: how high the shells hang there until they may go down, `tray`: where they lie
 * @param trays      the y of each tray, by grab
 */
public record CraneKind(CraneShape shape, double shellLong, double shellRound, String ammunition, double x, double above, double tray, List<Double> trays) {
    /** How high above what it lies on the middle of a shell is: on a cradle, so that the jaws find room under it. */
    public double lies() {
        return Math.max(shellRound, shape.feet());
    }

    public CraneKind {
        trays = List.copyOf(trays);
        boolean right = trays.size() == shape.grabs() && x >= shape.near() && x <= shape.far() && above <= shape.high() && tray <= above && tray >= shape.low() && !ammunition.isEmpty();
        for (int g = 0; right && g < trays.size(); g++) {
            right = trays.get(g) >= shape.from(g) && trays.get(g) <= shape.to(g) && (g == 0 || trays.get(g) - trays.get(g - 1) >= shape.apart());
        }
        if (!right) {
            throw new IllegalArgumentException("each grab needs a tray that it can reach together with the others: x " + x + ", " + above + " and " + tray + " high, y " + trays);
        }
        new CraneShells(shellLong, shellRound);      // refuses a shell without a size
    }
}
