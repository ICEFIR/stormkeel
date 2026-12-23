package dev.projectneutron.neutron.client;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Direction;
import org.joml.Vector3f;

/**
 * Where the flat sides of a block end, and where they run on into blocks around it: the rule behind {@link RimModel}, for any shape made of
 * flat sides. An edge stays open if a side of a neighbour of the same kind goes on in the same plane, and nothing of that kind stands before it.
 */
final class Rims {
    /** Sides of a tile, as one looks at it from outside. */
    static final int UP = 0, RIGHT = 1, DOWN = 2, LEFT = 3;
    /** First tile of each kind in the sheet of 16 by 16; `faction_blocks.rim_sheet` draws them in the same order. */
    static final int CORNERS = 36, WHOLE = 72, SLANTS = 87, HALVES = 168;
    /** Places around a block, itself in the middle. */
    static final int AROUND = 27, SELF = 13;
    private static final float NEAR = 0.02f, FLAT = 1e-3f;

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

        /** 1 if this side goes on under the point in the same plane, -1 if it lies against it from the front, else 0. */
        int at(Vector3f point, Vector3f facing) {
            float turn = normal.dot(facing);
            if (Math.abs(turn) < 1 - FLAT || Math.abs(new Vector3f(point).sub(corners.getFirst()).dot(normal)) > FLAT) {
                return 0;
            }
            return !around(point) ? 0 : turn > 0 ? 1 : -1;
        }

        /** Whether a point of its plane lies within its corners. */
        private boolean around(Vector3f point) {
            for (int i = 0; i < corners.size(); i++) {
                Vector3f from = corners.get(i), along = new Vector3f(corners.get((i + 1) % corners.size())).sub(from);
                if (along.cross(new Vector3f(point).sub(from)).dot(normal) < 0) {
                    return false;
                }
            }
            return true;
        }
    }

    /** A line or a dot of the rim: its tile, and the point that has to be covered for it to go. */
    private record Mark(int side, int tile, int edge, Vector3f beyond) {}

    /** A dot in an inner corner, which counts only between two open ends. */
    private record Dot(Mark mark, int before, int after) {}

    private final List<Side> sides;
    private final List<Mark> marks = new ArrayList<>();
    private final List<Dot> dots = new ArrayList<>();
    private final Map<Rims, BitSet[]> known = new ConcurrentHashMap<>();   // by neighbour and place: what it goes on with, then what it stands before

    Rims(List<Side> sides) {
        this.sides = List.copyOf(sides);
        for (int s = 0; s < this.sides.size(); s++) {
            outline(s);
        }
    }

    List<Side> sides() {
        return sides;
    }

    /** Across and down a side, from 0 to 1, as any full block shows a texture there. */
    static float[] flat(Direction face, Vector3f at) {
        Vector3f p = new Vector3f(at).sub(0.5f, 0.5f, 0.5f);
        return new float[] {0.5f + p.dot(PictureModel.right(face).step()), 0.5f + p.dot(PictureModel.down(face).step())};
    }

    /** In halves of a block, or -1 between them. */
    private static int half(float at) {
        int half = Math.round(2 * at);
        return half >= 0 && half <= 2 && Math.abs(2 * at - half) < 2 * FLAT ? half : -1;
    }

    private void outline(int s) {
        Side side = sides.get(s);
        int n = side.corners().size();
        int[] first = new int[n], last = new int[n];   // the marks at both ends of each edge
        Vector3f[] out = new Vector3f[n];
        for (int i = 0; i < n; i++) {
            Vector3f a = side.corners().get(i), b = side.corners().get((i + 1) % n);
            out[i] = new Vector3f(b).sub(a).cross(side.normal()).normalize(NEAR);
            first[i] = last[i] = -1;
            float[] from = flat(side.face(), a), to = flat(side.face(), b);
            int u0 = half(from[0]), v0 = half(from[1]), u1 = half(to[0]), v1 = half(to[1]);
            if (u0 < 0 || v0 < 0 || u1 < 0 || v1 < 0) {
                continue;
            }
            if (u0 != u1 && v0 != v1) {
                marks.add(new Mark(s, SLANTS + 9 * (u0 + 3 * v0) + u1 + 3 * v1, -1, new Vector3f(a).lerp(b, 0.5f).add(out[i])));
                continue;
            }
            int halves = Math.abs(u1 - u0) + Math.abs(v1 - v0), edge = u1 < u0 ? UP : u1 > u0 ? DOWN : v1 < v0 ? RIGHT : LEFT;
            for (int k = 0; k < halves; k++) {
                int u = Math.min(u0 + k * Integer.signum(u1 - u0), u0 + (k + 1) * Integer.signum(u1 - u0)), v = Math.min(v0 + k * Integer.signum(v1 - v0), v0 + (k + 1) * Integer.signum(v1 - v0));
                last[i] = marks.size();
                first[i] = k == 0 ? last[i] : first[i];
                marks.add(new Mark(s, 9 * edge + u + 3 * v, edge, new Vector3f(a).lerp(b, (k + 0.5f) / halves).add(out[i])));
            }
        }
        for (int i = 0; i < n; i++) {
            int before = last[(i + n - 1) % n], after = first[i];
            if (before < 0 || after < 0) {
                continue;
            }
            Vector3f corner = side.corners().get(i);
            float[] at = flat(side.face(), corner);
            boolean up = marks.get(before).edge() == UP || marks.get(after).edge() == UP, left = marks.get(before).edge() == LEFT || marks.get(after).edge() == LEFT;
            int quarter = up ? left ? 0 : 1 : left ? 3 : 2;
            Vector3f beyond = new Vector3f(corner).add(out[(i + n - 1) % n]).add(out[i]);
            dots.add(new Dot(new Mark(s, CORNERS + 9 * quarter + half(at[0]) + 3 * half(at[1]), -1, beyond), before, after));
        }
    }

    /**
     * Whether the metal of this shape fills a point: then the first side that a line from there meets is seen from behind. Models leave out sides
     * that lie buried in them, as stairs do under their high half, so a side against the point is not enough to look for.
     */
    private boolean fills(Vector3f point, Vector3f way) {
        float nearest = Float.MAX_VALUE;
        boolean leaves = false;
        for (Side side : sides) {
            float turn = side.normal().dot(way), far = new Vector3f(side.corners().getFirst()).sub(point).dot(side.normal()) / turn;
            if (Math.abs(turn) > FLAT && far >= 0 && far < nearest && side.around(new Vector3f(way).mul(far).add(point))) {
                nearest = far;
                leaves = turn > 0;
            }
        }
        return leaves;
    }

    private BitSet[] beside(Rims other) {
        return known.computeIfAbsent(other, o -> {
            BitSet[] out = new BitSet[2 * AROUND];
            for (int place = 0; place < AROUND; place++) {
                BitSet on = new BitSet(), before = new BitSet();
                Vector3f shift = new Vector3f(place % 3 - 1, place / 9 - 1, place / 3 % 3 - 1);
                for (int m = 0; m < marks.size() + dots.size(); m++) {
                    Mark mark = m < marks.size() ? marks.get(m) : dots.get(m - marks.size()).mark();
                    Vector3f point = new Vector3f(mark.beyond()).sub(shift), facing = sides.get(mark.side()).normal();
                    for (Side side : o.sides) {
                        int at = side.at(point, facing);
                        if (at != 0) {
                            (at > 0 ? on : before).set(m);
                        }
                    }
                    if (o.fills(new Vector3f(facing).mul(NEAR).add(point), facing)) {
                        before.set(m);
                    }
                }
                out[place] = on;
                out[AROUND + place] = before;
            }
            return out;
        });
    }

    /** The tiles to lay on each side, by side; `around` holds what is of the same kind in each of the 27 places, x fastest, then z, then y. */
    int[][] tiles(Rims[] around) {
        BitSet on = new BitSet(), before = new BitSet();
        for (int place = 0; place < AROUND; place++) {
            Rims other = place == SELF ? this : around[place];
            if (other != null) {
                BitSet[] sets = beside(other);
                on.or(sets[place]);
                before.or(sets[AROUND + place]);
            }
        }
        on.andNot(before);
        List<List<Integer>> out = new ArrayList<>();
        sides.forEach(side -> out.add(new ArrayList<>()));
        int[][] ended = new int[sides.size()][4], length = new int[sides.size()][4];   // in halves of a block, by edge
        for (int m = 0; m < marks.size(); m++) {
            Mark mark = marks.get(m);
            if (mark.edge() >= 0) {
                length[mark.side()][mark.edge()]++;
            }
            if (!on.get(m)) {
                out.get(mark.side()).add(mark.tile());
                if (mark.edge() >= 0) {
                    ended[mark.side()][mark.edge()]++;
                }
            }
        }
        for (int s = 0; s < sides.size(); s++) {   // a full or half side whose edges end as a whole takes one tile for all of them
            int first = board(sides.get(s)), mask = 0;
            for (int edge = 0; first >= 0 && edge < 4; edge++) {
                if (ended[s][edge] == length[s][edge]) {
                    mask |= 1 << edge;
                } else if (ended[s][edge] != 0) {
                    first = -1;
                }
            }
            if (first >= 0 && mask != 0) {
                out.set(s, new ArrayList<>(List.of(first + mask - 1)));
            }
        }
        for (int d = 0; d < dots.size(); d++) {
            Dot dot = dots.get(d);
            if (on.get(dot.before()) && on.get(dot.after()) && !on.get(marks.size() + d)) {
                out.get(dot.mark().side()).add(dot.mark().tile());
            }
        }
        return out.stream().map(list -> list.stream().mapToInt(Integer::intValue).toArray()).toArray(int[][]::new);
    }

    /** The first of the 15 tiles for a full side, or for its upper, right, lower or left half; -1 for any other. */
    private static int board(Side side) {
        int u0 = 2, v0 = 2, u1 = 0, v1 = 0;
        for (Vector3f corner : side.corners()) {
            float[] at = flat(side.face(), corner);
            int u = half(at[0]), v = half(at[1]);
            if (u < 0 || v < 0) {
                return -1;
            }
            u0 = Math.min(u0, u);
            v0 = Math.min(v0, v);
            u1 = Math.max(u1, u);
            v1 = Math.max(v1, v);
        }
        if (side.corners().size() != 4 || (u1 - u0) * (v1 - v0) < 2) {
            return -1;
        }
        return (u1 - u0) * (v1 - v0) == 4 ? WHOLE : HALVES + 15 * (v1 == 1 ? 0 : u0 == 1 ? 1 : v0 == 1 ? 2 : 3);
    }
}
