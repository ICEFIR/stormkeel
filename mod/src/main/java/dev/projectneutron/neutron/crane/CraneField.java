package dev.projectneutron.neutron.crane;

import org.jetbrains.annotations.Nullable;

/**
 * How high things stand in the field of a crane, for each column of one block. Deck is 0, an open hatch is as low as the floor below it, and
 * {@link Double#POSITIVE_INFINITY} closes a column. What lies under something else counts as covered. Outside of it nothing is known, so all is closed.
 */
public final class CraneField {
    private final int fromX, fromY, sizeX, sizeY;
    private final double[] tops;

    /** Flat deck from one corner up to the other, the second one not included. */
    public CraneField(int fromX, int fromY, int toX, int toY) {
        if (toX <= fromX || toY <= fromY || (long) (toX - fromX) * (toY - fromY) > 1 << 16) {
            throw new IllegalArgumentException("a field of " + (toX - fromX) + " by " + (toY - fromY));
        }
        this.fromX = fromX;
        this.fromY = fromY;
        this.sizeX = toX - fromX;
        this.sizeY = toY - fromY;
        this.tops = new double[sizeX * sizeY];
    }

    /** How high this one column stands from now on. Outside of the field nothing happens. */
    public void set(int x, int y, double top) {
        if (Double.isNaN(top)) {
            throw new IllegalArgumentException("a column without a height");
        }
        if (x >= fromX && y >= fromY && x < fromX + sizeX && y < fromY + sizeY) {
            tops[(x - fromX) * sizeY + y - fromY] = top;
        }
    }

    /** How high this one column stands; closed outside of the field. */
    public double top(int x, int y) {
        return x >= fromX && y >= fromY && x < fromX + sizeX && y < fromY + sizeY ? tops[(x - fromX) * sizeY + y - fromY] : Double.POSITIVE_INFINITY;
    }

    public int columns() {
        return tops.length;
    }

    /** Along the rails, the column with this number. */
    public int x(int column) {
        return fromX + column / sizeY;
    }

    /** Across the rails. */
    public int y(int column) {
        return fromY + column % sizeY;
    }

    /** The highest thing in this rectangle. What only touches its edge does not count. Ask {@link CraneDeck}, which knows the shells as well. */
    public double top(double x0, double x1, double y0, double y1) {
        return topBeside(x0, x1, y0, y1, null, 0);
    }

    /** The same without the columns that lie wholly in `but`, which is from and to along the rails and across, and are no higher than `most`. */
    double topBeside(double x0, double x1, double y0, double y1, double @Nullable [] but, double most) {
        int left = first(x0) - fromX, right = last(x1) - fromX, low = first(y0) - fromY, up = last(y1) - fromY;
        if (!(left >= 0 && low >= 0 && right < sizeX && up < sizeY)) {
            return Double.POSITIVE_INFINITY;
        }
        double top = Double.NEGATIVE_INFINITY;
        for (int x = left; x <= right; x++) {
            boolean in = but != null && fromX + x >= but[0] - CraneShape.TOUCH && fromX + x + 1 <= but[1] + CraneShape.TOUCH;
            for (int y = low; y <= up; y++) {
                double high = tops[x * sizeY + y];
                if (high > top && !(in && high <= most + CraneShape.TOUCH && fromY + y >= but[2] - CraneShape.TOUCH && fromY + y + 1 <= but[3] + CraneShape.TOUCH)) {
                    top = high;
                }
            }
        }
        return top;
    }

    private static int first(double from) {
        return (int) Math.floor(from + CraneShape.TOUCH);
    }

    private static int last(double to) {
        return (int) Math.ceil(to - CraneShape.TOUCH) - 1;
    }
}
