package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;

import java.util.Arrays;

/**
 * Finds the calm oval of a shield round a whole ship. It is worked out once, when the ship is loaded or was built on, never in a tick of a fight.
 *
 * <p>Every block is inside, masts and flags as well. The middle lies in the middle of the ship's length and width.
 */
final class ShieldFit {
    /** So many blocks at least are left between ship and shield. */
    static final double ROOM = 5.0;
    /** It is never longer than so many times its width or height, or it would look like a needle. */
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

    /** @param outline must not be empty; counted from where the {@link ShieldBody#middle} is to be counted from */
    static ShieldBody around(Outline outline) {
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
        return oval(corners, middle);
    }

    /** The smallest oval round these corners that is not too long. Only a few of them carry it, so it starts with few and takes up what sticks out. */
    private static ShieldBody oval(double[] corners, Vec3 middle) {
        double[] some = {corners[0], corners[1], corners[2]};
        for (int turn = 0; ; turn++) {
            double[] oval = smallest(some, false, false, false);
            double longest = Math.max(oval[0], oval[2]);
            if (longest > LONGEST * Math.min(oval[1], Math.min(oval[0], oval[2]))) {
                boolean flat = longest > LONGEST * oval[1];
                boolean narrowX = longest > LONGEST * oval[0];
                boolean narrowZ = longest > LONGEST * oval[2];
                oval = smallest(some, flat, narrowX, narrowZ);
                double least = Math.max(oval[0], oval[2]) / LONGEST; // the third may have become too small by now
                oval[1] = Math.max(oval[1], least);
                oval[0] = Math.max(oval[0], least);
                oval[2] = Math.max(oval[2], least);
            }
            int worst = 0;
            double most = 0.0;
            for (int i = 0; i < corners.length; i += 3) {
                double size = size(oval, corners[i], corners[i + 1], corners[i + 2]);
                if (size > most) {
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
    private static double[] smallest(double[] corners, boolean flat, boolean narrowX, boolean narrowZ) {
        int count = corners.length / 3;
        double[] weight = new double[count];
        Arrays.fill(weight, 1.0 / count);
        double fx = narrowX ? LONGEST : 1.0;
        double fy = flat ? LONGEST : 1.0;
        double fz = narrowZ ? LONGEST : 1.0;
        // Tied sides share one sum with the longest one.
        boolean xIsLong = !narrowX && (narrowZ || flat && meanSquare(corners, 0) >= meanSquare(corners, 2));
        boolean xTied = narrowX || xIsLong;
        boolean zTied = narrowZ || !xIsLong && (narrowX || flat);
        double[] sums = new double[3];
        double height = 0.0;
        for (int round = 0; round <= ROUNDS; round++) {
            height = 0.0;
            for (int i = 0; i < count; i++) {
                height += weight[i] * corners[3 * i + 1];
            }
            double x2 = 1.0e-9;
            double y2 = 1.0e-9;
            double z2 = 1.0e-9;
            for (int i = 0; i < count; i++) {
                double x = fx * corners[3 * i];
                double y = fy * (corners[3 * i + 1] - height);
                double z = fz * corners[3 * i + 2];
                x2 += weight[i] * x * x;
                y2 += weight[i] * y * y;
                z2 += weight[i] * z * z;
            }
            int tied = (xTied ? 1 : 0) + (flat ? 1 : 0) + (zTied ? 1 : 0);
            double shared = tied == 0 ? 1.0 : ((xTied ? x2 : 0.0) + (flat ? y2 : 0.0) + (zTied ? z2 : 0.0)) / tied;
            sums[0] = xTied ? shared : x2;
            sums[1] = flat ? shared : y2;
            sums[2] = zTied ? shared : z2;
            if (round == ROUNDS) {
                break;
            }
            for (int i = 0; i < count; i++) {
                double x = fx * corners[3 * i];
                double y = fy * (corners[3 * i + 1] - height);
                double z = fz * corners[3 * i + 2];
                weight[i] *= (x * x / sums[0] + y * y / sums[1] + z * z / sums[2] + 1.0) / 4.0;
            }
        }
        return new double[] {Math.sqrt(3.0 * sums[0]) / fx, Math.sqrt(3.0 * sums[1]) / fy, Math.sqrt(3.0 * sums[2]) / fz, height};
    }

    private static double meanSquare(double[] corners, int axis) {
        double sum = 0.0;
        for (int i = axis; i < corners.length; i += 3) {
            sum += corners[i] * corners[i];
        }
        return sum;
    }
}
