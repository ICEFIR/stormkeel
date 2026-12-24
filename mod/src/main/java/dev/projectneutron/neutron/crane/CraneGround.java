package dev.projectneutron.neutron.crane;

/** What stands under a crane. */
@FunctionalInterface
public interface CraneGround {
    /** The highest thing in this rectangle, from the first corner up to the second one. What only touches its edge does not count. */
    double top(double x0, double x1, double y0, double y1);
}
