package dev.projectneutron.neutron.module;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * The faces of a plate as they are drawn, worked out without the client. Its picture runs along its most level edge, one tile of the block's
 * picture for each block of length and width, so that neighbours match. On a twisted plate it runs on across the fold.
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

    private void build() {
        List<int[]> faces = plate.faces();
        Vector3d zero = null, u = null, v = null, normal = null;
        for (int[] given : faces) {
            int n = given.length, start = 0;
            double level = 2, low = 1e9;
            for (int i = 0; i < n; i++) {   // from the most level edge, the lower one of two
                Vector3d way = new Vector3d(plate.inner[given[(i + 1) % n]]).sub(plate.inner[given[i]]);
                double steep = Math.abs(way.normalize().y), height = plate.inner[given[i]].y;
                if (steep < level - 1e-3 || steep < level + 1e-3 && height < low - 1e-3) {
                    level = steep;
                    low = height;
                    start = i;
                }
            }
            int[] face = new int[n];
            for (int i = 0; i < n; i++) {
                face[i] = given[(start + i) % n];
            }
            Vector3d[] in = new Vector3d[n], up = new Vector3d[n];
            for (int i = 0; i < n; i++) {
                in[i] = corner(plate.inner, face[i]);
                up[i] = corner(plate.outer, face[i]);
            }
            Vector3d along = new Vector3d(in[1]).sub(in[0]).normalize(), up1 = new Vector3d(along).cross(new Vector3d(in[n - 1]).sub(in[0])).normalize();
            if (normal == null) {
                zero = in[0];
                u = along;
                v = new Vector3d(up1).cross(u);
            } else {   // the second half carries on the picture of the first, turned about the fold
                Quaterniond turn = new Quaterniond().rotationTo(normal, up1);
                Vector3d fold = corner(plate.inner, Arrays.stream(given).filter(c -> Arrays.stream(faces.getFirst()).anyMatch(d -> c == d)).findFirst().orElseThrow());
                zero = turn.transform(new Vector3d(zero).sub(fold)).add(fold);
                u = turn.transform(new Vector3d(u));
                v = new Vector3d(up1).cross(u);
            }
            normal = up1;
            skin = Skin.FACE;
            sheet(up, up[0], zero, u, v, normal, false);
            sheet(in, in[0], zero, u, v, new Vector3d(normal).negate(), true);
            skin = Skin.EDGE;
            if (banded && faces.size() == 1) {
                band(up, normal);
            }
            for (int i = 0; i < n; i++) {
                int step = Math.floorMod(face[(i + 1) % n] - face[i], plate.inner.length);
                if (step == 1 && beside[face[i]] < plate.thick - 1e-3) {   // the fold of a twisted plate has no side, and one behind a neighbor is not seen
                    rim(in[i], in[(i + 1) % n], up[i], up[(i + 1) % n]);
                }
            }
        }
    }

    /** One broad side, cut into tiles of one block. `base` lies in its plane; `zero` is where the texture starts. */
    private void sheet(Vector3d[] corners, Vector3d base, Vector3d zero, Vector3d u, Vector3d v, Vector3d normal, boolean back) {
        List<double[]> outline = new ArrayList<>();
        double u0 = 1e9, u1 = -1e9, v0 = 1e9, v1 = -1e9;
        for (Vector3d c : corners) {
            double[] p = {new Vector3d(c).sub(zero).dot(u), new Vector3d(c).sub(zero).dot(v)};
            outline.add(p);
            u0 = Math.min(u0, p[0]);
            u1 = Math.max(u1, p[0]);
            v0 = Math.min(v0, p[1]);
            v1 = Math.max(v1, p[1]);
        }
        double height = new Vector3d(base).sub(zero).dot(normal);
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
                    at[k] = new Vector3d(zero).add(new Vector3d(u).mul(p[0])).add(new Vector3d(v).mul(p[1])).add(new Vector3d(normal).mul(height));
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
                double other = exact(a[1 - axis] + (b[1 - axis] - a[1 - axis]) * t);
                out.add(axis == 0 ? new double[] {at, other} : new double[] {other, at});   // tiles that meet share the very same corners, else specks show between them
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
