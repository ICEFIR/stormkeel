package dev.projectneutron.neutron.module;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.projectneutron.neutron.block.BuildingBlocks;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3d;
import org.joml.Vector3d;

/**
 * A plate between two edges: corners 0 and 1 lie on the first, 2 and 3 on the second, three corners make a triangle. They are the
 * inner side, where the plate rests on what is below; the outer side lies `thick` above. Counted from the space that keeps it.
 */
public final class Plate {
    /** So far off its plane a corner still counts as flat. */
    private static final double FLAT = 1 / 32.0;

    private static final double FINE = 65536;

    /** Thicknesses a player can choose, in the quarters that armor is counted in. */
    public static final double[] STEPS = {0.25, 0.5, 0.75, 1};
    /** The step a player starts with; what an item of it costs is counted in this thickness. */
    public static final int NORMAL = 1;

    /** Outward sides that turn away from each other further than this do not close in a point: it would grow longer than three thicknesses. */
    private static final double SHARP = -0.75;
    /** So many thicknesses from a common corner two plates may still cut each other. */
    private static final double JOIN = 2;

    public final int id;
    public final Vector3d[] inner;
    public final Vector3d[] outer;
    public final double thick;
    public final BlockState look;
    /** How many spaces it filled when it was set down. A block that it ran into may go; none of these may. */
    int spaces;
    /** Name of a material that is not in the game now, for which `look` stands in; it is saved again, so the real look comes back with its data pack or mod. */
    private @Nullable String missing;
    /** Which of two equal diagonals a twisted plate folds along: a mirrored copy has its corners in another order, but must keep its fold. */
    private boolean second;
    private @Nullable Map<BlockPos, Fill> fills;

    public Plate(int id, Vector3d[] inner, double thick, BlockState look) {
        this.id = id;
        this.inner = new Vector3d[inner.length];
        for (int i = 0; i < inner.length; i++) {   // as fine as it is saved, so that it fills the same cells before and after
            this.inner[i] = new Vector3d(Math.rint(inner[i].x * FINE), Math.rint(inner[i].y * FINE), Math.rint(inner[i].z * FINE)).div(FINE);
        }
        this.thick = thick;
        this.look = look;
        this.outer = new Vector3d[inner.length];
        meet(List.of());
    }

    /** The flat faces as corner numbers: one, or two triangles along the shorter diagonal when the four corners do not lie in one plane. */
    public List<int[]> faces() {
        if (inner.length == 3) {
            return List.of(new int[] {0, 1, 2});
        }
        Vector3d n = new Vector3d(inner[1]).sub(inner[0]).cross(new Vector3d(inner[2]).sub(inner[0])).normalize();
        if (Math.abs(n.dot(new Vector3d(inner[3]).sub(inner[0]))) <= FLAT) {
            return List.of(new int[] {0, 1, 2, 3});
        }
        double longer = inner[0].distance(inner[2]) - inner[1].distance(inner[3]);
        return (Math.abs(longer) < 1e-6 ? !second : longer < 0) ? List.of(new int[] {0, 1, 2}, new int[] {0, 2, 3}) : List.of(new int[] {0, 1, 3}, new int[] {1, 2, 3});
    }

    public static Vector3d[] pick(Vector3d[] from, int[] face) {
        Vector3d[] out = new Vector3d[face.length];
        for (int i = 0; i < face.length; i++) {
            out[i] = from[face[i]];
        }
        return out;
    }

    public Vector3d normal(int[] face) {
        return PlateSolid.normal(pick(inner, face));
    }

    /** How sharply a twisted plate folds along its diagonal, in degrees. */
    public double fold() {
        List<int[]> faces = faces();
        return faces.size() < 2 ? 0 : Math.toDegrees(normal(faces.get(0)).angle(normal(faces.get(1))));
    }

    /**
     * Which rule its shape breaks, or nothing. Clicks, growth and saved worlds all ask this before anything else is worked out: what
     * passes is a convex piece of bounded size that fills at least one cell.
     */
    public @Nullable Plates.Refusal wrong() {
        int n = inner.length;
        double longest = 0, across = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            Vector3d a = inner[i], way = new Vector3d(inner[(i + 1) % n]).sub(a);
            double side = way.length(), far = 0;
            for (Vector3d p : inner) {
                far = Math.max(far, new Vector3d(p).sub(a).cross(way).length() / side);
                longest = Math.max(longest, p.distance(a) * Plates.LONGEST / Plates.DIAGONAL);
            }
            longest = Math.max(longest, side);
            across = Math.min(across, far);
        }
        if (!(longest <= Plates.LONGEST + 1e-6 && !(across > Plates.WIDEST + 1e-6))) {   // also if a corner is no number
            return Plates.Refusal.of("too_large", (int) Plates.LONGEST, (int) Plates.WIDEST);
        }
        if (!(area() >= 0.1)) {
            return Plates.Refusal.of("too_small");
        }
        Vector3d up = new Vector3d(inner[2]).sub(inner[0]).cross(new Vector3d(inner[n - 1]).sub(inner[1])).normalize();
        for (int i = 0; i < n; i++) {
            Vector3d to = new Vector3d(inner[(i + 1) % n]).sub(inner[i]), on = new Vector3d(inner[(i + 2) % n]).sub(inner[(i + 1) % n]);
            if (!(to.cross(on).dot(up) > 1e-3)) {
                return Plates.Refusal.of("crossed");
            }
        }
        if (fold() > Plates.SHARPEST) {
            return Plates.Refusal.of("too_twisted", Math.round(fold()));
        }
        return fills().isEmpty() ? Plates.Refusal.of("too_small") : null;
    }

    /**
     * Whether both would be in the same place. Along a common stretch of edge two flat pieces are a seam, however they lean, unless both go
     * the same way from it. With only a corner in common they may cut a little close to it, for the plates between them may still be to come;
     * nowhere else. `scripts/ship_parts/plates.py` has the same rule, and both answer the cases in `plate_rules.json`.
     */
    public boolean cuts(Plate other, double play) {
        Plate a = this, b = other;
        double near = JOIN * Math.max(thick, other.thick), wide = play;
        if (touches(other)) {
            a = alone();
            b = other.alone();
            a.meet(List.of(b));
            b.meet(List.of(a));
            wide = Math.max(play, 0.6 * Math.min(thick, other.thick));
        }
        for (int[] mine : a.faces()) {
            for (int[] theirs : b.faces()) {
                Vector3d[] p = pick(a.inner, mine), q = pick(b.inner, theirs), pUp = pick(a.outer, mine), qUp = pick(b.outer, theirs);
                Boolean seam = seam(p, q);
                if (seam == null ? new PlateSolid(p, pUp).cuts(new PlateSolid(q, qUp), wide) : !seam) {
                    return true;
                }
                List<Vector3d> shared = Arrays.stream(p).filter(c -> Arrays.stream(q).anyMatch(d -> same(c, d))).toList();
                if (seam == null && !shared.isEmpty()) {
                    PlateSolid x = beyond(p, pUp, shared, near), y = beyond(q, qUp, shared, near);
                    if (x != null && y != null && x.cuts(y, play)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** What is left of a flat piece when its tips at these corners are cut off, `near` from each, but never more than half of the way through. */
    private static @Nullable PlateSolid beyond(Vector3d[] in, Vector3d[] up, List<Vector3d> corners, double near) {
        for (Vector3d tip : corners) {
            int n = in.length, at = 0;
            while (at < n && !same(in[at], tip)) {
                at++;
            }
            if (at == n) {
                continue;   // gone with another tip
            }
            Vector3d into = new Vector3d(in[(at + n - 1) % n]).sub(tip).normalize().add(new Vector3d(in[(at + 1) % n]).sub(tip).normalize()).normalize();
            double[] far = Arrays.stream(in).mapToDouble(c -> new Vector3d(c).sub(tip).dot(into)).toArray();
            double off = Math.min(near, Arrays.stream(far).max().orElseThrow() / 2);
            List<Vector3d> inner = new ArrayList<>(), outer = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                if (far[i] > off) {
                    inner.add(in[i]);
                    outer.add(up[i]);
                }
                if (far[i] > off != far[j] > off) {
                    double t = (far[i] - off) / (far[i] - far[j]);
                    inner.add(new Vector3d(in[i]).lerp(in[j], t));
                    outer.add(new Vector3d(up[i]).lerp(up[j], t));
                }
            }
            if (inner.size() < 3) {
                return null;
            }
            in = inner.toArray(Vector3d[]::new);
            up = outer.toArray(Vector3d[]::new);
        }
        return new PlateSolid(in, up);
    }

    /** Nothing if two flat pieces have no stretch of edge in common; else whether they go different ways from it. */
    private static @Nullable Boolean seam(Vector3d[] p, Vector3d[] q) {
        Boolean seam = null;
        for (int i = 0; i < p.length; i++) {
            Vector3d a = p[i], way = new Vector3d(p[(i + 1) % p.length]).sub(a);
            double long1 = way.length();
            way.div(long1);
            for (int k = 0; k < q.length; k++) {
                Vector3d c = new Vector3d(q[k]).sub(a), d = new Vector3d(q[(k + 1) % q.length]).sub(a);
                double from = Math.min(c.dot(way), d.dot(way)), to = Math.max(c.dot(way), d.dot(way));
                if (new Vector3d(c).cross(way).length() < FLAT && new Vector3d(d).cross(way).length() < FLAT && Math.min(to, long1) - Math.max(from, 0) > 0.1) {
                    if (inward(p, i).dot(inward(q, k)) > -SHARP) {
                        return false;
                    }
                    seam = true;
                }
            }
        }
        return seam;
    }

    /** The way from an edge into a flat piece. */
    private static Vector3d inward(Vector3d[] at, int edge) {
        return PlateSolid.normal(at).cross(new Vector3d(at[(edge + 1) % at.length]).sub(at[edge])).normalize();
    }

    /** What is seen, clicked and hit: one piece for each flat face. */
    public List<PlateSolid> solids() {
        return solids(outer);
    }

    private List<PlateSolid> solids(Vector3d[] top) {
        return faces().stream().map(face -> new PlateSolid(pick(inner, face), pick(top, face))).toList();
    }

    /**
     * What it fills of each space, in 4 by 4 by 4 cells. Follows from its inner corners and its thickness alone, not from how it meets its
     * neighbours: so nothing of it has to be saved, and nothing changes when a neighbour comes or goes.
     */
    public Map<BlockPos, Fill> fills() {
        if (fills == null) {
            Map<BlockPos, Long> cells = new TreeMap<>();
            for (PlateSolid solid : solids(alone().outer)) {
                AABB around = solid.around();
                for (BlockPos at : BlockPos.betweenClosed(BlockPos.containing(around.getMinPosition()), BlockPos.containing(around.getMaxPosition()))) {
                    long mask = 0;
                    for (int i = 0; i < 64; i++) {
                        if (solid.holds(at.getX() + (i % 4 + 0.5) / 4, at.getY() + (i / 4 % 4 + 0.5) / 4, at.getZ() + (i / 16 + 0.5) / 4, 0.02)) {
                            mask |= 1L << i;
                        }
                    }
                    if (mask != 0) {
                        cells.merge(at.immutable(), mask, (a, b) -> a | b);
                    }
                }
            }
            fills = new TreeMap<>();
            cells.forEach((at, mask) -> fills.put(at, Fill.of(mask)));
        }
        return fills;
    }

    public AABB around() {
        return solids().stream().map(PlateSolid::around).reduce(AABB::minmax).orElseThrow();
    }

    public double area() {
        double area = 0;
        for (int[] face : faces()) {
            for (int i = 2; i < face.length; i++) {
                area += new Vector3d(inner[face[i - 1]]).sub(inner[face[0]]).cross(new Vector3d(inner[face[i]]).sub(inner[face[0]])).length() / 2;
            }
        }
        return area;
    }

    /**
     * Sets the outer corners. Each lies `thick` above every face around it, its own and those that hang on them from edge to edge, so all
     * plates that meet in a corner find the same place for it, also a small one between two others that has no edge with the third.
     */
    public void meet(List<Plate> others) {
        if (!Arrays.stream(inner).allMatch(Vector3d::isFinite)) {   // what a damaged message may hold; the rules refuse it
            System.arraycopy(inner, 0, outer, 0, inner.length);
            return;
        }
        for (int i = 0; i < inner.length; i++) {
            List<Vector3d> above = around(i, others);
            Matrix3d sum = new Matrix3d().zero();   // the shortest way that rises by `thick` over all of them
            Vector3d right = new Vector3d();
            for (Vector3d n : above) {
                sum.add(new Matrix3d(n.x * n.x, n.x * n.y, n.x * n.z, n.y * n.x, n.y * n.y, n.y * n.z, n.z * n.x, n.z * n.y, n.z * n.z));
                right.add(n);
            }
            sum.m00 += 1e-7;
            sum.m11 += 1e-7;
            sum.m22 += 1e-7;
            Vector3d rise = sum.invert().transform(right).mul(thick);
            outer[i] = new Vector3d(inner[i]).add(rise.length() > 3 * thick ? rise.normalize().mul(3 * thick) : rise);
        }
    }

    /** The ways up of the faces around a corner, from one shared edge to the next. */
    private List<Vector3d> around(int corner, List<Plate> others) {
        record Face(Vector3d up, Vector3d before, Vector3d after) {}   // and the corners beside this one
        List<Face> known = new ArrayList<>(), left = new ArrayList<>();
        for (int o = -1; o < others.size(); o++) {
            Plate plate = o < 0 ? this : others.get(o);
            for (int[] face : plate.faces()) {
                for (int k = 0; k < face.length; k++) {
                    if (same(plate.inner[face[k]], inner[corner])) {
                        (o < 0 ? known : left).add(new Face(plate.normal(face), plate.inner[face[(k + face.length - 1) % face.length]], plate.inner[face[(k + 1) % face.length]]));
                    }
                }
            }
        }
        Vector3d own = known.getFirst().up;
        for (int i = 0; i < known.size(); i++) {
            Face from = known.get(i);
            for (Face to : List.copyOf(left)) {
                boolean edge = same(from.before, to.after) || same(from.after, to.before) || same(from.before, to.before) || same(from.after, to.after);
                if (edge && to.up.dot(from.up) > SHARP && to.up.dot(own) > SHARP) {
                    known.add(to);
                    left.remove(to);
                }
            }
        }
        return known.stream().map(Face::up).toList();
    }

    /** Whether it has this edge too. */
    public boolean shares(Vector3d a, Vector3d b) {
        for (int i = 0; i < inner.length; i++) {
            Vector3d p = inner[i], q = inner[(i + 1) % inner.length];
            if (same(a, p) && same(b, q) || same(a, q) && same(b, p)) {
                return true;
            }
        }
        return false;
    }

    /** How many plates it takes: by its area and thickness. */
    public int items() {
        return Math.max(1, (int) Math.ceil(area() * thick / STEPS[NORMAL] - 1e-6));
    }

    private Plate like(Vector3d[] corners, double thick) {
        Plate out = new Plate(id, corners, thick, look);
        out.spaces = spaces;
        out.missing = missing;
        out.second = second;
        out.meet(List.of());   // again, now that its fold is known
        return out;
    }

    /** The same one as if it stood alone. */
    Plate alone() {
        return like(inner, thick);
    }

    /** The same one, thicker outward. */
    public Plate thicker(int step) {
        return like(inner, STEPS[step]);
    }

    /** Whether they share a corner. */
    public boolean touches(Plate other) {
        for (Vector3d p : inner) {
            for (Vector3d q : other.inner) {
                if (same(p, q)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The step of its thickness. */
    public int step() {
        int step = 0;
        while (step + 1 < STEPS.length && thick > STEPS[step] + 1e-3) {
            step++;
        }
        return step;
    }

    static boolean same(Vector3d a, Vector3d b) {
        return a.distanceSquared(b) < 1e-6;
    }

    public Plate moved(BlockPos from, BlockPos to) {
        Vector3d by = new Vector3d(from.getX() - to.getX(), from.getY() - to.getY(), from.getZ() - to.getZ());
        Vector3d[] corners = new Vector3d[inner.length];
        for (int i = 0; i < corners.length; i++) {
            corners[i] = new Vector3d(inner[i]).add(by);
        }
        Plate out = like(corners, thick);
        for (int i = 0; i < corners.length; i++) {
            out.outer[i] = new Vector3d(outer[i]).add(by);
        }
        return out;
    }

    /** The same one after its ship turned or was mirrored about the middle of the space that keeps it. */
    Plate turned(Lie before, Lie now) {
        if (before.equals(now)) {
            return this;
        }
        int n = inner.length;
        boolean flipped = before.mirrored() != now.mirrored();
        Vector3d[] in = new Vector3d[n], up = new Vector3d[n];
        for (int i = 0; i < n; i++) {   // seen from outside the corners go round the other way in a mirror; both ends stay ends
            int k = !flipped ? i : i < 2 ? 1 - i : n == 3 ? 2 : 5 - i;
            in[i] = now.from(before, new Vector3d(inner[k]).sub(0.5, 0.5, 0.5)).add(0.5, 0.5, 0.5);
            up[i] = now.from(before, new Vector3d(outer[k]).sub(0.5, 0.5, 0.5)).add(0.5, 0.5, 0.5);
        }
        Plate out = new Plate(id, in, thick, look);
        out.spaces = spaces;
        out.missing = missing;
        out.second = second != flipped;
        System.arraycopy(up, 0, out.outer, 0, n);
        return out;
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        int[] at = new int[6 * inner.length];
        for (int i = 0; i < inner.length; i++) {
            for (int k = 0; k < 3; k++) {
                at[3 * i + k] = (int) Math.rint(inner[i].get(k) * FINE);
                at[3 * (inner.length + i) + k] = (int) Math.rint(outer[i].get(k) * FINE);
            }
        }
        tag.putInt("id", id);
        tag.putInt("spaces", spaces);
        if (second) {
            tag.putBoolean("second", true);
        }
        tag.putIntArray("at", at);
        tag.putFloat("thick", (float) thick);
        tag.putString("look", missing != null ? missing : BlockStateParser.serialize(look));
        return tag;
    }

    /** Reads one back, or nothing if what was saved is no plate that a player could have built. */
    static @Nullable Plate load(CompoundTag tag) {
        int[] at = tag.getIntArray("at");
        double thick = tag.getFloat("thick");
        if (at.length != 18 && at.length != 24 || Arrays.stream(STEPS).noneMatch(s -> Math.abs(s - thick) < 1e-3) || Arrays.stream(at).anyMatch(n -> Math.abs((long) n) > FINE * 64)) {
            return null;
        }
        Vector3d[] inner = new Vector3d[at.length / 6];
        for (int i = 0; i < inner.length; i++) {
            inner[i] = new Vector3d(at[3 * i], at[3 * i + 1], at[3 * i + 2]).div(FINE);
        }
        BlockState look;
        String missing = null;
        try {
            look = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), tag.getString("look"), false).blockState();
        } catch (CommandSyntaxException e) {
            look = BuildingBlocks.RIVETED_IRON.get().defaultBlockState();
            missing = tag.getString("look");
        }
        Plate out = new Plate(tag.getInt("id"), inner, thick, look);
        out.second = tag.getBoolean("second");
        if (out.wrong() != null) {
            return null;
        }
        out.missing = missing;
        out.spaces = Math.clamp(tag.getInt("spaces"), 1, out.fills().size());
        for (int i = 0; i < inner.length; i++) {
            int k = 3 * (inner.length + i);
            out.outer[i] = new Vector3d(at[k], at[k + 1], at[k + 2]).div(FINE);
            Vector3d rise = new Vector3d(out.outer[i]).sub(inner[i]);
            if (rise.length() > 3 * thick + 0.01 || out.faces().stream().noneMatch(face -> out.normal(face).dot(rise) > 0)) {
                return null;
            }
        }
        return out;
    }
}
