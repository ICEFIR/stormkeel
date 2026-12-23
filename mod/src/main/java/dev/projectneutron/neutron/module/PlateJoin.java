package dev.projectneutron.neutron.module;

import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3d;

/**
 * Where two flat pieces of plate are joined: a stretch of edge or a corner that both have and from which they go different ways. A corner is
 * a stretch without length. `scripts/ship_parts/plates.py` has the same rule, and both answer the cases in `plate_rules.json`.
 */
record PlateJoin(Vector3d a, Vector3d b) {
    /** So many thicknesses from a join two plates may still cut each other; the plates between them may still be to come. */
    private static final double NEAR = 2.25;
    /** Pieces that go the same way from an edge by more than this lie on each other; those that turn less close in a point (`Plate.SHARP`). */
    private static final double SAME = 0.75;
    /** No corner is a join where the pieces lie closer than 5 degrees to each other. */
    private static final double APART = 0.9962;

    /**
     * Whether two solids over the inner sides p and q are in the same place. All that they have in common must lie close to one join: no
     * further from it than `NEAR` thicknesses, nor than half as far as either piece reaches, and it must hold the middle of neither. Without
     * a join they may have nothing in common.
     */
    static boolean cuts(Vector3d[] p, PlateSolid above, Vector3d[] q, PlateSolid aboveQ, double thick, double play) {
        if (!above.cuts(aboveQ, 0)) {
            return false;
        }
        List<Vector3d> both = above.common(aboveQ, play / 2);
        return !both.isEmpty() && (above.spans(aboveQ.middle(), play / 2) || aboveQ.spans(above.middle(), play / 2) || joins(p, q).stream().noneMatch(join -> join.far(both) <= Math.min(NEAR * thick, Math.min(join.far(List.of(p)), join.far(List.of(q))) / 2)));
    }

    static List<PlateJoin> joins(Vector3d[] p, Vector3d[] q) {
        List<PlateJoin> out = new ArrayList<>();
        for (int i = 0; i < p.length; i++) {
            Vector3d a = p[i], way = way(p, i);
            double length = a.distance(p[(i + 1) % p.length]);
            for (int k = 0; k < q.length; k++) {
                Vector3d c = new Vector3d(q[k]).sub(a), d = new Vector3d(q[(k + 1) % q.length]).sub(a);
                double low = Math.max(Math.min(c.dot(way), d.dot(way)), 0), high = Math.min(Math.max(c.dot(way), d.dot(way)), length);
                if (new Vector3d(c).cross(way).length() < Plate.FLAT && new Vector3d(d).cross(way).length() < Plate.FLAT && high - low > 0.1) {
                    if (inward(p, i).dot(inward(q, k)) < SAME) {
                        out.add(new PlateJoin(new Vector3d(way).mul(low).add(a), new Vector3d(way).mul(high).add(a)));
                    }
                } else if (Plate.same(a, q[k]) && apart(p, i, q, k) < APART) {
                    out.add(new PlateJoin(a, a));
                }
            }
        }
        return out;
    }

    /** How far the furthest of some points lies from it. */
    private double far(List<Vector3d> points) {
        Vector3d way = new Vector3d(b).sub(a);
        double far = 0;
        for (Vector3d p : points) {
            Vector3d to = new Vector3d(p).sub(a);
            far = Math.max(far, to.sub(new Vector3d(way).mul(Math.clamp(to.dot(way) / Math.max(way.lengthSquared(), 1e-12), 0, 1))).length());
        }
        return far;
    }

    /** The way along the edge that begins at a corner. */
    private static Vector3d way(Vector3d[] at, int corner) {
        return new Vector3d(at[(corner + 1) % at.length]).sub(at[corner]).normalize();
    }

    /** The way from an edge into a flat piece. */
    private static Vector3d inward(Vector3d[] at, int edge) {
        return PlateSolid.normal(at).cross(way(at, edge)).normalize();
    }

    /** What is seen of a flat piece from one of its corners: all ways between two edges. */
    private record Fan(Vector3d after, Vector3d before, Vector3d up) {
        static Fan of(Vector3d[] at, int corner) {
            return new Fan(way(at, corner), way(at, (corner + at.length - 1) % at.length).negate(), PlateSolid.normal(at));
        }

        boolean holds(Vector3d way) {
            return new Vector3d(after).cross(way).dot(up) >= -1e-6 && new Vector3d(way).cross(before).dot(up) >= -1e-6;
        }

        /** The cosine of the angle from one of the other's edges to the inside of this one; -1 if it does not lie over it. */
        double under(Vector3d way) {
            Vector3d flat = new Vector3d(up).mul(-way.dot(up)).add(way);
            return flat.length() > 1e-6 && holds(flat) ? flat.length() : -1;
        }
    }

    /** The cosine of the smallest angle between two flat pieces, seen from a common corner; 1 if they lie in or across each other there. */
    private static double apart(Vector3d[] p, int i, Vector3d[] q, int k) {
        Fan one = Fan.of(p, i), two = Fan.of(q, k);
        Vector3d line = new Vector3d(one.up).cross(two.up), back = new Vector3d(line).negate();
        if (line.length() > 1e-6 && (one.holds(line) && two.holds(line) || one.holds(back) && two.holds(back))) {
            return 1;
        }
        double most = -1;
        for (Vector3d u : List.of(one.after, one.before)) {
            for (Vector3d v : List.of(two.after, two.before)) {
                most = Math.max(most, Math.max(u.dot(v), Math.max(two.under(u), one.under(v))));
            }
        }
        return most;
    }
}
