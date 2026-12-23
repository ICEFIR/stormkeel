package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/**
 * Random pairs of plates with one, two or three common corners, many of them flat or nearly flat on each other. What they have in common is
 * measured slowly with points thrown into both, by code that knows nothing of the rule, and the rule has to agree.
 */
class PlatePairsAtRandomTest {
    private static final int POINTS = 1000;

    /** Four points of a solid body, and which part of all the body they span. */
    private record Tent(Vector3d a, Vector3d b, Vector3d c, Vector3d d) {
        double size() {
            return Math.abs(six(a, b, c, d));
        }

        static double six(Vector3d a, Vector3d b, Vector3d c, Vector3d d) {
            return new Vector3d(b).sub(a).cross(new Vector3d(c).sub(a)).dot(new Vector3d(d).sub(a));
        }

        boolean holds(Vector3d p) {
            double all = six(a, b, c, d);
            return Math.abs(all) > 1e-9 && six(p, b, c, d) / all >= -1e-9 && six(a, p, c, d) / all >= -1e-9 && six(a, b, p, d) / all >= -1e-9 && six(a, b, c, p) / all >= -1e-9;
        }

        Vector3d any(Random random) {
            double[] cut = {0, random.nextDouble(), random.nextDouble(), random.nextDouble(), 1};
            Arrays.sort(cut);
            return new Vector3d(a).mul(cut[1]).add(new Vector3d(b).mul(cut[2] - cut[1])).add(new Vector3d(c).mul(cut[3] - cut[2])).add(new Vector3d(d).mul(1 - cut[3]));
        }
    }

    /** A flat piece of a plate as it stands beside the other one. */
    private record Piece(Vector3d[] in, List<Tent> tents) {
        static List<Piece> of(Plate plate) {
            return plate.faces().stream().map(face -> {
                Vector3d[] in = Plate.pick(plate.inner, face), out = Plate.pick(plate.outer, face);
                List<Tent> tents = new ArrayList<>();
                for (int i = 2; i < in.length; i++) {
                    tents.add(new Tent(in[0], in[i - 1], in[i], out[0]));
                    tents.add(new Tent(in[i - 1], in[i], out[0], out[i - 1]));
                    tents.add(new Tent(in[i], out[0], out[i - 1], out[i]));
                }
                return new Piece(in, tents);
            }).toList();
        }

        boolean holds(Vector3d p) {
            return tents.stream().anyMatch(t -> t.holds(p));
        }

        /** Also a little around it. */
        boolean deep(Vector3d p) {
            return IntStream.range(0, 27).allMatch(i -> holds(new Vector3d(i % 3 - 1, i / 3 % 3 - 1, i / 9 - 1).mul(0.06).add(p)));
        }

        Vector3d any(Random random) {
            double at = random.nextDouble() * tents.stream().mapToDouble(Tent::size).sum();
            for (Tent t : tents) {
                at -= t.size();
                if (at <= 0) {
                    return t.any(random);
                }
            }
            return tents.getLast().any(random);
        }

        List<Vector3d> border() {
            List<Vector3d> out = new ArrayList<>();
            for (int i = 0; i < in.length; i++) {
                Vector3d a = in[i], b = in[(i + 1) % in.length];
                int steps = (int) Math.ceil(16 * a.distance(b));
                for (int k = 0; k < steps; k++) {
                    out.add(new Vector3d(a).lerp(b, k / (double) steps));
                }
            }
            return out;
        }

        double reach(List<Vector3d> from) {
            return Arrays.stream(in).mapToDouble(p -> near(p, from)).max().orElseThrow();
        }
    }

    private static double near(Vector3d p, List<Vector3d> places) {
        return places.stream().mapToDouble(p::distance).min().orElse(1e9);
    }

    private static Vector3d any(Random random, double size) {
        return new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).mul(size);
    }

    private static Plate one(Random random, double thick) {
        Vector3d a = new Vector3d(1 + random.nextInt(12) / 2.0, 0, 0), b = new Vector3d(random.nextInt(9) / 2.0 - 2, random.nextInt(3) * random.nextInt(5) / 2.0, -(1 + random.nextInt(12)) / 2.0);
        Vector3d[] all = {new Vector3d(), a, new Vector3d(a).add(b).add(random.nextInt(3) - 1, 0, 0), b};
        return new Plate(1, random.nextInt(3) == 0 ? new Vector3d[] {all[0], all[1], all[2]} : all, thick, null);
    }

    /** Another that has so many corners of the first; the rest lie in its plane, nearly in it, or anywhere. */
    private static Plate two(Random random, Plate first, int common, double thick) {
        List<Vector3d> corners = new ArrayList<>(Arrays.asList(first.inner));
        Collections.shuffle(corners, random);
        corners = new ArrayList<>(corners.subList(0, common));
        Vector3d along = new Vector3d(first.inner[1]).sub(first.inner[0]), across = new Vector3d(first.inner[2]).sub(first.inner[0]);
        double off = new double[] {0, 0.15, 3}[random.nextInt(3)];
        int all = common == 3 || random.nextInt(3) > 0 ? 4 : 3;
        while (corners.size() < all) {
            corners.add(new Vector3d(first.inner[0]).add(new Vector3d(along).mul(random.nextInt(9) / 4.0 - 0.5)).add(new Vector3d(across).mul(random.nextInt(9) / 4.0 - 0.5)).add(any(random, off)));
        }
        Collections.shuffle(corners, random);
        return new Plate(2, corners.toArray(Vector3d[]::new), thick, null);
    }

    /** The smallest angle in degrees between two pieces, as their borders are seen from a common corner. */
    private static double apart(Vector3d corner, Piece p, Piece q) {
        List<List<Vector3d>> ways = Stream.of(p, q).map(piece -> piece.border().stream().map(x -> new Vector3d(x).sub(corner)).filter(way -> way.length() > 0.2).map(Vector3d::normalize).toList()).toList();
        return Math.toDegrees(Math.acos(Math.clamp(ways.get(0).stream().mapToDouble(a -> ways.get(1).stream().mapToDouble(a::dot).max().orElse(-1)).max().orElse(-1), -1, 1)));
    }

    /** What came of a pair: refused, free with nothing in common, or free with a little in common at a join; and how much of the smaller piece. */
    private record Outcome(int kind, double share) {}

    private static Outcome pair(int seed) {
        Random random = new Random(seed);
        double t1 = Plate.STEPS[random.nextInt(4)], t2 = random.nextBoolean() ? t1 : Plate.STEPS[random.nextInt(4)], thick = Math.max(t1, t2);
        int common = 1 + seed % 3;
        Plate first, second;
        do {
            first = one(random, t1);
            second = first.wrong() == null ? two(random, first, common, t2) : null;
        } while (second == null || second.wrong() != null);
        String who = "pair " + seed + ", " + common + " common corners: " + Arrays.toString(first.inner) + " " + t1 + " and " + Arrays.toString(second.inner) + " " + t2;
        boolean says = first.cuts(second, 0.06), clearly = first.cuts(second, 0.2);
        assertTrue(says == second.cuts(first, 0.06), who + " depend on the order");
        first.meet(List.of(second));
        second.meet(List.of(first));
        boolean met = false, joined = true;
        double share = 0;
        for (Piece p : Piece.of(first)) {
            for (Piece q : Piece.of(second)) {
                List<Vector3d> both = new ArrayList<>();
                for (Piece from : List.of(p, q)) {   // half of the points in each, so that a small piece is measured as well as a large one
                    int inside = both.size();
                    for (int i = 0; i < POINTS; i++) {
                        Vector3d x = from.any(random);
                        if ((from == p ? q : p).holds(x)) {
                            both.add(x);
                        }
                    }
                    share = Math.max(share, (both.size() - inside) / (double) POINTS);
                }
                if (both.isEmpty()) {
                    continue;
                }
                met = true;
                List<Vector3d> theirs = q.border(), shared = p.border().stream().filter(x -> near(x, theirs) < 0.07).toList();
                double far = both.stream().mapToDouble(x -> near(x, shared)).max().orElseThrow();
                assertTrue(says || far <= 2.25 * thick + 0.1 || both.stream().noneMatch(x -> near(x, shared) > 2.25 * thick + 0.1 && p.deep(x) && q.deep(x)), who + " are allowed, but have a place in common far from every join");
                List<Vector3d> corners = Arrays.stream(p.in).filter(c -> Arrays.stream(q.in).anyMatch(d -> c.distance(d) < 1e-3)).toList();
                joined &= corners.size() == 1 && shared.stream().allMatch(x -> x.distance(corners.getFirst()) < 0.4) && apart(corners.getFirst(), p, q) > 8
                    && both.stream().allMatch(x -> x.distance(corners.getFirst()) < Math.min(1.9 * thick, 0.3 * Math.min(p.reach(corners), q.reach(corners))));
            }
        }
        assertTrue(met || !clearly, who + " are refused, but no point lies in both");
        assertTrue(!(met && joined && clearly), who + " are refused, but only cut each other a little at a join");
        return new Outcome(says ? 0 : met ? 2 : 1, says ? 0 : share);
    }

    @Test
    void theRuleAgreesWithPointsThrownIntoBoth() {
        String[] seeds = System.getProperty("neutron.wing.seeds", "0:24").split(":");
        List<Outcome> all = IntStream.range(100 * Integer.parseInt(seeds[0]), 100 * Integer.parseInt(seeds[1])).parallel().mapToObj(PlatePairsAtRandomTest::pair).toList();
        String came = "refused, apart, joined: " + Arrays.toString(IntStream.range(0, 3).mapToLong(kind -> all.stream().filter(o -> o.kind == kind).count()).toArray());
        double most = all.stream().mapToDouble(Outcome::share).max().orElse(0);
        System.out.println("PAIRS " + came + ", most of a piece covered " + most);
        assertTrue(most < 0.65, "most of a piece lies in another, " + most);
        assertTrue(IntStream.range(0, 3).allMatch(kind -> all.stream().filter(o -> o.kind == kind).count() > all.size() / 50), "too few of one kind: " + came);
    }
}
