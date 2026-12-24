package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The sheets of light round a dwarven ship. Together they are the faces of one long body with straight edges, like a honeycomb: 20 of them
 * have six corners and 12 have five, as no closed body has six everywhere. There is one body for every ship. It is only made as long,
 * high and wide as she needs, see {@link ShieldFit}, and that never changes which faces meet.
 *
 * <p>Rust has the same rule, moves the sheets and decides what they catch ({@code shield_sheets.rs}). Here they are drawn, and it is
 * said what is near and what is sheltered. All places are seen from the middle of the ship, along her axes.
 */
public final class ShieldSheets {
    /** Between two sheets, also straight across an edge where they meet at an angle. On a small body it is less, but never less than can be seen. */
    public static final double GAP = 4.0;
    private static final double LEAST_GAP = 0.5;
    /** Every shield has so many. */
    public static final int COUNT = 32;
    /** Farther from its place no sheet is pushed. */
    public static final double MOST_PUSH = 8.0;
    /** So many ticks ahead Rust looks at a shot. */
    static final double LOOK_AHEAD = 10.0;
    /** No body is longer than so many times its width or height: it is roomier instead. Nor is any half length less than {@link #LEAST_HALF}. */
    static final double LONGEST = 4.0;
    static final double LEAST_HALF = 4.0;
    /**
     * The faces in one eighth of a body whose half lengths are 1; the others are their mirror images. Each is where these three, times
     * the places along its length, height and width, add up to 1.
     */
    static final double[][] FACES = {
        {0.0, 0.0, 1.0}, {0.0, 0.8733, 0.3831}, {0.2530, 0.3594, 0.8192}, {0.2530, 0.9380, 0.0}, {0.5607, 0.0, 0.7497}, {0.5607, 0.6547, 0.2872}, {1.0526, 0.0, 0.0},
    };

    /**
     * @param middle from the middle of the ship, along her axes as the three directions; `out` is away from her
     * @param width  of all of it, as `height`
     * @param outline its corners as {@link #corners}(0) gives them, one after the other, with the last one again until there are {@link #CORNERS}
     * @param edges  of each straight edge of its outline the direction out of it, along the width and the height, and how far it is from the middle
     */
    public record Sheet(Vec3 middle, Vec3 right, Vec3 up, Vec3 out, double width, double height, double[][] edges, float[] outline) {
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
            float[] outline = new float[2 * CORNERS];
            for (int i = 0; i < outline.length; i++) {
                outline[i] = (float) corners[Math.min(i / 2, corners.length - 1)][i % 2];
            }
            return new Sheet(middle, right, up, out, width, height, edges, outline);
        }

        /** The corners of its outline moved in by so much, but never past half the way to its middle. */
        public double[][] corners(double in) {
            double least = Double.POSITIVE_INFINITY;
            for (double[] edge : edges) {
                least = Math.min(least, edge[2]);
            }
            double moved = Math.min(in, 0.5 * least);
            double[][] corners = new double[edges.length][];
            for (int i = 0; i < edges.length; i++) {
                double[] a = edges[(i + edges.length - 1) % edges.length];
                double[] b = edges[i];
                double across = a[0] * b[1] - a[1] * b[0];
                double m = a[2] - moved;
                double n = b[2] - moved;
                corners[i] = new double[] {(m * b[1] - n * a[1]) / across, (n * a[0] - m * b[0]) / across};
            }
            return corners;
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

    /** No sheet has more corners. */
    public static final int CORNERS = 6;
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

    /** After which share of a straight way something comes from outside through one that is pushed so far, or infinity. As in Rust, which decides. */
    public double entry(Vec3 from, Vec3 to, Vec2[] pushes) {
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

    /** Half the lengths of the body for this size, which may be too slim or too small. */
    private static Vec3 body(Vec3 size) {
        double least = Math.max(LEAST_HALF, Math.max(size.x, Math.max(size.y, size.z)) / LONGEST);
        return new Vec3(Math.max(size.x, least), Math.max(size.y, least), Math.max(size.z, least));
    }

    /** How large gaps, lines and the thickness are beside those of a large ship, up to 1. A body from 162 blocks on has the full ones, unless it is very flat. */
    public double fineness() {
        return fineness(body(size));
    }

    private static double fineness(Vec3 half) {
        double longest = Math.max(half.x, Math.max(half.y, half.z));
        double least = Math.min(half.x, Math.min(half.y, half.z));
        return Math.clamp(Math.min(longest / 81.0, least / 34.0), LEAST_GAP / GAP, 1.0);
    }

    private record Face(Vec3 out, double reach) {}

    /** Each sheet lies on a face of the body, which lies along its longest side, and is smaller by half a gap to every side. */
    private static List<Sheet> round(Vec3 size) {
        Vec3 half = body(size);
        Vec3 x = new Vec3(1.0, 0.0, 0.0);
        Vec3 y = new Vec3(0.0, 1.0, 0.0);
        Vec3 z = new Vec3(0.0, 0.0, 1.0);
        boolean isTower = half.y > half.x && half.y > half.z;
        Vec3 along = isTower ? y : half.z > half.x ? z : x;
        Vec3 high = isTower ? x : y;
        Vec3 wide = isTower || along == x ? z : x;
        double gap = GAP * fineness(half);
        List<Face> faces = new ArrayList<>();
        for (double[] face : FACES) {
            for (int mirrored = 0; mirrored < 8; mirrored++) {
                boolean isNew = true;
                double[] share = new double[3];
                for (int i = 0; i < 3; i++) {
                    boolean other = (mirrored >> i & 1) == 1;
                    share[i] = other ? -face[i] : face[i];
                    isNew &= !other || face[i] > 0.0;
                }
                if (isNew) {
                    Vec3 out = along.scale(share[0]).add(high.scale(share[1])).add(wide.scale(share[2])).multiply(1.0 / half.x, 1.0 / half.y, 1.0 / half.z);
                    faces.add(new Face(out.scale(1.0 / out.length()), 1.0 / out.length()));
                }
            }
        }
        List<Sheet> all = new ArrayList<>();
        for (Face face : faces) {
            Vec3 out = face.out;
            Vec3 up = upwards(out, along);
            Vec3 right = up.cross(out);
            // Everything within reach of the face, cut along each other face; most are too far away to touch it.
            double far = 2.0 * half.length();
            double[][] corners = {{far, -far}, {far, far}, {-far, far}, {-far, -far}};
            for (Face other : faces) {
                double a = other.out.dot(right);
                double b = other.out.dot(up);
                double length = Math.sqrt(a * a + b * b);
                if (other == face || length * length < 1.0e-12) {
                    continue; // itself, or the one on the other side
                }
                double straight = other.out.dot(out);
                // So much is left out that the edges are a whole gap apart straight across the corner.
                double inset = gap / 2.0 / Math.sqrt((1.0 + straight) / 2.0);
                corners = cut(corners, a / length, b / length, (other.reach - straight * face.reach) / length - inset);
            }
            double[] low = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
            double[] top = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
            for (double[] corner : corners) {
                for (int i = 0; i < 2; i++) {
                    low[i] = Math.min(low[i], corner[i]);
                    top[i] = Math.max(top[i], corner[i]);
                }
            }
            double middleX = (low[0] + top[0]) / 2.0;
            double middleY = (low[1] + top[1]) / 2.0;
            double[][] moved = Arrays.stream(corners).map(c -> new double[] {c[0] - middleX, c[1] - middleY}).toArray(double[][]::new);
            all.add(Sheet.of(out.scale(face.reach).add(right.scale(middleX)).add(up.scale(middleY)), right, up, out, moved));
        }
        return List.copyOf(all);
    }

    /** What is left of a flat shape on the inner side of an edge. */
    private static double[][] cut(double[][] corners, double outX, double outY, double reach) {
        List<double[]> left = new ArrayList<>();
        for (int k = 0; k < corners.length; k++) {
            double[] from = corners[k];
            double[] to = corners[(k + 1) % corners.length];
            double a = outX * from[0] + outY * from[1] - reach;
            double b = outX * to[0] + outY * to[1] - reach;
            if (a <= 0.0) {
                left.add(from);
            }
            if (a < 0.0 && b > 0.0 || a > 0.0 && b < 0.0) {
                double share = a / (a - b);
                left.add(new double[] {from[0] + (to[0] - from[0]) * share, from[1] + (to[1] - from[1]) * share});
            }
        }
        return left.toArray(double[][]::new);
    }

    /** Which way is up on a sheet: across the length of the body, so that its rune stands straight on it. On the ends and all round a tower it is up. */
    private static Vec3 upwards(Vec3 out, Vec3 along) {
        Vec3 up = Math.abs(out.y) < 0.9 ? new Vec3(0.0, 1.0, 0.0) : along.z > 0.0 ? new Vec3(1.0, 0.0, 0.0) : new Vec3(0.0, 0.0, 1.0);
        Vec3 lengthwise = along.subtract(out.scale(along.dot(out)));
        if (along.y > 0.0 || lengthwise.length() < 0.5) {
            Vec3 flat = up.subtract(out.scale(up.dot(out)));
            return flat.scale(1.0 / flat.length());
        }
        Vec3 across = lengthwise.cross(out);
        across = across.scale(1.0 / across.length());
        return across.dot(up) < 0.0 ? across.scale(-1.0) : across;
    }
}
