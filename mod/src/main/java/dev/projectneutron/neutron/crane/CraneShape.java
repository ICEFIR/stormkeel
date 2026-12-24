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
 * @param beam     the lower edge of the beam: nothing on deck may reach higher where the portal rolls
 * @param legFrom  y at which the legs begin, on both sides, `legTo`: where they end, `legLong`: half their length along x
 * @param feet     how far the open jaws reach below the middle of what they hold
 * @param longHalf half of what a grab and its load need along x, `wideHalf`: across, with open jaws
 * @param roll     blocks a tick along the rails at full speed, `glide`: along the beam, `lift`: up and down
 * @param ramp     ticks until it has full speed, and until it stands again
 * @param jaws     ticks to open or close them
 */
public record CraneShape(int grabs, double near, double far, double side, double apart, double high, double beam, double legFrom, double legTo, double legLong,
    double feet, double longHalf, double wideHalf, double roll, double glide, double lift, double ramp, int jaws) {
    public static final int MOST = 6;
    /** Between what hangs and what it passes over. */
    static final double GAP = 1;
    /** Under the jaws there is at least so much room above the deck, so that a load passes over people. */
    static final double PEOPLE = 3;

    public CraneShape {
        check(grabs >= 1 && grabs <= MOST, "a crane has 1 to " + MOST + " grabs, not " + grabs);
        check(near <= far, "the near end of the rails lies behind the far one");
        check(apart >= 2 * wideHalf, "grabs that are " + apart + " apart would touch with open jaws");
        check(side >= 0 && 2 * side >= (grabs - 1) * apart, grabs + " grabs do not fit on this beam");
        check(legFrom >= side + wideHalf && legTo >= legFrom && legLong >= 0, "an outer grab would touch a leg");
        check(feet >= 0 && longHalf > 0 && wideHalf > 0 && high - feet >= PEOPLE && beam >= high, "the beam is too low");
        check(roll > 0 && glide > 0 && lift > 0 && ramp >= 1 && jaws >= 1, "a crane needs time and speed");
        for (double value : new double[] {near, far, side, apart, high, beam, legFrom, legTo, legLong, feet, longHalf, wideHalf, roll, glide, lift, ramp}) {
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

    private static void check(boolean right, String wrong) {
        if (!right) {
            throw new IllegalArgumentException(wrong);
        }
    }
}
