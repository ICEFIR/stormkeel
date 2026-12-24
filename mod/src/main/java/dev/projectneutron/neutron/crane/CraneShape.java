package dev.projectneutron.neutron.crane;

/**
 * What a crane is. Its portal rolls along x and carries a row of grabs, the first at the lowest y. Each glides along the beam and goes up and
 * down by itself. They cannot pass each other.
 *
 * @param grabs    how many, 1 to {@link #MOST}
 * @param near     the least x of the portal's middle, `far`: the greatest
 * @param side     how far from the middle an outer grab gets, to both sides
 * @param apart    the least distance between two neighbours
 * @param high     the highest place of a grab, and where it parks
 * @param low      the lowest place of a grab: so far reach its chains
 * @param beam     the lower edge of the beam: nothing on deck may reach higher where the portal rolls
 * @param legFrom  y at which the legs begin, on both sides, `legTo`: where they end, `legLong`: half their length along x
 * @param feet     how far the open jaws reach below the middle of what they hold
 * @param longHalf half of what a grab and its load need along x, `wideHalf`: across, with open jaws
 * @param roll     blocks a tick along the rails at full speed, `glide`: along the beam, `lift`: up and down
 * @param ramp     ticks until it has full speed, and until it stands again
 * @param jaws     ticks to open or close them
 * @param rail     how high the rails stand on which the legs run: nothing else there may reach higher
 */
public record CraneShape(int grabs, double near, double far, double side, double apart, double high, double low, double beam, double legFrom, double legTo, double legLong,
    double feet, double longHalf, double wideHalf, double roll, double glide, double lift, double ramp, int jaws, double rail) {
    public static final int MOST = 6;
    /** Between what hangs and what it passes over. */
    static final double GAP = 1;
    /** Two things that only touch are not in each other's way, and a place at the very end of a reach is still in it. */
    static final double TOUCH = 1e-6;
    /** Under the jaws there is at least so much room above the deck, so that a load passes over people. */
    static final double PEOPLE = 3;
    /** Blocks a tick. Slower, and the ticks of a long way could no longer be counted. */
    static final double SLOWEST = 0.001;

    /** One whose legs run on the bare deck. */
    public CraneShape(int grabs, double near, double far, double side, double apart, double high, double low, double beam, double legFrom, double legTo, double legLong,
        double feet, double longHalf, double wideHalf, double roll, double glide, double lift, double ramp, int jaws) {
        this(grabs, near, far, side, apart, high, low, beam, legFrom, legTo, legLong, feet, longHalf, wideHalf, roll, glide, lift, ramp, jaws, 0);
    }

    public CraneShape {
        check(grabs >= 1 && grabs <= MOST, "a crane has 1 to " + MOST + " grabs, not " + grabs);
        check(near <= far, "the near end of the rails lies behind the far one");
        check(apart >= 2 * wideHalf, "grabs that are " + apart + " apart would touch with open jaws");
        check(side >= 0 && 2 * side >= (grabs - 1) * apart, grabs + " grabs do not fit on this beam");
        check(legFrom >= side + wideHalf && legTo >= legFrom && legLong >= 0, "an outer grab would touch a leg");
        check(feet >= 0 && longHalf > 0 && wideHalf > 0 && high - feet >= PEOPLE && low <= high && beam >= high, "the beam is too low");
        check(rail >= 0 && rail < beam, "rails that are " + rail + " high");
        check(roll >= SLOWEST && glide >= SLOWEST && lift >= SLOWEST && ramp >= 1 && ramp <= 1000 && jaws >= 1 && jaws <= 1000, "a crane needs time and speed, but not for ever");
        for (double value : new double[] {near, far, side, apart, high, low, beam, legFrom, legTo, legLong, feet, longHalf, wideHalf, roll, glide, lift, ramp, rail}) {
            check(Math.abs(value) <= 1000, "out of range: " + value);
        }
    }

    /** The least y that a grab reaches while the others make room for it. */
    double from(int grab) {
        return -side + grab * apart;
    }

    /** The greatest y that it reaches. */
    double to(int grab) {
        return side - (grabs - 1 - grab) * apart;
    }

    /** Whether the crane can stand like this: on its rails, each grab on the beam and none too near to its neighbour. */
    boolean holds(CraneTrip.Pose pose) {
        boolean right = pose.grabs().size() == grabs && pose.x() >= near - TOUCH && pose.x() <= far + TOUCH;
        for (int g = 0; right && g < grabs; g++) {
            CraneTrip.Hang grab = pose.grabs().get(g);
            right = grab.y() >= from(g) - TOUCH && grab.y() <= to(g) + TOUCH && grab.z() >= low - TOUCH && grab.z() <= high + TOUCH && grab.shut() >= 0 && grab.shut() <= 1
                && (g == 0 || grab.y() - pose.grabs().get(g - 1).y() >= apart - TOUCH);
        }
        return right;
    }

    private static void check(boolean right, String wrong) {
        if (!right) {
            throw new IllegalArgumentException(wrong);
        }
    }
}
