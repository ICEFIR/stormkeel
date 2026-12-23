package dev.projectneutron.neutron.module;

import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Works out a plate from what was clicked. */
public final class PlateSpan {
    public enum Kind { CORNER, EDGE, FACE }

    /** A clicked point of a block or a plate: the way out of its surface, the edge it lies on and the way into the block along that; for a whole edge both its ends. */
    public record Snap(Kind kind, Vector3d at, Vector3d out, @Nullable Vector3d edge, @Nullable Vector3d[] whole) {
        public static Snap whole(Vector3d a, Vector3d b, Vector3d out) {
            return new Snap(Kind.EDGE, new Vector3d(a).add(b).mul(0.5), out, new Vector3d(b).sub(a).normalize(), new Vector3d[] {a, b});
        }
    }

    private PlateSpan() {}

    /** The corners of the plate, seen from outside against the clock; three when one end is a point. `turn` is in degrees about its length. */
    public static Vector3d @Nullable [] between(Snap from, Snap to, double width, int turn, Vector3d viewer) {
        Vector3d[] a = from.whole, b = to.whole;
        Vector3d along = new Vector3d(to.at).sub(from.at);
        if (along.length() < 0.2) {
            return null;
        }
        if (a != null || b != null) {
            if (a == null) {
                a = across(b, new Vector3d(along).negate());
            } else if (b == null) {
                b = across(a, along);
            }
            if (a[0].distance(b[0]) + a[1].distance(b[1]) > a[0].distance(b[1]) + a[1].distance(b[0])) {
                b = new Vector3d[] {b[1], b[0]};
            }
        } else {
            Vector3d length = new Vector3d(along).normalize();
            Vector3d side = from.edge != null && Math.abs(from.edge.dot(length)) < 0.9 ? new Vector3d(from.edge) : to.edge != null && Math.abs(to.edge.dot(length)) < 0.9 ? new Vector3d(to.edge) : new Vector3d(length).cross(from.out);
            if (side.length() < 0.1) {
                side = new Vector3d(length).cross(new Vector3d(viewer).sub(from.at));
            }
            if (Math.abs(side.normalize().dot(length)) > 0.5 || turn != 0) {
                side.sub(new Vector3d(length).mul(side.dot(length))).normalize();
            }
            new Quaterniond().rotateAxis(Math.toRadians(turn), length).transform(side);
            double low = from.kind == Kind.CORNER ? 0 : -width / 2;
            a = new Vector3d[] {new Vector3d(side).mul(low).add(from.at), new Vector3d(side).mul(low + width).add(from.at)};
            b = new Vector3d[] {new Vector3d(side).mul(low).add(to.at), new Vector3d(side).mul(low + width).add(to.at)};
        }
        boolean pointA = Plate.same(a[0], a[1]), pointB = Plate.same(b[0], b[1]);
        if (pointA && pointB) {
            return null;
        }
        Vector3d[] out = pointA ? new Vector3d[] {b[0], b[1], a[0]} : pointB ? new Vector3d[] {a[0], a[1], b[0]} : new Vector3d[] {a[0], a[1], b[1], b[0]};
        Vector3d outward = new Vector3d(from.out).add(to.out);
        Vector3d normal = PlateSolid.normal(out);
        double facing = normal.dot(outward);
        if (Math.abs(facing) < 0.05) {
            facing = normal.dot(new Vector3d(viewer).sub(from.at));
        }
        if (facing < 0) {   // the same plate from the other side
            Vector3d swap = out[0];
            out[0] = out[1];
            out[1] = swap;
            if (out.length == 4) {
                swap = out[2];
                out[2] = out[3];
                out[3] = swap;
            }
        }
        Vector3d[] copy = new Vector3d[out.length];
        for (int i = 0; i < out.length; i++) {
            copy[i] = new Vector3d(out[i]);
        }
        return copy;
    }

    /** The far edge opposite a whole one, at a right angle to it. */
    private static Vector3d[] across(Vector3d[] edge, Vector3d along) {
        Vector3d way = new Vector3d(edge[1]).sub(edge[0]);
        Vector3d straight = new Vector3d(along);
        if (way.length() > 1e-6) {
            way.normalize();
            straight.sub(way.mul(along.dot(way)));
        }
        return new Vector3d[] {new Vector3d(edge[0]).add(straight), new Vector3d(edge[1]).add(straight)};
    }
}
