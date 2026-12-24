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
 * @param home       where the portal stands when there is nothing to do, each grab over the line of its tray and right up; null if it may stay anywhere
 */
public record CraneKind(CraneShape shape, double shellLong, double shellRound, String ammunition, double x, double above, double tray, List<Double> trays, List<Spot> cradles, @Nullable Store store, @Nullable Double home) {
    /** The middle of a shell that lies there. */
    public record Spot(double x, double y, double z) {}

    /**
     * A store below deck, which takes everything. Its next shells lie ready under a hatch, and what the crane sets down there is stowed. Each grab has
     * its own place there, as it has its own tray, so nobody has to choose one.
     *
     * @param z      how high they lie, `places`: the y of each place, by grab
     * @param opens  ticks that its hatch needs to open or to shut; 0 if it has none that moves
     */
    public record Store(double x, double z, List<Double> places, int opens) {
        public Store {
            places = List.copyOf(places);
            check(opens >= 0 && opens <= 1000, "a hatch that needs " + opens + " ticks");
        }

        /** One that is always open. */
        public Store(double x, double z, List<Double> places) {
            this(x, z, places, 0);
        }

        Spot place(int grab) {
            return new Spot(x, places.get(grab), z);
        }
    }

    /** One that stays where its last trip has ended. */
    public CraneKind(CraneShape shape, double shellLong, double shellRound, String ammunition, double x, double above, double tray, List<Double> trays, List<Spot> cradles, @Nullable Store store) {
        this(shape, shellLong, shellRound, ammunition, x, above, tray, trays, cradles, store, null);
    }

    /** A crane with neither cradles nor store. */
    public CraneKind(CraneShape shape, double shellLong, double shellRound, String ammunition, double x, double above, double tray, List<Double> trays) {
        this(shape, shellLong, shellRound, ammunition, x, above, tray, trays, List.of(), null);
    }

    /** How high the middle of a shell is that somebody lays there: in a cradle where that has it, elsewhere on top of what stands there. */
    public double lies(CraneField field, double atX, double atY) {
        double top = field.top(atX - shellLong, atX + shellLong, atY - shellRound, atY + shellRound);
        return cradles.stream().filter(spot -> spot.x == atX && spot.y == atY && top <= spot.z - shellRound).mapToDouble(Spot::z).findFirst().orElse(top + lies());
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
        check(home == null || home >= shape.near() && home <= shape.far(), "the crane cannot rest at " + home + ", where its rails do not go");
        CraneShells all = new CraneShells(shellLong, shellRound);      // refuses a shell without a size
        for (Spot spot : cradles) {
            lie(all, spot, inWay(shape, shellLong, shellRound, x, trays, spot.x, spot.y), shape, "cradle");
        }
        if (store != null) {
            check(store.places.size() == shape.grabs(), "under the hatch there must be a place for each of the " + shape.grabs() + " grabs, not " + store.places.size());
            for (int g = 0; g < shape.grabs(); g++) {
                double y = store.places.get(g), before = g == 0 ? Double.NEGATIVE_INFINITY : store.places.get(g - 1);
                check(y >= shape.from(g) && y <= shape.to(g) && y - before >= Math.max(shape.apart(), shape.wideHalf() + shellRound), "grab " + g + " does not reach its place under the hatch together with the others: y " + store.places);
                lie(all, store.place(g), inWay(shape, shellLong, shellRound, x, trays, store.x, y), shape, "place of the store");
            }
        }
    }

    private static void check(boolean right, String wrong) {
        if (!right) {
            throw new IllegalArgumentException(wrong);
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
