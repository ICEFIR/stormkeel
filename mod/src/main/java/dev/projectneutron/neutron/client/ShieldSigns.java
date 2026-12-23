package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.sim.ShieldBody;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * The dwarves' signs on the faces of a stone: things of their own world, drawn in strokes in a square from -1 to 1. They were
 * compared with the letters of old scripts and with signs that were misused, and are none of them.
 */
final class ShieldSigns {
    /** Each stroke from x, y to x, y. */
    static final float[][][] SIGNS = {
        // An anvil from the side.
        path(true, -0.95f, 0.62f, 0.95f, 0.62f, 0.95f, 0.34f, 0.34f, 0.10f, 0.34f, -0.28f, 0.72f, -0.52f, 0.72f, -0.80f, -0.72f, -0.80f, -0.72f, -0.52f, -0.34f, -0.28f, -0.34f, 0.10f, -0.95f, 0.34f),
        // A mountain with its gate.
        join(path(true, -0.95f, -0.80f, -0.95f, -0.25f, -0.62f, -0.25f, -0.62f, 0.25f, -0.30f, 0.25f, -0.30f, 0.75f, 0.30f, 0.75f, 0.30f, 0.25f, 0.62f, 0.25f, 0.62f, -0.25f, 0.95f, -0.25f, 0.95f, -0.80f),
            path(false, -0.26f, -0.80f, -0.26f, -0.22f, 0.26f, -0.22f, 0.26f, -0.80f)),
        // A crucible with a flame.
        join(path(true, -0.80f, -0.12f, 0.80f, -0.12f, 0.50f, -0.82f, -0.50f, -0.82f), path(true, 0.0f, 0.92f, 0.26f, 0.52f, 0.30f, 0.30f, 0.16f, 0.12f, -0.16f, 0.12f, -0.30f, 0.30f, -0.26f, 0.52f)),
        // Three ingots.
        join(path(true, -0.36f, 0.66f, 0.36f, 0.66f, 0.54f, 0.02f, -0.54f, 0.02f),
            join(path(true, -0.80f, -0.14f, -0.24f, -0.14f, -0.10f, -0.78f, -0.98f, -0.78f), path(true, 0.24f, -0.14f, 0.80f, -0.14f, 0.98f, -0.78f, 0.10f, -0.78f))),
    };

    /**
     * Where a sign stands on its face: its middle, one size to the right and up, and which it is.
     *
     * @param turn when the face wakes among the others, from 0 for the lowest to 1 for the highest
     */
    record Place(Vec3 middle, Vec3 right, Vec3 up, double size, int sign, double turn) {}

    private ShieldSigns() {}

    private static float[][] path(boolean closed, float... xy) {
        int points = xy.length / 2;
        float[][] strokes = new float[closed ? points : points - 1][];
        for (int i = 0; i < strokes.length; i++) {
            int next = (i + 1) % points;
            strokes[i] = new float[] {xy[2 * i], xy[2 * i + 1], xy[2 * next], xy[2 * next + 1]};
        }
        return strokes;
    }

    private static float[][] join(float[][] one, float[][] other) {
        List<float[]> all = new ArrayList<>(List.of(one));
        all.addAll(List.of(other));
        return all.toArray(float[][]::new);
    }

    /** One for each face; neighbours never bear the same, and each is there about as often. */
    static List<Place> places(ShieldBody body, List<List<Vec3>> corners) {
        List<Place> places = new ArrayList<>();
        int[] used = new int[SIGNS.length];
        for (int i = 0; i < corners.size(); i++) {
            List<Vec3> face = corners.get(i);
            Vec3 out = body.faces().get(i).outward();
            Vec3 up = Math.abs(out.y) < 0.95 ? new Vec3(0, 1, 0) : new Vec3(0, 0, -1);
            up = up.subtract(out.scale(up.dot(out))).normalize();
            Vec3 middle = Vec3.ZERO;
            double area = 0.0;
            for (int k = 1; k + 1 < face.size(); k++) {
                double part = face.get(k).subtract(face.get(0)).cross(face.get(k + 1).subtract(face.get(0))).length();
                middle = middle.add(face.get(0).add(face.get(k)).add(face.get(k + 1)).scale(part / 3.0));
                area += part;
            }
            middle = area > 0.0 ? middle.scale(1.0 / area) : out.scale(body.faces().get(i).distance());
            double size = area > 0.0 ? Double.POSITIVE_INFINITY : 0.0;
            for (int k = 0; k < face.size(); k++) {
                Vec3 along = face.get((k + 1) % face.size()).subtract(face.get(k)).normalize();
                size = Math.min(size, middle.subtract(face.get(k)).cross(along).length());
            }
            boolean[] near = new boolean[SIGNS.length];
            for (int k = 0; k < i; k++) {
                if (shareAnEdge(face, corners.get(k))) {
                    near[places.get(k).sign] = true;
                }
            }
            int best = 0;
            for (int sign = 1; sign < SIGNS.length; sign++) {
                if (near[best] && !near[sign] || near[best] == near[sign] && used[sign] < used[best]) {
                    best = sign;
                }
            }
            used[best]++;
            places.add(new Place(middle, up.cross(out), up, 0.66 * size, best, 0.0));
        }
        List<Integer> byHeight = new ArrayList<>(IntStream.range(0, places.size()).boxed().toList());
        byHeight.sort(Comparator.comparingDouble(i -> places.get(i).middle.y));
        for (int i = 0; i < byHeight.size(); i++) {
            Place place = places.get(byHeight.get(i));
            places.set(byHeight.get(i), new Place(place.middle, place.right, place.up, place.size, place.sign, (double) i / (byHeight.size() - 1)));
        }
        return places;
    }

    private static boolean shareAnEdge(List<Vec3> one, List<Vec3> other) {
        return one.stream().filter(a -> other.stream().anyMatch(b -> a.distanceToSqr(b) < 1.0e-6)).count() > 1;
    }

    /** For the shader: where the strokes of each sign begin in the list, and all of them. */
    static String glsl() {
        StringBuilder from = new StringBuilder("0");
        List<String> strokes = new ArrayList<>();
        for (float[][] sign : SIGNS) {
            for (float[] s : sign) {
                strokes.add(String.format(Locale.ROOT, "vec4(%.2f, %.2f, %.2f, %.2f)", s[0], s[1], s[2], s[3]));
            }
            from.append(", ").append(strokes.size());
        }
        return "const int FROM[" + (SIGNS.length + 1) + "] = int[](" + from + ");\nconst vec4 STROKE[" + strokes.size() + "] = vec4[]("
            + strokes.stream().collect(Collectors.joining(", ")) + ");\n";
    }
}
