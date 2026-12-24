package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The shields that a round may meet on its way in this tick, the earliest first, and no more than there is room for. However
 * many there are, a way never takes more commands than this.
 */
final class NearShields {
    /** So much larger a shield counts here, for all that rounding can do. */
    private static final double MARGIN = 0.5;

    record Near(int id, Vec3[] seen, double from) {}

    private final int mostCommands;
    private final List<Near> all = new ArrayList<>();
    private int commands;
    private double seenTo;

    NearShields(int mostCommands) {
        this.mostCommands = mostCommands;
    }

    void clear() {
        all.clear();
        commands = 0;
        seenTo = 1.0;
    }

    void add(int id, ShieldBody body, Vec3[] seen) {
        double from = reaches(seen, body.grown(MARGIN));
        if (from > 1.0 && body.sheets() != null) {
            from = 1.0; // a sheet may come to meet it in one of the next ticks
        }
        if (from <= 1.0) {
            all.add(new Near(id, seen, from));
        }
    }

    /**
     * Leaves out the shields that there is no room for, and those behind {@code seenTo}.
     *
     * @return up to which share of the way everything is in: less than asked if some are left out, and less than 0 if there
     *         are more at the very beginning than anybody can look at
     */
    double choose(double seenTo) {
        all.removeIf(shield -> shield.from > seenTo);
        all.sort(Comparator.comparingDouble(Near::from).thenComparingInt(Near::id));
        this.seenTo = seenTo;
        int kept = 0;
        commands = 0;
        while (kept < all.size()) {
            int more = FlightCommands.forShield(all.get(kept).seen.length);
            if (commands + more > mostCommands) {
                double cut = all.get(kept).from;
                all.subList(kept, all.size()).clear();
                this.seenTo = cut > 0.0 ? cut : -1.0;
                break;
            }
            commands += more;
            kept++;
        }
        return this.seenTo;
    }

    int commands() {
        return commands;
    }

    List<Near> all() {
        return all;
    }

    /** After which share of the way it comes into this body, or infinity. 0 if it is inside from the beginning. */
    static double reaches(Vec3[] seen, ShieldBody body) {
        return body.holds(seen[0]) ? 0.0 : ShieldWay.entry(seen, body);
    }
}
