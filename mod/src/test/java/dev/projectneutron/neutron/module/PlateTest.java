package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class PlateTest {
    private static Vector3d[] at(double... numbers) {
        Vector3d[] out = new Vector3d[numbers.length / 3];
        for (int i = 0; i < out.length; i++) {
            out[i] = new Vector3d(numbers[3 * i], numbers[3 * i + 1], numbers[3 * i + 2]);
        }
        return out;
    }

    private static Plate plate(int id, double... corners) {
        return new Plate(id, at(corners), 0.5, null);
    }

    /** The graphics card gets no face without an area or a direction, whatever a player builds: once that stopped the game. */
    @Test
    void everyDrawnFaceHasAnAreaAndADirection() {
        Random random = new Random(7);
        int faces = 0;
        for (int i = 0; i < 3000; i++) {
            Vector3d[] corners = new Vector3d[random.nextInt(4) == 0 ? 3 : 4];
            double grid = new double[] {0.5, 1 / 16.0, 1e-3}[random.nextInt(3)];   // many whole and half places, where edges fall together
            Vector3d a = new Vector3d(random.nextInt(9) - 4, random.nextInt(9) - 4, random.nextInt(9) - 4), b = new Vector3d(random.nextInt(9) - 4, random.nextInt(9) - 4, random.nextInt(9) - 4);
            for (int k = 0; k < corners.length; k++) {
                Vector3d c = new Vector3d(k == 1 || k == 2 ? a : new Vector3d()).add(k > 1 ? b : new Vector3d()).add(random.nextInt(3) * grid, random.nextInt(3) * grid, random.nextInt(3) * grid);
                corners[k] = c;
            }
            Plate plate = new Plate(i, corners, Plate.STEPS[random.nextInt(4)], null);
            if (!(plate.area() >= 0.1) || plate.fold() > 75) {
                continue;   // the rules refuse it
            }
            for (PlateMesh.Face face : PlateMesh.of(plate, List.of(), random.nextBoolean())) {
                Vector3d sum = new Vector3d();
                for (int k = 1; k + 1 < face.at().length; k++) {
                    sum.add(new Vector3d(face.at()[k]).sub(face.at()[0]).cross(new Vector3d(face.at()[k + 1]).sub(face.at()[0])));
                }
                assertTrue(face.normal().isFinite() && Math.abs(face.normal().length() - 1) < 1e-6 && sum.length() > 1e-7, "plate " + i + ": " + face.normal() + ", area " + sum.length() / 2);
                for (float[] uv : face.uv()) {
                    assertTrue(uv[0] > -1e-3 && uv[0] < 1.001 && uv[1] > -1e-3 && uv[1] < 1.001, "plate " + i + ": outside its picture at " + uv[0] + ", " + uv[1]);
                }
                faces++;
            }
        }
        assertTrue(faces > 20000, "only " + faces + " faces");
    }

    private static final double[][] TWISTED = {{0, 1, 6, 7, 1.5, 3.7, 7, 7, -2, 0, 7, 0}, {0, 0, 0, 6, 0, 0, 7, 4, -4, 0, 5, -3}, {0, 0, 0, 5, 1, 1, 5, 5, -2, -1, 4, -4}};

    /** The picture of a twisted plate has no break along its fold, on neither side: both halves show the same spot of a tile at the same place. */
    @Test
    void thePictureRunsOnAcrossTheFold() {
        for (int p = 0; p < TWISTED.length; p++) {
            double[] c = TWISTED[p];
            Plate alone = plate(p, c), joined = plate(p, c), beside = plate(9, c[3], c[4], c[5], c[3] + 5, c[4], c[5] - 3, c[6] + 5, c[7], c[8] - 3, c[6], c[7], c[8]);
            joined.meet(List.of(beside));
            assertTrue(joined.outer[1].distance(alone.outer[1]) > 0.01, "plate " + p + ": the neighbour changes nothing");
            for (boolean outside : new boolean[] {true, false}) {
                runsOn(alone, List.of(), outside);
                runsOn(joined, List.of(beside), outside);
            }
        }
    }

    private static void runsOn(Plate plate, List<Plate> others, boolean outside) {
        List<int[]> faces = plate.faces();
        assertEquals(2, faces.size());
        int[] fold = Arrays.stream(faces.get(0)).filter(c -> Arrays.stream(faces.get(1)).anyMatch(d -> c == d)).toArray();
        List<PlateMesh.Face> drawn = PlateMesh.of(plate, others, false);
        int asked = 0;
        for (double t = 0.05; t < 0.96; t += 0.013) {
            List<double[]> seen = new ArrayList<>();
            for (int[] face : faces) {
                double[] spot = spot(drawn, plate, face, outside, new Vector3d((outside ? plate.outer : plate.inner)[fold[0]]).lerp((outside ? plate.outer : plate.inner)[fold[1]], t));
                if (spot != null) {
                    seen.add(spot);
                }
            }
            if (seen.size() == 2) {
                asked++;
                same(seen.get(0), seen.get(1), 0.02, "plate " + plate.id + (outside ? " outside" : " inside") + (others.isEmpty() ? "" : ", joined,") + " at " + t);
            }
        }
        assertTrue(asked > 50, "plate " + plate.id + (outside ? " outside" : " inside") + (others.isEmpty() ? "" : ", joined") + ": only " + asked + " places on " + Arrays.toString(plate.outer) + ", fold " + plate.fold());
    }

    /** The same shape has the same picture whichever corner was set first, and whatever stands beside it. */
    @Test
    void thePictureHangsOnTheShapeAlone() {
        List<double[]> shapes = new ArrayList<>(Arrays.asList(TWISTED));
        shapes.add(new double[] {0, 0, 0, 0, 0, 6, 6, 0, 6, 6, 0, 0});   // level: all four edges are as good
        shapes.add(new double[] {0, 0, 0, 7, 0, 0, 7, 6, 0, 0, 6, 0});
        shapes.add(new double[] {0, 0, 0, 5, 0, 0, 2, 4, -3});
        for (double[] c : shapes) {
            Plate first = plate(0, c);
            int n = c.length / 3;
            for (int by = 0; by < n; by++) {
                Plate again = plate(0, turned(c, by)), beside = plate(9, c[3], c[4], c[5], c[3] + 5, c[4], c[5] - 3, c[6] + 5, c[7], c[8] - 3, c[6], c[7], c[8]);
                for (List<Plate> others : List.of(List.<Plate>of(), List.of(beside))) {
                    List<PlateMesh.Face> one = PlateMesh.of(first, List.of(), false), two = PlateMesh.of(again, others, false);
                    int asked = 0;
                    for (int[] face : first.faces()) {
                        for (boolean outside : new boolean[] {true, false}) {
                            Vector3d[] corners = Plate.pick(outside ? first.outer : first.inner, face);
                            for (double t = 0.1; t < 0.9; t += 0.09) {
                                Vector3d p = new Vector3d(corners[0]).lerp(corners[1], t).lerp(corners[2], 0.37);
                                double[] here = spot(one, first, face, outside, p), there = spot(two, first, face, outside, p);
                                if (here != null && there != null) {
                                    asked++;
                                    same(here, there, 0.005, Arrays.toString(c) + " turned by " + by + (outside ? " outside" : " inside") + " at " + p);
                                }
                            }
                        }
                    }
                    assertTrue(asked >= 16, "only " + asked + " places on " + Arrays.toString(c) + " turned by " + by);
                }
            }
        }
    }

    /** Plates in one plane carry one picture, whatever their shapes, wherever their corners began and in whatever order they were set. */
    @Test
    void platesInOnePlaneShareOnePicture() {
        // two decks of which one ends west and the other further south; a row of different sizes; a triangle beside a rectangle
        across(new double[] {0, 0, 4, 4, 0, 4, 4, 0, 0, 0, 0, 0}, new double[] {-3, 0, 8, 4, 0, 8, 4, 0, 4, 0, 0, 4}, 0, 0, 4, 4, 0, 4);
        across(new double[] {0, 0, 5, 3, 0, 5, 3, 0, 0, 0, 0, 0}, new double[] {3, 0, 5, 10, 0, 5, 10, 0, 0, 3, 0, 0}, 3, 0, 0, 3, 0, 5);
        across(new double[] {3, 0, 5, 10, 0, 5, 10, 0, 0, 3, 0, 0}, new double[] {10, 0, 5, 11.5, 0, 6, 11.5, 0, -1, 10, 0, 0}, 10, 0, 0, 10, 0, 5);
        across(new double[] {0, 0, 5, 4, 0, 5, 4, 0, 0, 0, 0, 0}, new double[] {4, 0, 5, 9, 0, 0, 4, 0, 0}, 4, 0, 0, 4, 0, 5);
        across(new double[] {0, 0, 0, 0, 0, 5, 4, 0, 5, 4, 0, 0}, new double[] {4, 0, 0, 4, 0, 5, 9, 0, 0}, 4, 0, 0, 4, 0, 5);   // looking up instead of down
        for (double rise : new double[] {0.049, 0.051, 0.4, 1, 3}) {   // a little below and above what counts as level, then real slopes, side by side
            across(new double[] {0, 0, 0, 5, 0, 0, 5, 4 * rise, -4, 0, 4 * rise, -4}, new double[] {5, 0, 0, 8, 0, 0, 5, 4 * rise, -4}, 5, 0, 0, 5, 4 * rise, -4);
            across(new double[] {0, 0, 0, 4, 0, 3, 4, 5 * rise, -2, 0, 5 * rise, -5}, new double[] {4, 0, 3, 8, 0, 6, 8, 5 * rise, 1, 4, 5 * rise, -2}, 4, 0, 3, 4, 5 * rise, -2);
        }
        across(new double[] {0, 0, 0, 5, 0, 0, 5, 6, 0, 0, 6, 0}, new double[] {5, 0, 0, 7, 0, 0, 7, 3, 0, 5, 6, 0}, 5, 0, 0, 5, 6, 0);   // upright
    }

    /** Corners are kept on a fine grid, so two plates in one plane may differ by a hair; that must not grow with the distance from the world's middle, nor when a ship is assembled far away. */
    @Test
    void platesFarFromTheMiddleStillMatchTheirNeighbours() {
        double[] one = {0, 0, 0, 3, 0, 1, 3, 2, -4, 0, 2, -5}, two = {3, 0, 1, 4, 0, 4 / 3.0, 4, 2, -11 / 3.0, 3, 2, -4}, edge = {3, 0, 1, 3, 2, -4};
        for (double[] by : new double[][] {{0, 0, 0}, {1000, 0, 0}, {300_000, 0, 0}, {1_000_000, 0, 0}, {-1_000_000, 64, 1_000_000}, {20_480_016, 128, -20_480_032}}) {
            across(moved(one, by), moved(two, by), 1 / 16.0, moved(edge, by));
        }
    }

    private static double[] moved(double[] corners, double[] by) {
        return IntStream.range(0, corners.length).mapToDouble(i -> corners[i] + by[i % 3]).toArray();
    }

    private static void across(double[] one, double[] two, double... edge) {
        across(one, two, 0.02, edge);
    }

    private static void across(double[] one, double[] two, double most, double[] edge) {
        Vector3d from = new Vector3d(edge[0], edge[1], edge[2]), to = new Vector3d(edge[3], edge[4], edge[5]);
        for (int turned = 0; turned < 12; turned++) {
            Plate a = plate(1, turned(one, turned % 4)), b = plate(2, turned(two, turned % 3));
            List<PlateMesh.Face> alone = PlateMesh.of(a, List.of(), false);
            a.meet(List.of(b));
            b.meet(List.of(a));
            assertTrue(a.shares(from, to) && b.shares(from, to));
            for (boolean outside : new boolean[] {true, false}) {
                Vector3d up = outside ? a.normal(a.faces().getFirst()).mul(0.5) : new Vector3d();
                for (double t = 0.07; t < 0.95; t += 0.11) {
                    Vector3d at = new Vector3d(from).lerp(to, t).add(up);
                    double[] here = spot(PlateMesh.of(a, List.of(b), false), a, a.faces().getFirst(), outside, at), there = spot(PlateMesh.of(b, List.of(a), false), b, b.faces().getFirst(), outside, at), before = spot(alone, a, a.faces().getFirst(), outside, at);
                    String where = Arrays.toString(one) + " beside " + Arrays.toString(two) + ", turned " + turned + (outside ? ", outside" : ", inside") + " at " + t;
                    assertTrue(here != null && there != null && before != null, "nothing drawn: " + where);
                    same(here, there, most, where);
                    same(here, before, most, "alone or joined, " + where);
                }
            }
        }
    }

    private static double[] turned(double[] corners, int by) {
        double[] out = new double[corners.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = corners[(i + 3 * by) % out.length];
        }
        return out;
    }

    private static void same(double[] a, double[] b, double most, String where) {
        for (int i = 0; i < 2; i++) {
            double off = Math.abs(a[i] - b[i]) % 1;
            assertTrue(Math.min(off, 1 - off) < most, where + ": " + Arrays.toString(a) + " beside " + Arrays.toString(b));
        }
    }

    /** Where in its tile a place on one broad side of a plate lies, seen on the half `face`. */
    private static double[] spot(List<PlateMesh.Face> drawn, Plate plate, int[] face, boolean outside, Vector3d at) {
        Vector3d way = PlateSolid.normal(Plate.pick(outside ? plate.outer : plate.inner, face)).mul(outside ? 1 : -1);
        return drawn.stream().filter(f -> f.normal().dot(way) > 0.99999 && Math.abs(new Vector3d(f.at()[0]).sub(at).dot(way)) < 0.02).map(f -> spot(f, at)).filter(Objects::nonNull).findFirst().orElse(null);
    }

    /** Tiles meet corner to corner, also across the fold: then no speck of what lies behind shows between them. */
    @Test
    void theHalvesOfATwistedPlateShareTheirCornersAlongTheFold() {
        for (int p = 0; p < TWISTED.length; p++) {
            Plate plate = plate(p, TWISTED[p]);
            int[] fold = Arrays.stream(plate.faces().get(0)).filter(c -> Arrays.stream(plate.faces().get(1)).anyMatch(d -> c == d)).toArray();
            for (Vector3d[] side : List.of(plate.inner, plate.outer)) {
                Vector3d a = side[fold[0]], way = new Vector3d(side[fold[1]]).sub(a).normalize();
                double long1 = a.distance(side[fold[1]]);
                List<Set<Vector3d>> on = new ArrayList<>();
                for (int[] face : plate.faces()) {
                    Vector3d up = PlateSolid.normal(Plate.pick(side, face)).mul(side == plate.outer ? 1 : -1);
                    on.add(PlateMesh.of(plate, List.of(), false).stream().filter(f -> f.skin() == PlateMesh.Skin.FACE && f.normal().dot(up) > 0.99999).flatMap(f -> Arrays.stream(f.at()))
                        .filter(v -> new Vector3d(v).sub(a).cross(way).length() < 1e-3 && new Vector3d(v).sub(a).dot(way) > 0.1 && new Vector3d(v).sub(a).dot(way) < long1 - 0.1).collect(Collectors.toSet()));
                }
                assertTrue(on.get(0).size() > 5, "plate " + p + ": " + on.get(0).size());
                assertEquals(on.get(0), on.get(1), "plate " + p);
            }
        }
    }

    /** Where in its tile a place on a drawn face lies, or nothing if it is not on it. */
    private static double[] spot(PlateMesh.Face face, Vector3d p) {
        Vector3d a = face.at()[0];
        for (int i = 1; i + 1 < face.at().length; i++) {
            Vector3d b = new Vector3d(face.at()[i]).sub(a), c = new Vector3d(face.at()[i + 1]).sub(a), q = new Vector3d(p).sub(a);
            double bb = b.dot(b), bc = b.dot(c), cc = c.dot(c), qb = q.dot(b), qc = q.dot(c), all = bb * cc - bc * bc, s = (cc * qb - bc * qc) / all, t = (bb * qc - bc * qb) / all;
            double hair = 0.02 * Math.max(1, Math.sqrt(Math.max(bb, cc) / all));   // two hundredths of a block, also on a thin tile
            if (all > 1e-9 && s > -hair && t > -hair && s + t < 1 + hair) {
                float[][] uv = face.uv();
                return new double[] {uv[0][0] + s * (uv[i][0] - uv[0][0]) + t * (uv[i + 1][0] - uv[0][0]), uv[0][1] + s * (uv[i][1] - uv[0][1]) + t * (uv[i + 1][1] - uv[0][1])};
            }
        }
        return null;
    }

    /** What is drawn on the outer side covers it once: no gap and nothing twice. */
    @Test
    void theOuterSideIsCoveredOnce() {
        for (Plate plate : List.of(plate(1, 0, 0, 0, 7, 0, 0, 7, 3, -4, 0, 3, -4), plate(2, 0.5, 0, 0, 4, 0, 1, 2, 3.5, -2))) {
            Vector3d normal = plate.normal(plate.faces().getFirst());
            double drawn = 0;
            for (PlateMesh.Face face : PlateMesh.of(plate, List.of(), false)) {
                if (face.normal().dot(normal) > 0.999) {
                    Vector3d sum = new Vector3d();
                    for (int k = 1; k + 1 < face.at().length; k++) {
                        sum.add(new Vector3d(face.at()[k]).sub(face.at()[0]).cross(new Vector3d(face.at()[k + 1]).sub(face.at()[0])));
                    }
                    drawn += sum.length() / 2;
                }
            }
            assertEquals(plate.area(), drawn, 0.1, "plate " + plate.id);
        }
    }

    /** On a border between sections each face is drawn by one that has a body of the plate in it; else it would be asked by nobody and be missing. */
    @Test
    void aFaceOnABorderBelongsToTheFilledSide() {
        for (int border : new int[] {-32, -16, 0, 16, 48}) {
            for (Plate plate : List.of(
                plate(-1, border, 0, 0, border, 0, 4, border, 4, 4, border, 4, 0), plate(-2, border, 0, 4, border, 0, 0, border, 4, 0, border, 4, 4),   // upright on the border, thick to either side
                plate(-3, 0, 1, border, 4, 1, border, 4, 5, border, 0, 5, border), plate(-4, 4, 1, border, 0, 1, border, 0, 5, border, 4, 5, border),
                plate(-5, 1, border, 4, 5, border, 4, 5, border, 0, 1, border, 0), plate(-6, 5, border, 4, 1, border, 4, 1, border, 0, 5, border, 0),
                plate(-7, border - 3, 1, 5, border + 1, 1, 5, border + 1, 4, 1, border - 3, 4, 1))) {
                Set<BlockPos> bodies = plate.fills().keySet();
                int faces = 0;
                for (PlateMesh.Face face : PlateMesh.of(plate, List.of(), false)) {
                    Vector3d middle = new Vector3d();
                    for (Vector3d p : face.at()) {
                        middle.add(p);
                    }
                    middle.div(face.at().length);
                    BlockPos home = PlateMesh.home(bodies, middle, face.normal());
                    assertTrue(bodies.contains(home) && home.getCenter().distanceTo(new Vec3(middle.x, middle.y, middle.z)) < 1.2, "plate " + plate.id + " at " + border + ": the face at " + middle + " went to " + home);
                    faces++;
                }
                assertTrue(faces > 10, "plate " + plate.id);
            }
        }
    }

    /** A small triangle between two long plates and a deck: it has no edge with the deck, yet all four close in the same corner. */
    @Test
    void allPlatesRoundACornerMeet() {
        List<Plate> plates = List.of(
            plate(1, 0, 1, 8, 12, 1, 11, 14, 4, 5.5, 0, 3.5, 3), plate(2, 12, 1, 11, 16, 1, 12, 14, 4, 5.5), plate(3, 16, 1, 12, 28, 1, 15, 28, 4.5, 8, 14, 4, 5.5),
            plate(4, 0, 3.5, 3, 14, 4, 5.5, 14, 4, 0, 0, 3.5, 0), plate(5, 14, 4, 5.5, 28, 4.5, 8, 28, 4.5, 0, 14, 4, 0),
            plate(6, 0, 0, 8, 12, 0, 11, 12, 1, 11, 0, 1, 8), plate(7, 12, 0, 11, 16, 0, 12, 16, 1, 12, 12, 1, 11));
        plates.forEach(p -> p.meet(plates.stream().filter(o -> o != p).toList()));
        int met = 0;
        for (Plate one : plates) {
            for (Plate two : plates) {
                for (int i = 0; i < one.inner.length; i++) {
                    for (int k = 0; k < two.inner.length; k++) {
                        if (one.id < two.id && Plate.same(one.inner[i], two.inner[k])) {
                            assertEquals(0, one.outer[i].distance(two.outer[k]), 1e-3, "plates " + one.id + " and " + two.id + " over " + one.inner[i]);
                            met++;
                        }
                    }
                }
            }
        }
        assertTrue(met > 15, "only " + met + " corners compared");
    }

    /** Cells follow from corners and thickness alone: the same after a move by whole blocks, and beside a neighbour. */
    @Test
    void cellsMoveWithThePlateAndDoNotDependOnItsNeighbours() {
        Random random = new Random(3);
        for (int i = 0; i < 200; i++) {
            Vector3d[] corners = at(0, random.nextDouble(), 0, 4, random.nextDouble(), 0.3, 4.2, 2 + random.nextDouble(), -3, 0, 2 + random.nextDouble(), -3.1);
            Plate plate = new Plate(1, corners, Plate.STEPS[i % 4], null), other = plate(2, 4, 0, 0.3, 8, 0, 0, 8, 1, -3, 4.2, 2, -3);
            BlockPos far = new BlockPos(20_000_000, -31, -7_000_123);
            Plate moved = plate.moved(BlockPos.ZERO, far);
            plate.meet(List.of(other));
            List<Fill> here = new ArrayList<>(plate.fills().values()), there = new ArrayList<>(moved.fills().values());
            assertTrue(!here.isEmpty() && here.size() == there.size(), here.size() + " and " + there.size());
            plate.fills().forEach((at, fill) -> assertEquals(fill, moved.fills().get(at.subtract(far)), "at " + at));
        }
    }

    /** The cells that a body turns with its ship are those that the turned corners give, also where a plate folds along one of two equal diagonals. */
    @Test
    void aTurnedPlateFillsItsTurnedCells() {
        Lie north = new Lie(Direction.NORTH, false);
        for (Plate plate : List.of(plate(-1, 0, 1, 5, 4, 1, 5, 4, 4, 1, 0, 4, 1), plate(-1, 0, 0, 4, 4, 1, 4, 4, 0, 0, 0, 1, 0), plate(-1, 0.3, 0, 4, 4, 0.2, 4.1, 2, 3, 0))) {
            BlockPos at = plate.fills().keySet().iterator().next();
            Plate own = plate.moved(BlockPos.ZERO, at);
            for (Direction ahead : Direction.Plane.HORIZONTAL) {
                for (boolean mirrored : new boolean[] {false, true}) {
                    Lie lie = new Lie(ahead, mirrored);
                    Plate turned = own.turned(north, lie);
                    assertEquals(null, turned.wrong(), lie + ": its corners go round the right way");
                    assertEquals(own.fills().size(), turned.fills().size(), lie.toString());
                    own.fills().forEach((off, fill) -> assertEquals(fill.turned(north, lie), turned.fills().get(lie.from(north, off)), lie + " at " + off));
                    Plate back = turned.turned(lie, north);
                    for (int i = 0; i < own.inner.length; i++) {
                        assertEquals(0, back.inner[i].distance(own.inner[i]) + back.outer[i].distance(own.outer[i]), 1e-6, lie + ", and back");
                    }
                }
            }
        }
    }

    /** A message from a client may hold anything. */
    @Test
    void cornersThatAreNoNumbersDoNotThrow() {
        for (double broken : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            for (int i = 0; i < 12; i++) {
                double[] corners = {0, 0, 0, 4, 0, 0, 4, 3, -4, 0, 3, -4};
                corners[i] = broken;
                plate(1, corners).area();
            }
        }
    }

    /** Each bad shape beside a good one that differs from it only in what is wrong. */
    @Test
    void shapesThatNobodyMayBuildAreRefused() {
        assertEquals(null, plate(1, 0, 0, 0, 16, 0, 0, 16, 0, -8, 0, 0, -8).wrong());
        assertEquals(null, plate(1, 0, 0, 0, 4, 0, 0, 8, 0, -6, -4, 0, -6).wrong(), "4 and 12 wide, but only 6 long");
        assertEquals(null, plate(1, 0, 0, 0, 4, 0, 0, 2, 3, -4).wrong());
        List<Plate> bad = List.of(
            plate(1, 0, 0, 0, 16.1, 0, 0, 16.1, 0, -8, 0, 0, -8), plate(2, 0, 0, 0, 16, 0, 0, 16, 0, -8.1, 0, 0, -8.1), plate(3, 0, 0, 0, 14, 0, 0, 26, 0, -7, 12, 0, -7),
            plate(4, 0, 0, 0, 4, 0, 0, 0, 0, -4, 4, 0, -4), plate(5, 0, 0, 0, 4, 0, 0, 1, 0, -1, 0, 0, -4), plate(6, 0, 0, 0, 0, 0, 0, 4, 0, -4, 0, 0, -4),
            plate(7, 0, 0, 0, 4, 0, 0, 8, 0, 0), plate(8, 0, 0, 0, 1e300, 0, 0, 1e300, 0, -4, 0, 0, -4), plate(9, Double.NaN, 0, 0, 4, 0, 0, 4, 0, -4, 0, 0, -4),
            new Plate(10, at(-0.05, 1, 4, 0.05, 1, 4, 0.05, 1, 0, -0.05, 1, 0), 0.25, null));   // so narrow that it holds the middle of no cell
        bad.forEach(p -> assertTrue(p.wrong() != null, "plate " + p.id));
    }

    @Test
    void aSeamIsNoOverlapButASecondPlateInTheSamePlaceIs() {
        double[] ramp = {0, 0, 4, 4, 0, 4, 4, 3, 0, 0, 3, 0};
        for (double thick : Plate.STEPS) {
            Plate one = new Plate(1, at(ramp), thick, null);
            assertTrue(one.cuts(new Plate(2, at(ramp), thick, null), 0.06), "the same again");
            assertTrue(one.cuts(new Plate(2, at(4, 0, 4, 8, 0, 4, 2, 3, 0, 1, 3, 0), thick, null), 0.06), "one common corner, but across it");
            assertTrue(one.cuts(new Plate(2, at(0, 0, 4, 4, 0, 4, 4, 3, 0, 2, 3, 0), thick, null), 0.06), "a part of it");
            assertTrue(!one.cuts(new Plate(2, at(4, 0, 4, 8, 0, 4, 8, 3, 0, 4, 3, 0), thick, null), 0.06), "beside it");
            assertTrue(!one.cuts(new Plate(2, at(0, 3, 0, 4, 3, 0, 4, 3, -4, 0, 3, -4), thick, null), 0.06), "a deck on top");
            assertTrue(!one.cuts(new Plate(2, at(0, 3, 0, 4, 3, 0, 4, 6, 1, 0, 6, 1), thick, null), 0.06), "a wall on top that leans toward it");
            assertTrue(!one.cuts(new Plate(2, at(0, 3, 0, 8, 3, 0, 8, 6, 0, 0, 6, 0), 0.25, null), 0.06), "a wide wall on top, with only half of its edge here");
            assertTrue(one.cuts(new Plate(2, at(-2, 0, 4, 6, 0, 4, 6, 3, 0, -2, 3, 0), thick, null), 0.06), "a wider one in the same place");
        }
    }

    @Test
    void aShotMeetsItsTrueAngle() {
        PlateSolid solid = plate(1, 0, 0, 4, 4, 0, 4, 4, 3, 0, 0, 3, 0).solids().getFirst();
        PlateSolid.Hit level = solid.shot(new Vec3(2, 1.5, 12), new Vec3(2, 1.5, -6)), above = solid.shot(new Vec3(2, 12, 2), new Vec3(2, -6, 2));
        assertEquals(Math.toDegrees(Math.acos(0.6)), level.degrees(), 1e-6);
        assertEquals(Math.toDegrees(Math.acos(0.8)), above.degrees(), 1e-6);
        assertEquals(null, solid.shot(new Vec3(2, 1.5, 12), new Vec3(2, 9, -6)));
    }
}
