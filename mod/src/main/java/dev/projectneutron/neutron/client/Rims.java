package dev.projectneutron.neutron.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.core.Direction;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

/**
 * Where the flat sides of a block have a rim: the rule behind {@link RimModel}, for any shape made of flat sides.
 *
 * <p>A side is looked at pixel by pixel, 32 to a block, with a few more round it. On each of them its surface goes on if some side of the block
 * or of a neighbour with the same rim lies there in the same plane, and none of their metal lies on top. A rim lies on every pixel of the side
 * from which it is less than two pixels to one where the surface does not go on. Nothing but the outlines of the shapes is asked.
 *
 * <p>The rim is drawn with stamps from a sheet, so that it can lie on the same corners as the side itself. `plate_rims.py` draws them and lists
 * in `rim_stamps.json` for which places without surface each one stands.
 */
final class Rims {
    /** Pixels of a side, those that count round it, and both together. A row of them fits into a long. */
    static final int SIZE = 32, DEEP = 2, GRID = SIZE + 2 * DEEP;
    /** Places around a block, itself in the middle. */
    static final int AROUND = 27, SELF = 13;
    private static final long ALL = (1L << GRID) - 1, OWN = (1L << SIZE) - 1 << DEEP;
    private static final float ABOVE = 0.01f, FLAT = 1e-3f, TINY = 1e-4f;

    /** One flat side by its corners, counterclockwise from outside, each once. */
    record Side(Direction face, List<Vector3f> corners, Vector3f normal) {
        static Side of(Direction face, List<Vector3f> given) {
            List<Vector3f> corners = new ArrayList<>();
            for (Vector3f corner : given) {   // a triangle comes as a quad with one corner twice
                if (corners.stream().noneMatch(c -> c.distance(corner) < FLAT)) {
                    corners.add(corner);
                }
            }
            Vector3f normal = new Vector3f();
            for (int i = 0; i < corners.size(); i++) {
                normal.add(new Vector3f(corners.get(i)).cross(corners.get((i + 1) % corners.size())));
            }
            return new Side(face, List.copyOf(corners), normal.normalize());
        }
    }

    /** The pixels of a side's plane: where the first one lies, and the ways to the next one across and down. */
    private record Pixels(Vector3f first, Vector3f right, Vector3f down) {
        static Pixels of(Side side) {
            Vector3f out = side.face().step(), right = PictureModel.right(side.face()).step(), down = PictureModel.down(side.face()).step();
            float lean = out.dot(side.normal());
            // Across and down as on a full block, and then out or in to the plane of the side.
            Vector3f across = new Vector3f(out).mul(-right.dot(side.normal()) / lean).add(right), along = new Vector3f(out).mul(-down.dot(side.normal()) / lean).add(down);
            Vector3f middle = new Vector3f(0.5f, 0.5f, 0.5f);
            middle.add(out.mul(new Vector3f(side.corners().getFirst()).sub(middle).dot(side.normal()) / lean));
            float start = (0.5f - DEEP) / SIZE - 0.5f;
            return new Pixels(middle.add(new Vector3f(across).mul(start)).add(new Vector3f(along).mul(start)), across.div(SIZE), along.div(SIZE));
        }
    }

    /** A stamp: the pixels without surface that it stands for, and those that it fills. */
    private record Stamp(long[] gone, long[] ink) {}

    private static final Stamp[] STAMPS = stamps();

    /** Rows of pixels by what they hold. */
    private record Rows(long[] of) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Rows rows && Arrays.equals(of, rows.of);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(of);
        }
    }

    /** Pairs of shapes are many, but what they show of each other is mostly the same: each picture is kept once. */
    private static final Map<Rows, long[]> KEPT = new ConcurrentHashMap<>();

    private final List<Side> sides;
    private final List<Pixels> pixels;
    private final long[][] own;     // by side: its pixels
    private final Map<Rims, AtomicReferenceArray<long[][]>> known = new ConcurrentHashMap<>();   // by neighbour and place, see `beside`

    Rims(List<Side> sides) {
        this.sides = List.copyOf(sides);
        pixels = this.sides.stream().map(Pixels::of).toList();
        own = new long[sides.size()][];
        for (int s = 0; s < own.length; s++) {
            Side side = sides.get(s);
            own[s] = within(side, pixels.get(s), new Vector3f(), new Vector3f(), true);
            for (int y = 0; y < GRID; y++) {
                own[s][y] &= y < DEEP || y >= DEEP + SIZE ? 0 : OWN;
            }
        }
    }

    static int kept() {
        return KEPT.size();
    }

    List<Side> sides() {
        return sides;
    }

    /** Across and down a side, from 0 to 1, as any full block shows a texture there. */
    static float[] flat(Direction face, Vector3f at) {
        Vector3f p = new Vector3f(at).sub(0.5f, 0.5f, 0.5f);
        return new float[] {0.5f + p.dot(PictureModel.right(face).step()), 0.5f + p.dot(PictureModel.down(face).step())};
    }

    /**
     * The pixels whose lines meet a side within its corners.
     *
     * @param at the pixels from which the lines start, moved by `shift`
     * @param way how the lines run; of no length if the pixels lie in the plane of the side already
     * @param edge whether those that lie on its outline count
     */
    private static long[] within(Side side, Pixels at, Vector3f shift, Vector3f way, boolean edge) {
        long[] rows = new long[GRID];
        Arrays.fill(rows, ALL);
        float turn = side.normal().dot(way);
        Vector3f start = new Vector3f(at.first()).add(shift);
        for (int i = 0; i < side.corners().size(); i++) {
            Vector3f from = side.corners().get(i), in = new Vector3f(side.normal()).cross(new Vector3f(side.corners().get((i + 1) % side.corners().size())).sub(from).normalize());
            if (turn != 0) {   // seen along the lines, the side casts its edges onto the pixels
                in.sub(new Vector3f(side.normal()).mul(in.dot(way) / turn));
            }
            float base = new Vector3f(start).sub(from).dot(in) + (edge ? TINY : -TINY), across = at.right().dot(in), down = at.down().dot(in);
            for (int y = 0; y < GRID; y++) {   // across a row, a straight edge leaves all pixels on one side of one of them
                float left = base + y * down;
                if (Math.abs(across) < 1e-7f) {
                    rows[y] &= left > 0 ? ALL : 0;
                } else {
                    float turnsAt = -left / across;
                    int x = Math.clamp((int) Math.floor(turnsAt) + 1, 0, GRID);   // the first one past it
                    long past = ALL & -1L << x;
                    rows[y] &= across > 0 ? past : ~past & ALL;
                }
            }
        }
        return rows;
    }

    /** For each side, one after the other: the pixels on which a shape in that place goes on with its surface, and those that it lies on; null for none. */
    private long[][] beside(Rims other, int place) {
        AtomicReferenceArray<long[][]> places = known.computeIfAbsent(other, o -> new AtomicReferenceArray<>(AROUND));
        long[][] found = places.get(place);
        if (found != null) {
            return found;
        }
        found = new long[2 * sides.size()][GRID];
        Vector3f shift = new Vector3f(1 - place % 3, 1 - place / 9, 1 - place / 3 % 3);
        for (int s = 0; s < sides.size(); s++) {
            Vector3f normal = sides.get(s).normal(), above = new Vector3f(normal).mul(ABOVE).add(shift);
            Pixels at = pixels.get(s);
            float[] nearest = new float[GRID * GRID];
            Arrays.fill(nearest, Float.MAX_VALUE);
            long[] inside = new long[GRID];     // of the metal: the first side that a line from there meets is seen from behind. Models leave out sides that lie buried
            for (Side side : other.sides) {
                float turn = side.normal().dot(normal);
                if (Math.abs(turn) > 1 - TINY && Math.abs(new Vector3f(at.first()).add(shift).sub(side.corners().getFirst()).dot(side.normal())) < TINY) {
                    or(found[2 * s + (turn > 0 ? 0 : 1)], within(side, at, shift, new Vector3f(), turn > 0));
                }
                if (Math.abs(turn) > TINY) {
                    long[] met = within(side, at, above, normal, false);
                    float far = new Vector3f(side.corners().getFirst()).sub(at.first()).sub(above).dot(side.normal()) / turn, across = -at.right().dot(side.normal()) / turn, down = -at.down().dot(side.normal()) / turn;
                    for (int y = 0; y < GRID; y++) {
                        for (long rest = met[y]; rest != 0; rest &= rest - 1) {
                            int x = Long.numberOfTrailingZeros(rest);
                            float way = far + x * across + y * down;
                            if (way >= 0 && way < nearest[y * GRID + x]) {
                                nearest[y * GRID + x] = way;
                                inside[y] = turn > 0 ? inside[y] | 1L << x : inside[y] & ~(1L << x);
                            }
                        }
                    }
                }
            }
            or(found[2 * s + 1], inside);
        }
        for (int i = 0; i < found.length; i++) {   // most shapes do not even touch most sides
            found[i] = Arrays.stream(found[i]).allMatch(row -> row == 0) ? null : KEPT.computeIfAbsent(new Rows(found[i]), Rows::of);
        }
        places.set(place, found);
        return found;
    }

    private static void or(long[] to, @Nullable long[] from) {
        for (int y = 0; from != null && y < GRID; y++) {
            to[y] |= from[y];
        }
    }

    /** All pixels from which it is less than two pixels to one of these. */
    private static long[] near(long[] of) {
        long[] out = new long[GRID];
        for (int y = 0; y < GRID; y++) {
            for (int down = -DEEP; down <= DEEP; down++) {
                long row = y + down < 0 || y + down >= GRID ? 0 : of[y + down];
                out[y] |= row | row << 1 | row >>> 1 | (Math.abs(down) == DEEP ? 0 : row << 2 | row >>> 2);
            }
            out[y] &= ALL;
        }
        return out;
    }

    /** The pixels of each side on which its surface goes on, those around it too; `around` holds what has the same rim in each of the 27 places, x fastest, then z, then y. */
    private long[][] surface(Rims[] around) {
        long[][] on = new long[sides.size()][GRID], over = new long[sides.size()][GRID];
        for (int place = 0; place < AROUND; place++) {
            Rims other = place == SELF ? this : around[place];
            if (other != null) {
                long[][] sets = beside(other, place);
                for (int s = 0; s < on.length; s++) {
                    or(on[s], sets[2 * s]);
                    or(over[s], sets[2 * s + 1]);
                }
            }
        }
        for (int s = 0; s < on.length; s++) {
            for (int y = 0; y < GRID; y++) {
                on[s][y] &= ~over[s][y];
            }
        }
        return on;
    }

    /** The stamps to lay on each side, by side. */
    int[][] stamps(Rims[] around) {
        long[][] surface = surface(around);
        int[][] out = new int[sides.size()][];
        for (int s = 0; s < out.length; s++) {
            long[] want = near(gone(surface[s]));
            for (int y = 0; y < GRID; y++) {
                want[y] &= surface[s][y] & own[s][y];
            }
            out[s] = lay(surface[s], want);
        }
        return out;
    }

    private static long[] gone(long[] surface) {
        return Arrays.stream(surface).map(row -> ~row & ALL).toArray();
    }

    /** Stamps that fill these pixels: only such as stand for places where there is no surface, and first the one that fills most. */
    private static int[] lay(long[] surface, long[] want) {
        int[] laid = {};
        int left = count(want, want);
        List<Integer> fits = null;
        while (left > 0) {
            if (fits == null) {
                fits = new ArrayList<>();
                for (int n = 0; n < STAMPS.length; n++) {
                    if (count(STAMPS[n].gone(), surface) == 0) {
                        fits.add(n);
                    }
                }
            }
            int best = -1, most = 0;
            for (int n : fits) {
                int fills = count(STAMPS[n].ink(), want);
                if (fills > most) {
                    best = n;
                    most = fills;
                }
            }
            if (best < 0) {
                break;   // no shape of ours comes here, see `RimsTest`: a finer one needs stamps of its own
            }
            for (int y = 0; y < GRID; y++) {
                want[y] &= ~STAMPS[best].ink()[y];
            }
            left -= most;
            laid = Arrays.copyOf(laid, laid.length + 1);
            laid[laid.length - 1] = best;
        }
        return laid;
    }

    private static int count(long[] a, long[] b) {
        int n = 0;
        for (int y = 0; y < GRID; y++) {
            n += Long.bitCount(a[y] & b[y]);
        }
        return n;
    }

    /** The pixels that a stamp fills, a row to a long, the first one lowest and two before it. */
    static long[] ink(int stamp) {
        return STAMPS[stamp].ink().clone();
    }

    private static Stamp[] stamps() {
        JsonArray list;
        try (InputStream in = Objects.requireNonNull(Rims.class.getResourceAsStream("/assets/neutron/rim_stamps.json"))) {
            list = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("stamps");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Stamp[] out = new Stamp[list.size()];
        for (int n = 0; n < out.length; n++) {
            long parts = 0;
            for (JsonElement part : list.get(n).getAsJsonArray()) {
                parts |= 1L << part.getAsInt();
            }
            long[] gone = new long[GRID];
            for (int y = 0; y < GRID; y++) {
                for (int x = 0; x < GRID; x++) {
                    gone[y] |= (touches(x, y) & ~parts) == 0 ? 1L << x : 0;
                }
            }
            long[] ink = near(gone);
            for (int y = 0; y < GRID; y++) {
                ink[y] &= y < DEEP || y >= DEEP + SIZE ? 0 : OWN & ~gone[y];
            }
            out[n] = new Stamp(gone, ink);
        }
        return out;
    }

    /** The triangles that a pixel lies in, as bits, numbered as `plate_rims.part` does: each quarter has one at its upper, right, lower and left edge. */
    private static long touches(int x, int y) {
        int half = SIZE / 2, u = Math.floorDiv(x - DEEP, half), v = Math.floorDiv(y - DEEP, half);
        int a = 2 * Math.floorMod(x - DEEP, half) + 1 - half, b = 2 * Math.floorMod(y - DEEP, half) + 1 - half;   // from the middle of the quarter
        long edges = (-b >= Math.abs(a) ? 1 : 0) | (a >= Math.abs(b) ? 2 : 0) | (b >= Math.abs(a) ? 4 : 0) | (-a >= Math.abs(b) ? 8 : 0);
        return edges << 4 * (4 * (v + 1) + u + 1);
    }
}
