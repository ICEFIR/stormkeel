package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;

import java.util.Arrays;

/**
 * Finds the calm oval of a shield round a whole ship. It is worked out once, when the ship is loaded or was built on, never in a tick of a fight.
 *
 * <p>Every block is inside, masts and flags as well. The middle lies in the middle of the ship's length and width.
 */
final class ShieldFit {
    /**
     * By so many blocks each half length is more than the ship needs. As no oval is longer than {@link #LONGEST}, at least 4 blocks are
     * then left between ship and shield everywhere, also where it slants.
     */
    static final double ROOM = 5.0;
    /** No side of it is longer than so many times another, or it would look like a needle. */
    static final double LONGEST = 4.0;
    private static final int ROUNDS = 100;

    /** The ship as columns of blocks: for each its place, and where its lowest block begins and its highest ends. */
    static final class Outline {
        private double[] numbers = new double[1024];
        private int size;

        void add(double x, double z, double low, double high) {
            if (size + 4 > numbers.length) {
                numbers = Arrays.copyOf(numbers, 2 * size);
            }
            numbers[size++] = x;
            numbers[size++] = z;
            numbers[size++] = low;
            numbers[size++] = high;
        }

        boolean isEmpty() {
            return size == 0;
        }
    }

    private ShieldFit() {}

    /**
     * Both shields a ship can have.
     *
     * @param sheets sheets of light round her. Their middle is that of the whole ship, also in her height
     */
    record Fit(ShieldBody oval, ShieldBody sheets) {}

    /** @param outline must not be empty; counted from where the {@link ShieldBody#middle} is to be counted from */
    static Fit around(Outline outline) {
        double[] n = outline.numbers;
        double[] low = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] high = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (int i = 0; i < outline.size; i += 4) {
            low[0] = Math.min(low[0], n[i]);
            high[0] = Math.max(high[0], n[i] + 1.0);
            low[1] = Math.min(low[1], n[i + 2]);
            high[1] = Math.max(high[1], n[i + 3]);
            low[2] = Math.min(low[2], n[i + 1]);
            high[2] = Math.max(high[2], n[i + 1] + 1.0);
        }
        Vec3 middle = new Vec3(low[0] + high[0], low[1] + high[1], low[2] + high[2]).scale(0.5);
        // Seen from the middle the corners of a column that are farthest out; the two sides of a ship and its two ends count alike.
        double[] corners = new double[outline.size / 4 * 3 * 2];
        for (int i = 0, at = 0; i < outline.size; i += 4) {
            for (int k = 2; k < 4; k++) {
                corners[at++] = Math.abs(n[i] + 0.5 - middle.x) + 0.5;
                corners[at++] = n[i + k] - middle.y;
                corners[at++] = Math.abs(n[i + 1] + 0.5 - middle.z) + 0.5;
            }
        }
        ShieldBody oval = oval(corners, middle);
        Vec3 ship = new Vec3(high[0] - low[0], high[1] - low[1], high[2] - low[2]).scale(0.5);
        return new Fit(oval, new ShieldBody(middle, oval.half().add(0.0, Math.abs(oval.middle().y - middle.y), 0.0), false, new ShieldSheets(ship)));
    }

    /**
     * The smallest oval round these corners that is not too long. Only a few of them carry it, so it starts with one and takes up
     * what sticks out most. Which that is depends on the corners alone and not on their order: chunks come in none.
     */
    private static ShieldBody oval(double[] corners, Vec3 middle) {
        int first = 0;
        for (int i = 3; i < corners.length; i += 3) {
            if (Arrays.compare(corners, i, i + 3, corners, first, first + 3) > 0) {
                first = i;
            }
        }
        double[] some = Arrays.copyOfRange(corners, first, first + 3);
        for (int turn = 0; ; turn++) {
            double[] oval = smallest(some, 0, new boolean[3]);
            int longest = oval[2] > oval[0] ? 2 : 0;
            longest = oval[1] > oval[longest] ? 1 : longest;
            boolean[] tied = new boolean[3];
            boolean tooLong = false;
            for (int axis = 0; axis < 3; axis++) {
                tied[axis] = oval[longest] > LONGEST * oval[axis];
                tooLong |= tied[axis];
            }
            if (tooLong) {
                oval = smallest(some, longest, tied);
                double least = Math.max(oval[0], Math.max(oval[1], oval[2])) / LONGEST; // one that is not tied may have become too small by now
                for (int axis = 0; axis < 3; axis++) {
                    oval[axis] = Math.max(oval[axis], least);
                }
            }
            int worst = 0;
            double most = 0.0;
            for (int i = 0; i < corners.length; i += 3) {
                double size = size(oval, corners[i], corners[i + 1], corners[i + 2]);
                if (size > most || size == most && Arrays.compare(corners, i, i + 3, corners, worst, worst + 3) > 0) {
                    most = size;
                    worst = i;
                }
            }
            if (most < 1.01 || turn == 60) {
                double grow = Math.max(1.0, Math.sqrt(most)); // the rest of what sticks out
                return new ShieldBody(middle.add(0.0, oval[3], 0.0), new Vec3(oval[0], oval[1], oval[2]).scale(grow).add(ROOM, ROOM, ROOM));
            }
            some = Arrays.copyOf(some, some.length + 3);
            System.arraycopy(corners, worst, some, some.length - 3, 3);
        }
    }

    private static double size(double[] oval, double x, double y, double z) {
        double a = x / oval[0];
        double b = (y - oval[3]) / oval[1];
        double c = z / oval[2];
        return a * a + b * b + c * c;
    }

    /**
     * Half lengths and height of the smallest oval round the corners. Each corner has a weight, all start alike, and in each round
     * those far out gain and the others lose, until only those that carry the oval have any (Titterington's rule). A side that is
     * tied is as long as the longest divided by {@link #LONGEST}.
     */
    private static double[] smallest(double[] corners, int longest, boolean[] tied) {
        int count = corners.length / 3;
        double[] weight = new double[count];
        Arrays.fill(weight, 1.0 / count);
        double[] scale = new double[3];
        int together = 1; // tied sides share one sum with the longest one
        for (int axis = 0; axis < 3; axis++) {
            scale[axis] = tied[axis] ? LONGEST : 1.0;
            together += tied[axis] ? 1 : 0;
        }
        double[] sums = new double[3];
        double height = 0.0;
        for (int round = 0; round <= ROUNDS; round++) {
            height = 0.0;
            for (int i = 0; i < count; i++) {
                height += weight[i] * corners[3 * i + 1];
            }
            Arrays.fill(sums, 1.0e-9);
            for (int i = 0; i < count; i++) {
                double x = scale[0] * corners[3 * i];
                double y = scale[1] * (corners[3 * i + 1] - height);
                double z = scale[2] * corners[3 * i + 2];
                sums[0] += weight[i] * x * x;
                sums[1] += weight[i] * y * y;
                sums[2] += weight[i] * z * z;
            }
            double shared = 0.0;
            for (int axis = 0; axis < 3; axis++) {
                shared += axis == longest || tied[axis] ? sums[axis] / together : 0.0;
            }
            for (int axis = 0; axis < 3; axis++) {
                sums[axis] = axis == longest || tied[axis] ? shared : sums[axis];
            }
            if (round == ROUNDS) {
                break;
            }
            for (int i = 0; i < count; i++) {
                double x = scale[0] * corners[3 * i];
                double y = scale[1] * (corners[3 * i + 1] - height);
                double z = scale[2] * corners[3 * i + 2];
                weight[i] *= (x * x / sums[0] + y * y / sums[1] + z * z / sums[2] + 1.0) / 4.0;
            }
        }
        return new double[] {Math.sqrt(3.0 * sums[0]) / scale[0], Math.sqrt(3.0 * sums[1]) / scale[1], Math.sqrt(3.0 * sums[2]) / scale[2], height};
    }
}
