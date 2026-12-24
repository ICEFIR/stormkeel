package dev.projectneutron.neutron.crane;

import java.util.List;
import java.util.stream.IntStream;
import org.jetbrains.annotations.Nullable;

/**
 * One kind of crane together with what it feeds: behind each gun a tray, and each grab has its own.
 *
 * @param shellLong  half the length of a shell, `shellRound`: half its thickness
 * @param ammunition the kind of shell that the guns take
 * @param x          where the portal stands over the trays, `above`: how high the shells hang there until they may go down, `tray`: where they lie
 * @param trays      the y of each tray, by grab
 * @param cradles    where the crane likes to lay shells on deck, by itself
 * @param store      null if there is none
 */
public record CraneKind(CraneShape shape, double shellLong, double shellRound, String ammunition, double x, double above, double tray, List<Double> trays, List<Spot> cradles, @Nullable Store store) {
    /** The middle of a shell that lies there. */
    public record Spot(double x, double y, double z) {}

    /**
     * A store below deck. Its next shells lie ready in some places under a hatch, and what the crane sets down there is stowed.
     *
     * @param holds how many it has room for
     */
    public record Store(List<Spot> ready, int holds) {
        public Store {
            ready = List.copyOf(ready);
        }
    }

    /** A crane with neither cradles nor store. */
    public CraneKind(CraneShape shape, double shellLong, double shellRound, String ammunition, double x, double above, double tray, List<Double> trays) {
        this(shape, shellLong, shellRound, ammunition, x, above, tray, trays, List.of(), null);
    }

    /** How high above what it lies on the middle of a shell is: on a cradle, so that the jaws find room under it. */
    public double lies() {
        return Math.max(shellRound, shape.feet());
    }

    public CraneKind {
        trays = List.copyOf(trays);
        cradles = List.copyOf(cradles);
        boolean right = trays.size() == shape.grabs() && x >= shape.near() && x <= shape.far() && above <= shape.high() && tray <= above && tray >= shape.low() && !ammunition.isEmpty();
        for (int g = 0; right && g < trays.size(); g++) {
            right = trays.get(g) >= shape.from(g) && trays.get(g) <= shape.to(g) && (g == 0 || trays.get(g) - trays.get(g - 1) >= shape.apart());
        }
        if (!right) {
            throw new IllegalArgumentException("each grab needs a tray that it can reach together with the others: x " + x + ", " + above + " and " + tray + " high, y " + trays);
        }
        CraneShells all = new CraneShells(shellLong, shellRound);      // refuses a shell without a size
        for (Spot spot : cradles) {
            lie(all, spot, inWay(shape, shellLong, shellRound, x, trays, spot.x, spot.y), shape, "cradle");
        }
        if (store != null) {
            if (store.ready.isEmpty() || store.holds < 1 || store.holds > CraneShells.MOST || store.ready.stream().anyMatch(spot -> spot.x != store.ready.getFirst().x || spot.z != store.ready.getFirst().z)) {
                throw new IllegalArgumentException("a store has places in one line across the rails, and room for 1 to " + CraneShells.MOST + " shells");
            }
            for (Spot spot : store.ready) {
                lie(all, spot, inWay(shape, shellLong, shellRound, x, trays, spot.x, spot.y), shape, "place of the store");
            }
        }
    }

    /** Whether a shell there would lie in the way down into the trays. */
    boolean inWay(double atX, double atY) {
        return inWay(shape, shellLong, shellRound, x, trays, atX, atY);
    }

    private static boolean inWay(CraneShape shape, double shellLong, double shellRound, double x, List<Double> trays, double atX, double atY) {
        return Math.abs(atX - x) < shape.longHalf() + shellLong && trays.stream().anyMatch(tray -> Math.abs(atY - tray) < shape.wideHalf() + shellRound);
    }

    private static void lie(CraneShells all, Spot spot, boolean inWay, CraneShape shape, String what) {
        boolean reached = !inWay && IntStream.range(0, shape.grabs()).anyMatch(g -> spot.y >= shape.from(g) && spot.y <= shape.to(g));
        if (!reached || !(spot.x >= shape.near() && spot.x <= shape.far() && spot.z >= shape.low() && spot.z <= shape.high()) || all.put("x", spot.x, spot.y, spot.z) == 0) {
            throw new IllegalArgumentException("no grab reaches this " + what + ", or it lies in the way to the trays or to another one: " + spot);
        }
    }
}
