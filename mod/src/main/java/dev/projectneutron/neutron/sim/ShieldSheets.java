package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The sheets of light round a dwarven ship. Together they are the faces of one long body with straight edges: the same cross-section
 * all along her middle part, drawn in towards bow and stern. All shares are fixed, so every ship has the same faces and only the size
 * of the body differs, see {@link ShieldFit}.
 *
 * <p>Rust has the same rule, moves the sheets and decides what they catch ({@code shield_sheets.rs}). Here they are drawn, and it is
 * said what is near and what is sheltered. All places are seen from the middle of the ship, along her axes.
 */
public final class ShieldSheets {
    /** Between two sheets, also straight across an edge where they meet at an angle. On a small body it is less. */
    public static final double GAP = 4.0;
    /** No shield has more. */
    public static final int MOST = 30;
    /** Farther from its place no sheet is pushed. */
    public static final double MOST_PUSH = 8.0;
    /** So many ticks ahead Rust looks at a shot. */
    static final double LOOK_AHEAD = 10.0;
    /** The corners of the cross-section in its first quarter, from the side up to the roof, in shares of half its width and height: an octagon. */
    private static final double[][] CORNERS = {{1.0, 0.40}, {0.52, 1.0}};
    /** The part of the length where the cross-section stays the same, how large it still is at bow and stern, and into how many sheets the middle part is cut. */
    private static final double MIDDLE = 0.56;
    private static final double END = 0.46;
    private static final int SPLIT = 1;

    /**
     * @param middle from the middle of the ship, along her axes as the three directions; `out` is away from her
     * @param width  of all of it, as `height`
     * @param edges  of each straight edge of its outline the direction out of it, along the width and the height, and how far it is from the middle
     */
    public record Sheet(Vec3 middle, Vec3 right, Vec3 up, Vec3 out, double width, double height, double[][] edges) {
        /** @param corners of its outline from its middle, counter-clockwise as seen from outside; it nowhere bends inwards */
        static Sheet of(Vec3 middle, Vec3 right, Vec3 up, Vec3 out, double[][] corners) {
            double[][] edges = new double[corners.length][];
            double width = 0.0;
            double height = 0.0;
            for (int i = 0; i < corners.length; i++) {
                double[] from = corners[i];
                double[] to = corners[(i + 1) % corners.length];
                double x = to[1] - from[1];
                double y = from[0] - to[0];
                double length = Math.hypot(x, y);
                edges[i] = new double[] {x / length, y / length, (x * from[0] + y * from[1]) / length};
                width = Math.max(width, 2.0 * Math.abs(from[0]));
                height = Math.max(height, 2.0 * Math.abs(from[1]));
            }
            return new Sheet(middle, right, up, out, width, height, edges);
        }

        /** How far a place is before it; below 0 behind it. */
        double before(Vec3 place) {
            return place.subtract(middle).dot(out);
        }

        /** By how much a place is past the edge that it is past most; 0 or less over the sheet. */
        double past(Vec3 place) {
            Vec3 from = place.subtract(middle);
            double x = from.dot(right);
            double y = from.dot(up);
            double most = Double.NEGATIVE_INFINITY;
            for (double[] edge : edges) {
                most = Math.max(most, x * edge[0] + y * edge[1] - edge[2]);
            }
            return most;
        }
    }

    private final Vec3 size;
    private final List<Sheet> all;
    private final double reach;

    /** @param size half the length of the body along each axis */
    public ShieldSheets(Vec3 size) {
        this.size = size;
        all = round(size);
        reach = all.stream().mapToDouble(s -> s.middle.length() + Math.hypot(s.width, s.height) / 2.0).max().orElseThrow() + MOST_PUSH;
    }

    public Vec3 size() {
        return size;
    }

    /** By their numbers in Rust. */
    public List<Sheet> all() {
        return all;
    }

    /** No sheet is ever farther out. */
    double reach() {
        return reach;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ShieldSheets sheets && sheets.size.equals(size);
    }

    @Override
    public int hashCode() {
        return size.hashCode();
    }

    /** Whether a place lies behind all of them, where the ship is. */
    public boolean holds(Vec3 place) {
        for (Sheet sheet : all) {
            if (sheet.before(place) > 0.0) {
                return false;
            }
        }
        return true;
    }

    /** Whether a place may be right before one, wherever that is pushed. */
    boolean isBefore(Vec3 place) {
        for (Sheet sheet : all) {
            if (sheet.before(place) > -0.01 && sheet.past(place) <= MOST_PUSH) {
                return true;
            }
        }
        return false;
    }

    /** Which one was hit at this place. */
    public int at(Vec3 place) {
        int best = 0;
        double least = Double.POSITIVE_INFINITY;
        for (int i = 0; i < all.size(); i++) {
            double away = Math.abs(all.get(i).before(place)) + Math.max(0.0, all.get(i).past(place));
            if (away < least) {
                least = away;
                best = i;
            }
        }
        return best;
    }

    /** After which share of a straight way something comes from outside through one that is pushed so far, or infinity. As in Rust, which decides. */
    double entry(Vec3 from, Vec3 to, Vec2[] pushes) {
        double first = Double.POSITIVE_INFINITY;
        for (int i = 0; i < all.size(); i++) {
            Sheet sheet = all.get(i);
            double before = sheet.before(from);
            double after = sheet.before(to);
            if (before >= -1.0e-4 && after <= 0.0 && after < before) {
                double share = Math.clamp(before / (before - after), 0.0, 1.0);
                Vec3 there = from.lerp(to, share).subtract(sheet.right.scale(pushes[i].x)).subtract(sheet.up.scale(pushes[i].y));
                if (share < first && sheet.past(there) <= 0.0) {
                    first = share;
                }
            }
        }
        return first;
    }

    /** How large gaps, lines and the thickness are beside those of a large ship, up to 1. A body from 162 blocks on has the full ones, unless it is very flat. */
    public double fineness() {
        return fineness(lengthwise(size));
    }

    private static double fineness(Vec3 half) {
        return Math.min(1.0, Math.min(Math.max(half.x, half.z) / 81.0, Math.min(half.x, Math.min(half.y, half.z)) / 24.0));
    }

    /** The body as if it lay along x. It is never longer than four times its width or height. */
    private static Vec3 lengthwise(Vec3 size) {
        double least = Math.max(size.x, Math.max(size.y, size.z)) / 4.0;
        double x = Math.max(size.x, least);
        double z = Math.max(size.z, least);
        return new Vec3(Math.max(x, z), Math.max(size.y, least), Math.min(x, z));
    }

    /** The faces of the body, their corners counter-clockwise as seen from outside, for one that lies along x. */
    static List<Vec3[]> faces(Vec3 size) {
        Vec3 half = lengthwise(size);
        List<double[]> ring = new ArrayList<>();
        int count = CORNERS.length;
        for (int quarter = 0; quarter < 4; quarter++) {
            for (int i = 0; i < count; i++) {
                double[] corner = CORNERS[quarter % 2 == 0 ? i : count - 1 - i];
                double z = quarter == 1 || quarter == 2 ? -corner[0] : corner[0];
                double y = quarter >= 2 ? -corner[1] : corner[1];
                if (ring.isEmpty() || ring.getLast()[0] != z || ring.getLast()[1] != y) {
                    ring.add(new double[] {z, y});
                }
            }
        }
        if (ring.getFirst()[0] == ring.getLast()[0] && ring.getFirst()[1] == ring.getLast()[1]) {
            ring.removeLast();
        }
        List<Vec3[]> all = new ArrayList<>();
        for (int i = 0; i < ring.size(); i++) {
            double[] p = ring.get(i);
            double[] q = ring.get((i + 1) % ring.size());
            for (int part = 0; part < SPLIT; part++) {
                double from = MIDDLE * (2.0 * part / SPLIT - 1.0);
                double to = MIDDLE * (2.0 * (part + 1) / SPLIT - 1.0);
                all.add(new Vec3[] {corner(half, from, 1.0, p), corner(half, to, 1.0, p), corner(half, to, 1.0, q), corner(half, from, 1.0, q)});
            }
            for (int way = -1; way <= 1; way += 2) {
                all.add(new Vec3[] {corner(half, way * MIDDLE, 1.0, p), corner(half, way, END, p), corner(half, way, END, q), corner(half, way * MIDDLE, 1.0, q)});
            }
        }
        for (int way = -1; way <= 1; way += 2) {
            double x = way;
            all.add(ring.stream().map(p -> corner(half, x, END, p)).toArray(Vec3[]::new));
        }
        for (Vec3[] face : all) {
            if (straightOut(face).dot(face[0]) < 0.0) {
                Collections.reverse(Arrays.asList(face));
            }
        }
        return all;
    }

    private static Vec3 corner(Vec3 half, double x, double share, double[] at) {
        return new Vec3(x * half.x, at[1] * share * half.y, at[0] * share * half.z);
    }

    static Vec3 straightOut(Vec3[] face) {
        return face[1].subtract(face[0]).cross(face[2].subtract(face[0])).normalize();
    }

    /** Each sheet lies on a face of the body, smaller by half a gap to every side. */
    private static List<Sheet> round(Vec3 size) {
        boolean alongZ = size.z > size.x;
        double gap = GAP * fineness(lengthwise(size));
        List<Vec3[]> faces = faces(size);
        List<Sheet> all = new ArrayList<>();
        for (Vec3[] face : faces) {
            Vec3 out = straightOut(face);
            Vec3 up = upwards(face, out);
            Vec3 right = up.cross(out);
            int count = face.length;
            Vec3 middle = Vec3.ZERO;
            for (Vec3 corner : face) {
                middle = middle.add(corner);
            }
            middle = middle.scale(1.0 / count);
            double[][] edges = new double[count][];
            for (int k = 0; k < count; k++) {
                Vec3 a = face[k];
                Vec3 b = face[(k + 1) % count];
                Vec3[] beside = faces.stream().filter(other -> other != face && has(other, a) && has(other, b)).findFirst().orElseThrow();
                // So much that the edges are a whole gap apart straight across the corner.
                double inset = gap / 2.0 / Math.sqrt((1.0 + out.dot(straightOut(beside))) / 2.0);
                Vec3 aside = b.subtract(a).normalize().cross(out);
                edges[k] = new double[] {aside.dot(right), aside.dot(up), aside.dot(a.subtract(middle)) - inset};
            }
            double[][] corners = new double[count][];
            double[] low = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
            double[] high = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
            for (int k = 0; k < count; k++) {
                double[] a = edges[(k + count - 1) % count];
                double[] b = edges[k];
                double across = a[0] * b[1] - a[1] * b[0];
                corners[k] = new double[] {(a[2] * b[1] - b[2] * a[1]) / across, (b[2] * a[0] - a[2] * b[0]) / across};
                for (int i = 0; i < 2; i++) {
                    low[i] = Math.min(low[i], corners[k][i]);
                    high[i] = Math.max(high[i], corners[k][i]);
                }
            }
            double x = (low[0] + high[0]) / 2.0;
            double y = (low[1] + high[1]) / 2.0;
            for (double[] corner : corners) {
                corner[0] -= x;
                corner[1] -= y;
            }
            all.add(Sheet.of(turned(alongZ, middle.add(right.scale(x)).add(up.scale(y))), turned(alongZ, right), turned(alongZ, up), turned(alongZ, out), corners));
        }
        return List.copyOf(all);
    }

    private static boolean has(Vec3[] face, Vec3 corner) {
        return Arrays.stream(face).anyMatch(other -> other.distanceToSqr(corner) < 1.0e-12);
    }

    /** Which way is up on a sheet: across its length, so that its rune stands straight on it. On the ends it is up. */
    private static Vec3 upwards(Vec3[] face, Vec3 out) {
        Vec3 up = Math.abs(out.y) < 0.9 ? new Vec3(0.0, 1.0, 0.0) : new Vec3(0.0, 0.0, 1.0);
        if (face.length != 4) {
            return up.subtract(out.scale(up.dot(out))).normalize();
        }
        Vec3 one = face[2].add(face[3]).subtract(face[0]).subtract(face[1]);
        Vec3 other = face[3].add(face[0]).subtract(face[1]).subtract(face[2]);
        Vec3 across = (Math.abs(one.x) > Math.abs(other.x) ? one : other).cross(out).normalize();
        return across.dot(up) < 0.0 ? across.scale(-1.0) : across;
    }

    private static Vec3 turned(boolean alongZ, Vec3 v) {
        return alongZ ? new Vec3(-v.z, v.y, v.x) : v;
    }
}
