package dev.projectneutron.neutron.module;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/** A flat piece of plate with three or four corners: the inner ones first, then the outer ones above them. */
public final class PlateSolid {
    /** Where a shot enters, the true side it meets, and the angle between its path and that side's normal: all that armor needs. */
    public record Hit(double along, Vec3 at, Vec3 normal, double degrees) {}

    private record Plane(Vector3d out, double at) {}

    private final Vector3d[] points;
    private final List<Plane> planes = new ArrayList<>();
    private final List<Vector3d> edges = new ArrayList<>();
    public final Vector3d normal;

    public PlateSolid(Vector3d[] inner, Vector3d[] outer) {
        int n = inner.length;
        points = new Vector3d[2 * n];
        Vector3d middle = new Vector3d();
        for (int i = 0; i < n; i++) {
            points[i] = inner[i];
            points[n + i] = outer[i];
            middle.add(inner[i]).add(outer[i]);
        }
        middle.div(2 * n);
        normal = normal(inner);
        plane(new Vector3d(normal).negate(), inner[0]);
        plane(new Vector3d(normal), outer[0]);
        for (int i = 0; i < n; i++) {
            Vector3d edge = new Vector3d(inner[(i + 1) % n]).sub(inner[i]);
            edges.add(new Vector3d(edge).normalize());
            Vector3d rise = new Vector3d(outer[i]).sub(inner[i]).add(outer[(i + 1) % n]).sub(inner[(i + 1) % n]);
            Vector3d side = edge.cross(rise).normalize();
            plane(side.dot(new Vector3d(middle).sub(inner[i])) > 0 ? side.negate() : side, inner[i]);
            edges.add(new Vector3d(outer[i]).sub(inner[i]).normalize());
        }
    }

    static Vector3d normal(Vector3d[] corners) {
        return new Vector3d(corners[1]).sub(corners[0]).cross(new Vector3d(corners[corners.length - 1]).sub(corners[0])).normalize();
    }

    private void plane(Vector3d out, Vector3d through) {
        planes.add(new Plane(out, out.dot(through)));
    }

    public boolean holds(double x, double y, double z, double play) {
        return planes.stream().allMatch(p -> p.out.x * x + p.out.y * y + p.out.z * z <= p.at + play);
    }

    public AABB around() {
        double[] low = {1e9, 1e9, 1e9}, high = {-1e9, -1e9, -1e9};
        for (Vector3d p : points) {
            for (int i = 0; i < 3; i++) {
                low[i] = Math.min(low[i], p.get(i));
                high[i] = Math.max(high[i], p.get(i));
            }
        }
        return new AABB(low[0], low[1], low[2], high[0], high[1], high[2]);
    }

    /** Whether it shares more than `play` with an upright box: no direction parts the two. */
    public boolean cuts(AABB box, double play) {
        Vector3d[] corners = new Vector3d[8];
        for (int i = 0; i < 8; i++) {
            corners[i] = new Vector3d((i & 1) == 0 ? box.minX : box.maxX, (i & 2) == 0 ? box.minY : box.maxY, (i & 4) == 0 ? box.minZ : box.maxZ);
        }
        return !parted(corners, List.of(new Vector3d(1, 0, 0), new Vector3d(0, 1, 0), new Vector3d(0, 0, 1)), List.of(new Vector3d(1, 0, 0), new Vector3d(0, 1, 0), new Vector3d(0, 0, 1)), play);
    }

    public boolean cuts(PlateSolid other, double play) {
        return !parted(other.points, other.planes.stream().map(Plane::out).toList(), other.edges, play);
    }

    private boolean parted(Vector3d[] theirs, List<Vector3d> sides, List<Vector3d> theirEdges, double play) {
        List<Vector3d> axes = new ArrayList<>(sides);
        planes.forEach(p -> axes.add(p.out));
        edges.forEach(a -> theirEdges.forEach(b -> axes.add(new Vector3d(a).cross(b))));
        for (Vector3d axis : axes) {
            if (axis.lengthSquared() < 1e-6) {
                continue;
            }
            Vector3d way = new Vector3d(axis).normalize();
            double a0 = 1e9, a1 = -1e9, b0 = 1e9, b1 = -1e9;
            for (Vector3d p : points) {
                a0 = Math.min(a0, p.dot(way));
                a1 = Math.max(a1, p.dot(way));
            }
            for (Vector3d p : theirs) {
                b0 = Math.min(b0, p.dot(way));
                b1 = Math.max(b1, p.dot(way));
            }
            if (Math.min(a1, b1) - Math.max(a0, b0) <= play) {
                return true;
            }
        }
        return false;
    }

    public @Nullable Hit shot(Vec3 from, Vec3 to) {
        Vector3d start = new Vector3d(from.x, from.y, from.z), way = new Vector3d(to.x, to.y, to.z).sub(start);
        double in = Double.NEGATIVE_INFINITY, out = Double.POSITIVE_INFINITY;
        Vector3d side = null;
        for (Plane p : planes) {
            double speed = p.out.dot(way), left = p.at - p.out.dot(start);
            if (Math.abs(speed) < 1e-12) {
                if (left < 0) {
                    return null;
                }
            } else if (speed < 0) {
                if (left / speed > in) {
                    in = left / speed;
                    side = p.out;
                }
            } else {
                out = Math.min(out, left / speed);
            }
        }
        if (side == null || in > out || in < 0 || in > 1) {
            return null;
        }
        return new Hit(in, from.lerp(to, in), new Vec3(side.x, side.y, side.z), Math.toDegrees(Math.acos(Math.clamp(-side.dot(way.normalize()), 0, 1))));
    }
}
