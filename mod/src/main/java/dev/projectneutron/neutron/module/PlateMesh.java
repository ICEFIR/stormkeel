package dev.projectneutron.neutron.module;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.IntToDoubleFunction;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * The faces of a plate as they are drawn, worked out without the client, one tile of the block's picture for each block of length and width.
 * How the picture lies hangs on the plate's plane, not on its edges or on who came first: on a level plate it lies as on the blocks around,
 * on any other its rows run level and begin at the lowest corner. On a twisted plate it runs on across the fold.
 *
 * Plates in one plane match, with these limits:
 * - On a slope the rows of two plates match only if their lowest corners lie at one height. Counted from elsewhere, rows would not meet
 *   where plates of different slope join at a common foot.
 * - Where a level plate meets one just above `LEVEL` that rises east or west, a tile lies a quarter turn from its neighbour.
 * - On a plate that runs neither along nor across the world's grid the columns can shift when a ship is assembled, for all its plates in
 *   that plane alike. Two that are only almost in one plane, as rounding of their corners leaves them, still match within a sixteenth of a
 *   tile, unless their directions fall on two sides of a rounding step; then they can differ by any part of a tile. Of 169,000 pairs tried
 *   with corners at thirds of a block none did.
 */
public final class PlateMesh {
    public enum Skin { FACE, EDGE }

    /** A flat face with three or more corners, each with its place in the picture, 0 to 1, and the way it looks. */
    public record Face(Vector3d[] at, float[][] uv, Vector3d normal, Skin skin) {}

    private final Plate plate;
    /** For each edge how thick the thickest plate is that shares it. */
    private final double[] beside;
    private final boolean banded;
    private final List<Face> out = new ArrayList<>();
    private Skin skin = Skin.FACE;

    private PlateMesh(Plate plate, List<Plate> others, boolean banded) {
        this.plate = plate;
        this.banded = banded;
        this.beside = new double[plate.inner.length];
        for (int i = 0; i < beside.length; i++) {
            Vector3d a = plate.inner[i], b = plate.inner[(i + 1) % beside.length];
            beside[i] = others.stream().filter(o -> o.id != plate.id && o.shares(a, b)).mapToDouble(o -> o.thick).max().orElse(0);
        }
    }

    /** `others` are the plates around it. `banded`: with a narrow band round its outer side. */
    public static List<Face> of(Plate plate, List<Plate> others, boolean banded) {
        PlateMesh mesh = new PlateMesh(plate, others, banded);
        mesh.build();
        return mesh.out;
    }

    /** A hair further out than it is, so that no side lies in the face of a block it ends flush with; but not into a neighbor. */
    private Vector3d corner(Vector3d[] from, int i) {
        Vector3d one = side(i), two = side((i + plate.inner.length - 1) % plate.inner.length);
        return new Vector3d(one).add(two).mul(0.003 / Math.max(0.3, 1 + one.dot(two))).add(from[i]);
    }

    /** The way out of the narrow side that starts at a corner; none where a neighbor is. */
    private Vector3d side(int i) {
        if (beside[i] > 0) {
            return new Vector3d();
        }
        return new Vector3d(plate.inner[(i + 1) % plate.inner.length]).sub(plate.inner[i]).cross(new Vector3d(plate.outer[i]).sub(plate.inner[i])).normalize();
    }

    /** Up to this slope, about three degrees, a plate counts as level. */
    static final double LEVEL = 0.05;
    /** Step to which the direction of the columns is rounded where they are counted from the world's middle. */
    private static final double TURN = Math.PI / 1600;

    /** The way the picture's right points on a plane that looks `normal`: east on a level one, else along the level line with up at its head. */
    static Vector3d right(Vector3d normal) {
        Vector3d way = Math.hypot(normal.x, normal.z) <= LEVEL ? new Vector3d(1, 0, 0) : new Vector3d(normal.z, 0, -normal.x);   // up x normal
        return way.sub(new Vector3d(normal).mul(way.dot(normal))).normalize();
    }

    /** Where in the picture of its plane a corner lies: by the world's own grid, but up a slope by the height above the lowest corner. */
    private double[] place(Vector3d corner, Vector3d normal, Vector3d u, Vector3d v) {
        if (Math.hypot(normal.x, normal.z) <= LEVEL) {
            return new double[] {corner.x, corner.z * Math.signum(v.z)};
        }
        double low = Arrays.stream(plate.inner).mapToDouble(c -> c.y).min().orElseThrow();
        double way = Math.rint(Math.atan2(u.z, u.x) / TURN) * TURN;   // else a hair between two directions grows to a part of a tile far from the world's middle
        return new double[] {corner.x * Math.cos(way) + corner.z * Math.sin(way), (corner.y - low) / v.y};
    }

    /** The half of a twisted plate from which its picture starts: the one with the most level rim edge, of those the lowest, then the one furthest west, then north. */
    private int[] first(List<int[]> faces) {
        int n = plate.inner.length;
        List<Integer> left = IntStream.range(0, n).boxed().toList();
        List<IntToDoubleFunction> rules = List.of(i -> Math.abs(new Vector3d(plate.inner[(i + 1) % n]).sub(plate.inner[i]).normalize().y), i -> plate.inner[i].y, i -> plate.inner[i].x, i -> plate.inner[i].z);
        for (IntToDoubleFunction rule : rules) {
            double least = left.stream().mapToDouble(rule::applyAsDouble).min().orElseThrow();
            left = left.stream().filter(i -> rule.applyAsDouble(i) < least + 1e-3).toList();
        }
        int start = left.getFirst();
        return faces.stream().filter(face -> Arrays.stream(face).filter(c -> c == start || c == (start + 1) % n).count() == 2).findFirst().orElseThrow();
    }

    private void build() {
        List<int[]> faces = new ArrayList<>(plate.faces());
        if (faces.size() > 1 && first(faces) != faces.getFirst()) {
            Collections.reverse(faces);
        }
        skin = Skin.FACE;
        broad(plate.outer, faces, false);
        broad(plate.inner, faces, true);
        skin = Skin.EDGE;
        for (int[] face : faces) {
            int n = face.length;
            Vector3d[] in = new Vector3d[n], up = new Vector3d[n];
            for (int i = 0; i < n; i++) {
                in[i] = corner(plate.inner, face[i]);
                up[i] = corner(plate.outer, face[i]);
            }
            if (banded && faces.size() == 1) {
                band(up, plate.normal(face));
            }
            for (int i = 0; i < n; i++) {
                int step = Math.floorMod(face[(i + 1) % n] - face[i], plate.inner.length);
                if (step == 1 && beside[face[i]] < plate.thick - 1e-3) {   // the fold of a twisted plate has no side, and one behind a neighbor is not seen
                    rim(in[i], in[(i + 1) % n], up[i], up[(i + 1) % n]);
                }
            }
        }
    }

    /** One broad side with one picture: its second half carries on that of the first, turned about the fold of this very side. */
    private void broad(Vector3d[] side, List<int[]> faces, boolean back) {
        Vector3d at = null, u = null, last = null;   // a place on this side, and
        double[] there = null;                     // where in the picture it lies
        double[][] laid = new double[side.length][];   // where in the picture each corner lies
        for (int[] face : faces) {
            Vector3d normal = PlateSolid.normal(Plate.pick(side, face));
            if (last == null) {
                Vector3d plane = plate.normal(face);
                u = right(plane);
                at = side[face[0]];
                there = place(plate.inner[face[0]], plane, u, new Vector3d(plane).cross(u));
                Vector3d over = new Vector3d(at).sub(plate.inner[face[0]]);   // a joined corner of the outer side does not lie straight above the inner one
                there[0] += over.dot(u);
                there[1] += over.dot(new Vector3d(plane).cross(u));
            } else {
                Quaterniond turn = new Quaterniond().rotationTo(last, normal);
                int[] first = faces.getFirst();
                Vector3d fold = side[Arrays.stream(face).filter(c -> Arrays.stream(first).anyMatch(d -> c == d)).findFirst().orElseThrow()];
                at = turn.transform(new Vector3d(at).sub(fold)).add(fold);
                u = turn.transform(new Vector3d(u));
            }
            u.sub(new Vector3d(normal).mul(u.dot(normal))).normalize();
            last = normal;
            Vector3d v = new Vector3d(normal).cross(u);
            Vector3d[] corners = new Vector3d[face.length];
            double[][] places = new double[face.length][];
            for (int i = 0; i < face.length; i++) {
                corners[i] = corner(side, face[i]);
                if (laid[face[i]] == null) {   // both halves have the ends of the fold at the very same place
                    Vector3d from = new Vector3d(corners[i]).sub(at);
                    laid[face[i]] = new double[] {there[0] + from.dot(u), there[1] + from.dot(v)};
                }
                places[i] = laid[face[i]];
            }
            sheet(corners, places, back ? new Vector3d(normal).negate() : normal, back);
        }
    }

    /** A flat face cut into tiles of one block; `places` says where in the picture its corners lie. */
    private void sheet(Vector3d[] corners, double[][] places, Vector3d normal, boolean back) {
        int n = corners.length;
        List<double[]> outline = Arrays.asList(places);
        double u0 = 1e9, u1 = -1e9, v0 = 1e9, v1 = -1e9;
        for (double[] p : places) {
            u0 = Math.min(u0, p[0]);
            u1 = Math.max(u1, p[0]);
            v0 = Math.min(v0, p[1]);
            v1 = Math.max(v1, p[1]);
        }
        Vector3d a = new Vector3d(corners[1]).sub(corners[0]), b = new Vector3d(corners[n - 1]).sub(corners[0]);
        double au = places[1][0] - places[0][0], av = places[1][1] - places[0][1], bu = places[n - 1][0] - places[0][0], bv = places[n - 1][1] - places[0][1], all = au * bv - av * bu;
        for (int i = (int) Math.floor(u0 + 1e-6); i < u1 - 1e-6; i++) {
            for (int j = (int) Math.floor(v0 + 1e-6); j < v1 - 1e-6; j++) {
                List<double[]> piece = cut(cut(cut(cut(outline, 0, i, 1), 0, i + 1, -1), 1, j, 1), 1, j + 1, -1);
                if (piece.size() < 3) {
                    continue;
                }
                Vector3d[] at = new Vector3d[piece.size()];
                float[][] uv = new float[piece.size()][];
                for (int k = 0; k < at.length; k++) {
                    double[] p = piece.get(back ? at.length - 1 - k : k);
                    double pu = p[0] - places[0][0], pv = p[1] - places[0][1];
                    at[k] = new Vector3d(corners[0]).add(new Vector3d(a).mul((pu * bv - pv * bu) / all)).add(new Vector3d(b).mul((pv * au - pu * av) / all));
                    at[k].set(exact(at[k].x), exact(at[k].y), exact(at[k].z));   // tiles that meet, also across the fold, share the very same corners, else specks show between them
                    uv[k] = new float[] {(float) (p[0] - i), (float) (1 - (p[1] - j))};
                }
                polygon(at, uv, normal);
            }
        }
    }

    private static double exact(double x) {
        return Math.rint(x * 65536) / 65536;
    }

    private static List<double[]> cut(List<double[]> shape, int axis, double at, int keep) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < shape.size(); i++) {
            double[] a = shape.get(i), b = shape.get((i + 1) % shape.size());
            double da = (a[axis] - at) * keep, db = (b[axis] - at) * keep;
            if (da >= 0) {
                out.add(a);
            }
            if (da > 0 && db < 0 || da < 0 && db > 0) {
                double t = da / (da - db);
                double other = a[1 - axis] + (b[1 - axis] - a[1 - axis]) * t;
                out.add(axis == 0 ? new double[] {at, other} : new double[] {other, at});
            }
        }
        return out;
    }

    /** A narrow band round the outer side, just above it, with its corners cut to meet. */
    private void band(Vector3d[] up, Vector3d normal) {
        int n = up.length;
        Vector3d[] on = new Vector3d[n], in = new Vector3d[n];
        for (int i = 0; i < n; i++) {
            Vector3d next = new Vector3d(up[(i + 1) % n]).sub(up[i]).normalize(), last = new Vector3d(up[(i + n - 1) % n]).sub(up[i]).normalize();
            on[i] = new Vector3d(normal).mul(0.004).add(up[i]);
            in[i] = new Vector3d(next).add(last).mul(2 / 16.0 / new Vector3d(next).cross(last).length()).add(on[i]);
        }
        for (int i = 0; i < n; i++) {
            int k = (i + 1) % n;
            double length = on[i].distance(on[k]);
            for (int j = 0; j < length - 1e-6; j++) {
                double s = j / length, e = Math.min(1, (j + 1) / length);
                float wide = (float) ((e - s) * length);
                polygon(new Vector3d[] {new Vector3d(on[i]).lerp(on[k], s), new Vector3d(on[i]).lerp(on[k], e), new Vector3d(in[i]).lerp(in[k], e), new Vector3d(in[i]).lerp(in[k], s)},
                    new float[][] {{0, 0.5f}, {wide, 0.5f}, {wide, 0.375f}, {0, 0.375f}}, normal);
            }
        }
    }

    private void rim(Vector3d a, Vector3d b, Vector3d a2, Vector3d b2) {
        double length = a.distance(b);
        Vector3d normal = new Vector3d(b).sub(a).cross(new Vector3d(a2).sub(a)).normalize();
        for (int k = 0; k < length - 1e-6; k++) {
            double s = k / length, e = Math.min(1, (k + 1) / length);
            float wide = (float) ((e - s) * length), thick = (float) plate.thick;
            polygon(new Vector3d[] {new Vector3d(a).lerp(b, s), new Vector3d(a).lerp(b, e), new Vector3d(a2).lerp(b2, e), new Vector3d(a2).lerp(b2, s)},
                new float[][] {{0, thick}, {wide, thick}, {wide, 0}, {0, 0}}, normal);
        }
    }

    /** Slivers without area have no way they look, and are left out. */
    private void polygon(Vector3d[] at, float[][] uv, Vector3d normal) {
        Vector3d sum = new Vector3d();
        for (int i = 1; i + 1 < at.length; i++) {
            sum.add(new Vector3d(at[i]).sub(at[0]).cross(new Vector3d(at[i + 1]).sub(at[0])));
        }
        if (normal.isFinite() && normal.lengthSquared() > 0.5 && sum.lengthSquared() > 1e-12) {
            out.add(new Face(at, uv, new Vector3d(normal), skin));
        }
    }

    /**
     * The space whose section draws a face: the one just behind it, for a face on a border belongs to the side that is filled. Where the plate
     * has no body there, as in a tip or inside a block, the nearest one of its own: only sections with a body in them are asked.
     */
    public static @Nullable BlockPos home(Set<BlockPos> bodies, Vector3d middle, Vector3d normal) {
        Vector3d in = new Vector3d(normal).mul(-1e-3).add(middle);
        BlockPos at = BlockPos.containing(in.x, in.y, in.z);
        return bodies.contains(at) ? at : bodies.stream().min(Comparator.comparingDouble((BlockPos p) -> p.getCenter().distanceToSqr(in.x, in.y, in.z)).thenComparing(Comparator.naturalOrder())).orElse(null);
    }
}
