package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.ShieldPeople;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a shield is made of: plates, each a small picture of light in pixels. Places are measured from the middle in radii.
 *
 * @param tile  light of a surface at rest, `rim` more of it where it is seen from the side
 * @param edge  light of a pattern's lines at rest, `rune` of its signs
 * @param plate how much of a hit the whole plate takes on, 0 if only the struck place lights up
 * @param paint the colours of tile, edge and rune; null: the colour of the crystal
 */
record ShieldShape(List<Plate> plates, float tile, float rim, float edge, float rune, float plate, float turnsPerSecond, float @Nullable [][] paint) {
    enum Kind { TILE, EDGE, RUNE }

    /** One flat piece, the corners in order as seen from outside. `out` stands upright on it. */
    record Patch(int number, Kind kind, Vector3f[] corners, Vector3f middle, Vector3f out) {}

    /** @param axis what it turns around, or null if it stands still; `way` is +1 or -1 */
    record Plate(Vector3f middle, @Nullable Vector3f axis, int way, List<Patch> patches) {}

    /** A place on a plate; u and v go from 0 to 1. */
    private interface Surface {
        Vector3f at(float u, float v);
    }

    private static final Map<Integer, ShieldShape> MADE = new HashMap<>();

    /**
     * @param tiles how many tiles a plain one has along a quarter of its circle
     * @param far   made of fewer pieces, for one that is small on the screen
     */
    static ShieldShape of(ShieldPeople people, int tiles, boolean far) {
        return MADE.computeIfAbsent(people.ordinal() << 8 | (people == ShieldPeople.PLAIN ? tiles : far ? 1 : 0), key -> switch (people) {
            case PLAIN -> plain(tiles);
            case FAE -> petals(far);
            case HUMAN -> rings(far);
            case DWARF -> wall(far);
        });
    }

    // --- Plain: the six sides of a cube, blown up, so that the tiles are nearly squares of one size ---

    private static ShieldShape plain(int perSide) {
        Builder all = new Builder();
        ball(all, perSide, 1);
        return new ShieldShape(all.plates, 0.012f, 0.13f, 0, 0, 0, 0, null);
    }

    private static void ball(Builder all, int perSide, float radius) {
        for (int side = 0; side < 6; side++) {
            int s = side;
            for (int i = 0; i < perSide; i++) {
                for (int j = 0; j < perSide; j++) {
                    Vector3f[] c = {onBall(s, i, j, perSide), onBall(s, i + 1, j, perSide), onBall(s, i + 1, j + 1, perSide), onBall(s, i, j + 1, perSide)};
                    all.plate(new String[] {"."}, 1, 1, (u, v) -> {
                        float a = 0.03f + 0.94f * u;
                        return new Vector3f(c[0]).lerp(c[1], a).lerp(new Vector3f(c[3]).lerp(c[2], a), 0.03f + 0.94f * v).mul(radius);
                    });
                }
            }
        }
    }

    private static Vector3f onBall(int side, int i, int j, int perSide) {
        float u = (float) Math.tan(Math.PI / 4.0 * (2.0 * i / perSide - 1.0)); // equal angles
        float v = (float) Math.tan(Math.PI / 4.0 * (2.0 * j / perSide - 1.0));
        Vector3f p = switch (side) { // u, v and the way out turn the same way round on every side
            case 0 -> new Vector3f(1.0f, u, v);
            case 1 -> new Vector3f(-1.0f, v, u);
            case 2 -> new Vector3f(v, 1.0f, u);
            case 3 -> new Vector3f(u, -1.0f, v);
            case 4 -> new Vector3f(u, v, 1.0f);
            default -> new Vector3f(v, u, -1.0f);
        };
        return p.normalize();
    }

    // --- Fae: eight petals of glass above and eight below, closed like a bud ---

    private static ShieldShape petals(boolean far) {
        Builder all = new Builder();
        int wide = 13;
        int tall = 15;
        boolean[][] in = new boolean[tall][wide];
        for (int y = 0; y < tall; y++) {
            float up = 1 - (y + 0.5f) / tall;
            float half = up > 0.62f ? 0.5f - 0.42f * (up - 0.62f) / 0.38f : up < 0.2f ? 0.34f + 0.8f * up : 0.5f;
            for (int x = 0; x < wide; x++) {
                in[y][x] = Math.abs((x + 0.5f) / wide - 0.5f) < half;
            }
        }
        String[] rows = drawn(in, false);
        for (int i = 0; i < 16; i++) {
            boolean above = i < 8;
            double lon = Math.PI / 4 * (i % 8 + (above ? 0 : 0.5));
            double out = i % 2 == 0 ? 1.0 : 0.965; // each second one lies under its neighbours
            all.plate(rows, far ? 6 : 2, far ? 2 : 1, (u, v) -> {
                double side = (u - 0.5) * Math.PI / 4 * 1.08;
                double lat = Math.toRadians(-3 + 88 * v);
                return above ? place(lon + side, lat, out) : place(lon - side, -lat, out);
            });
        }
        return new ShieldShape(all.plates, 0.004f, 0.1f, 0.07f, 0, 0.35f, 0,
            new float[][] {{1.0f, 0.76f, 0.86f}, {1.0f, 0.95f, 0.94f}, {1.0f, 1.0f, 1.0f}});
    }

    // --- Humans: three brass rings of an old astrolabe that turn inside each other. The ball between them shows only where it is hit. ---

    private static ShieldShape rings(boolean far) {
        Builder all = new Builder();
        ball(all, far ? 5 : 10, 0.99f);
        int pieces = far ? 24 : 48;
        Vector3f[] axes = {new Vector3f(0.12f, 1, 0.05f).normalize(), new Vector3f(1, 0.3f, 0.35f).normalize(), new Vector3f(-0.45f, 0.35f, 1).normalize()};
        for (int ring = 0; ring < axes.length; ring++) {
            // It turns round a line through the ring, so that one sees it turn.
            Vector3f across = axes[ring];
            Vector3f one = new Vector3f(across).cross(ring == 0 ? new Vector3f(1, 0, 0) : new Vector3f(0, 1, 0)).normalize();
            Vector3f two = new Vector3f(across).cross(one);
            float outer = 0.98f - 0.085f * ring;
            float inner = outer - 0.055f;
            float half = 0.085f;
            for (int i = 0; i < pieces; i++) {
                double from = 2 * Math.PI * i / pieces;
                Surface[] sides = {
                    (u, v) -> onRing(one, two, across, from + 2 * Math.PI / pieces * u, outer, half * (2 * v - 1)),
                    (u, v) -> onRing(one, two, across, from + 2 * Math.PI / pieces * u, inner, half * (2 * v - 1)),
                    (u, v) -> onRing(one, two, across, from + 2 * Math.PI / pieces * u, inner + (outer - inner) * v, half),
                    (u, v) -> onRing(one, two, across, from + 2 * Math.PI / pieces * u, inner + (outer - inner) * v, -half)};
                for (int side = 0; side < sides.length; side++) {
                    all.plate(side == 0 && i % (pieces / 8) == 0 ? new String[] {"#", "R", "#"} : new String[] {"#"}, 1, 1, one, ring == 1 ? -1 : 1, sides[side]);
                }
            }
        }
        return new ShieldShape(all.plates, 0, 0.035f, 0.075f, 0.16f, 0, 0.02f,
            new float[][] {{1.0f, 0.86f, 0.6f}, {0.92f, 0.62f, 0.24f}, {1.0f, 0.9f, 0.55f}});
    }

    private static Vector3f onRing(Vector3f one, Vector3f two, Vector3f across, double angle, float radius, float beside) {
        return new Vector3f(one).mul((float) Math.cos(angle) * radius).fma((float) Math.sin(angle) * radius, two).fma(beside, across);
    }

    // --- Dwarves: eight tall shields that overlap, with a lid of six above and below, a rune on each ---

    private static ShieldShape wall(boolean far) {
        Builder all = new Builder();
        boolean[][] in = new boolean[18][13];
        for (int y = 0; y < 18; y++) {
            float down = Math.max(0, (y - 12) / 6f);
            for (int x = 0; x < 13; x++) {
                in[y][x] = Math.abs(x - 6) <= Math.round(6 - 5.2f * down) && !(y == 0 && (x == 0 || x == 12));
            }
        }
        String[] rows = drawn(in, true);
        for (int i = 0; i < 8; i++) {
            double lon = Math.PI / 4 * i;
            Vector3f way = place(lon, 0, i % 2 == 0 ? 0.97 : 0.92);
            Vector3f side = place(lon + Math.PI / 2, 0, 0.44);
            all.plate(rows, far ? 6 : 4, far ? 4 : 1, (u, v) -> new Vector3f(side).mul(2 * u - 1).add(way).mul(1 - 0.05f * Math.abs(v - 0.6f)).add(0, -0.78f + 1.3f * v, 0));
        }
        boolean[][] lid = new boolean[9][11];
        for (int y = 0; y < 9; y++) {
            for (int x = 0; x < 11; x++) {
                lid[y][x] = !((y == 0 || y == 8) && (x == 0 || x == 10));
            }
        }
        rows = drawn(lid, true);
        for (int i = 0; i < 12; i++) {
            int up = i < 6 ? 1 : -1;
            double lon = Math.PI / 3 * (i % 6 + 0.25);
            all.plate(rows, far ? 6 : 4, far ? 4 : 1, (u, v) -> {
                double out = 0.84 - 0.5 * v;
                return place(lon + up * Math.PI / 2, 0, out * 0.52).mul(2 * u - 1).add(place(lon, 0, out)).add(0, up * (0.6f + 0.36f * v), 0);
            });
        }
        return new ShieldShape(all.plates, 0.006f, 0.06f, 0.07f, 0.07f, 0.6f, 0,
            new float[][] {{0.85f, 0.42f, 0.14f}, {1.0f, 0.62f, 0.24f}, {1.0f, 0.86f, 0.36f}});
    }

    // --- How plates are made ---

    private static Vector3f place(double lon, double lat, double radius) {
        return new Vector3f((float) (radius * Math.cos(lat) * Math.sin(lon)), (float) (radius * Math.sin(lat)), (float) (radius * Math.cos(lat) * Math.cos(lon)));
    }

    private static final String[] RUNE = {
        "R...R",
        "RR.RR",
        " RRR ",
        " R.R ",
        " RRR ",
        "RR.RR",
        "R...R"};

    /** The rows from the top: `#` for an edge one pixel wide, `R` for the rune, `.` for the rest. */
    private static String[] drawn(boolean[][] in, boolean rune) {
        int tall = in.length;
        int wide = in[0].length;
        String[] rows = new String[tall];
        int top = (int) (tall * 0.42f) - RUNE.length / 2;
        int left = (wide - RUNE[0].length()) / 2;
        for (int y = 0; y < tall; y++) {
            StringBuilder line = new StringBuilder();
            for (int x = 0; x < wide; x++) {
                boolean border = in[y][x] && (y == 0 || x == 0 || y == tall - 1 || x == wide - 1 || !in[y - 1][x] || !in[y + 1][x] || !in[y][x - 1] || !in[y][x + 1]);
                boolean mark = rune && y >= top && y < top + RUNE.length && x >= left && x < left + RUNE[0].length() && RUNE[y - top].charAt(x - left) == 'R';
                line.append(!in[y][x] ? ' ' : border ? '#' : mark ? 'R' : '.');
            }
            rows[y] = line.toString();
        }
        return rows;
    }

    private static final class Builder {
        final List<Plate> plates = new ArrayList<>();
        private int patches;

        void plate(String[] rows, int longest, int tallest, Surface surface) {
            plate(rows, longest, tallest, null, 1, surface);
        }

        /** Equal pixels side by side become one piece, up to `longest` of them, and so do the rows below that begin and end it at the same places, up to `tallest`. */
        void plate(String[] rows, int longest, int tallest, @Nullable Vector3f axis, int way, Surface surface) {
            List<Patch> made = new ArrayList<>();
            Vector3f sum = new Vector3f();
            boolean[][] taken = new boolean[rows.length][rows[0].length()];
            for (int row = 0; row < rows.length; row++) {
                String line = rows[row];
                float high = 1 - (float) row / rows.length;
                for (int from = 0; from < line.length(); ) {
                    char what = line.charAt(from);
                    int to = from + 1;
                    while (to < line.length() && line.charAt(to) == what && taken[row][to] == taken[row][from] && to - from < longest) {
                        to++;
                    }
                    if (what != ' ' && !taken[row][from]) {
                        int below = row + 1;
                        while (below < rows.length && below - row < tallest && isSame(rows[row], rows[below], taken[below], from, to)) {
                            Arrays.fill(taken[below], from, to, true);
                            below++;
                        }
                        float low = 1 - (float) below / rows.length;
                        float u = (float) from / line.length();
                        float w = (float) to / line.length();
                        Vector3f[] corners = {surface.at(u, low), surface.at(w, low), surface.at(w, high), surface.at(u, high)};
                        Vector3f middle = new Vector3f(corners[0]).add(corners[1]).add(corners[2]).add(corners[3]).mul(0.25f);
                        Vector3f out = new Vector3f(corners[2]).sub(corners[0]).cross(new Vector3f(corners[3]).sub(corners[1]));
                        if (out.dot(middle) < 0) { // seen from outside all turn the same way round
                            corners = new Vector3f[] {corners[3], corners[2], corners[1], corners[0]};
                            out.negate();
                        }
                        out.normalize();
                        for (Vector3f corner : corners) { // four places on a ball are bent: seen along it, half of the piece would turn its back
                            corner.fma(-out.dot(new Vector3f(corner).sub(middle)), out);
                        }
                        made.add(new Patch(patches++, what == '#' ? Kind.EDGE : what == 'R' ? Kind.RUNE : Kind.TILE, corners, middle, out));
                        sum.add(middle);
                    }
                    from = to;
                }
            }
            plates.add(new Plate(sum.normalize(), axis, way, List.copyOf(made)));
        }

        /** A piece out of the middle of a longer line would leave crumbs beside it. */
        private static boolean isSame(String line, String below, boolean[] taken, int from, int to) {
            char what = line.charAt(from);
            for (int x = from; x < to; x++) {
                if (below.charAt(x) != what || taken[x]) {
                    return false;
                }
            }
            return (from == 0 || line.charAt(from - 1) == what || below.charAt(from - 1) != what)
                && (to == line.length() || line.charAt(to) == what || below.charAt(to) != what);
        }
    }
}
