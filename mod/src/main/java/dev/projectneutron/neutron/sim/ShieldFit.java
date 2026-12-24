package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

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
        return new Fit(oval, ShieldBody.ofSheets(middle, wrapped(corners)));
    }

    /**
     * Half the lengths of the smallest body of {@link ShieldSheets} round these corners. Its faces are fixed, so only its height and width
     * beside its length are to be found: a search that goes on with ever smaller steps from the shape of the ship's box.
     */
    private static Vec3 wrapped(double[] corners) {
        double[] own = new double[3];
        for (int i = 0; i < corners.length; i++) {
            own[i % 3] = Math.max(own[i % 3], Math.abs(corners[i]));
        }
        int along = own[1] > own[0] && own[1] > own[2] ? 1 : own[2] > own[0] ? 2 : 0;
        int high = along == 1 ? 0 : 1;
        int wide = along == 2 ? 0 : 2;
        double[][] outmost = outmost(corners, along, high, wide);
        double length = own[along];
        double room = ROOM * Math.clamp(length / 60.0, 0.6, 1.0);
        double[] shape = {own[high] / length, own[wide] / length};
        double best = volume(outmost, room, shape);
        for (double step = 1.3; step > 1.0002; step = Math.sqrt(step)) {
            for (boolean better = true; better; ) {
                better = false;
                for (int way = 0; way < 4; way++) {
                    double[] next = shape.clone();
                    next[way / 2] *= way % 2 == 0 ? step : 1.0 / step;
                    double volume = next[way / 2] > 1.0 ? Double.POSITIVE_INFINITY : volume(outmost, room, next); // its length stays the longest
                    if (volume < best * (1.0 - 1.0e-9)) {
                        best = volume;
                        shape = next;
                        better = true;
                    }
                }
            }
        }
        double half = needed(outmost, room, shape);
        // In eighths of a block, so that it is the same number in Rust and for the players.
        double[] size = new double[3];
        size[high] = eighths(half * roomy(shape[0], half));
        size[wide] = eighths(half * roomy(shape[1], half));
        size[along] = Math.max(Math.max(eighths(half), eighths(ShieldSheets.LEAST_HALF)), Math.max(size[high], size[wide]) + 0.125); // the longest says which way it lies
        return new Vec3(size[0], size[1], size[2]);
    }

    private static double eighths(double value) {
        return Math.ceil(value * 8.0 - 1.0e-6) / 8.0;
    }

    /** A share of the length that is no smaller than a body may be slim or small. */
    private static double roomy(double share, double half) {
        return Math.max(share, Math.max(1.0 / ShieldSheets.LONGEST, ShieldSheets.LEAST_HALF / half));
    }

    private static double volume(double[][] outmost, double room, double[] shape) {
        double half = needed(outmost, room, shape);
        return half * half * half * roomy(shape[0], half) * roomy(shape[1], half);
    }

    /** Half the length of a body of this shape that has so much room everywhere between itself and these places. */
    private static double needed(double[][] outmost, double room, double[] shape) {
        double high = Math.max(shape[0], 1.0 / ShieldSheets.LONGEST);
        double wide = Math.max(shape[1], 1.0 / ShieldSheets.LONGEST);
        double most = 0.0;
        for (double[] face : ShieldSheets.FACES) { // the others are its mirror images
            double y = face[1] / high;
            double z = face[2] / wide;
            double farthest = 0.0;
            for (double[] at : outmost) {
                farthest = Math.max(farthest, face[0] * at[0] + y * at[1] + z * at[2]);
            }
            most = Math.max(most, farthest + room * Math.sqrt(face[0] * face[0] + y * y + z * z));
        }
        return most;
    }

    /**
     * Of all corners, as if they lay on one side of the middle, those that no other is beyond in every direction. A ship has thousands of
     * corners and only some hundred of these.
     */
    private static double[][] outmost(double[] corners, int along, int high, int wide) {
        double[][] all = new double[corners.length / 3][];
        for (int i = 0; i < all.length; i++) {
            all[i] = new double[] {Math.abs(corners[3 * i + along]), Math.abs(corners[3 * i + high]), Math.abs(corners[3 * i + wide])};
        }
        Arrays.sort(all, (a, b) -> Arrays.compare(b, a));
        TreeMap<Double, Double> widest = new TreeMap<>(); // of those before, which are all longer: how wide at which height
        List<double[]> kept = new ArrayList<>();
        for (double[] at : all) {
            Map.Entry<Double, Double> above = widest.ceilingEntry(at[1]);
            if (above != null && above.getValue() >= at[2]) {
                continue;
            }
            kept.add(at);
            widest.put(at[1], at[2]);
            for (var below = widest.lowerEntry(at[1]); below != null && below.getValue() <= at[2]; below = widest.lowerEntry(at[1])) {
                widest.remove(below.getKey());
            }
        }
        return kept.toArray(double[][]::new);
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
