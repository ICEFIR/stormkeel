package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * The shape of a shield: a plain oval, or a stone cut from a box. The same few numbers as in {@code shield_body.rs}, which decides
 * who is hit; here they say what is near, what is sheltered, and what is drawn. Places are along the axes of the ship or the world.
 *
 * @param middle from the middle of the block that makes the shield
 * @param half   half its length along each axis
 * @param faces  the flat faces of a stone, first the {@link #SIDES} of its box and then the cuts; none for an oval
 */
public record ShieldBody(Vec3 middle, Vec3 half, List<Face> faces) {
    public static final int SIDES = 6;
    /** More than this Rust does not take. */
    public static final int MOST_CUTS = 16;
    /** What rounds to the surface is outside, as in Rust. */
    private static final double ROUNDED = 1.0e-6;

    /** @param outward one long; {@code distance} from the middle */
    public record Face(Vec3 outward, double distance) {
        double above(Vec3 place) {
            return place.dot(outward) - distance;
        }
    }

    public ShieldBody {
        faces = List.copyOf(faces);
    }

    public static ShieldBody ball(double radius) {
        return new ShieldBody(Vec3.ZERO, new Vec3(radius, radius, radius), List.of());
    }

    /** @param cuts what takes corners and edges off the box */
    public static ShieldBody stone(Vec3 middle, Vec3 half, List<Face> cuts) {
        List<Face> faces = new ArrayList<>(SIDES + cuts.size());
        for (int side = 1; side >= -1; side -= 2) {
            faces.add(new Face(new Vec3(side, 0, 0), half.x));
            faces.add(new Face(new Vec3(0, side, 0), half.y));
            faces.add(new Face(new Vec3(0, 0, side), half.z));
        }
        faces.addAll(cuts);
        return new ShieldBody(middle, half, faces);
    }

    public boolean isStone() {
        return !faces.isEmpty();
    }

    public List<Face> cuts() {
        return isStone() ? faces.subList(SIDES, faces.size()) : List.of();
    }

    public ShieldBody aroundMiddle() {
        return new ShieldBody(Vec3.ZERO, half, faces);
    }

    /** The same at the same place, but told from a point that is so far from the old one. */
    ShieldBody seenFrom(Vec3 point) {
        return new ShieldBody(middle.subtract(point), half, faces);
    }

    public boolean isBall() {
        return !isStone() && half.x == half.y && half.x == half.z && middle.equals(Vec3.ZERO);
    }

    /** No part of it is farther from its middle. */
    public double reach() {
        return isStone() ? half.length() : Math.max(half.x, Math.max(half.y, half.z));
    }

    /**
     * How deep a place is outside or, below 0, inside: for an oval along the straight line to its middle, for a stone above the face it
     * is before. Never less than the shortest way to it.
     *
     * @param place from the middle of the block, as in all that follows
     */
    public double gap(Vec3 place) {
        Vec3 from = place.subtract(middle);
        if (isStone()) {
            double most = Double.NEGATIVE_INFINITY;
            for (Face face : faces) {
                most = Math.max(most, face.above(from));
            }
            return most;
        }
        double size = from.multiply(1.0 / half.x, 1.0 / half.y, 1.0 / half.z).length();
        return size < 1.0e-9 ? -Math.min(half.x, Math.min(half.y, half.z)) : from.length() * (1.0 - 1.0 / size);
    }

    public boolean holds(Vec3 place) {
        return gap(place) <= 0.0;
    }

    /** Straight out from it at a place on it. */
    Vec3 outward(Vec3 place) {
        Vec3 from = place.subtract(middle);
        if (!isStone()) {
            return from.multiply(1.0 / (half.x * half.x), 1.0 / (half.y * half.y), 1.0 / (half.z * half.z)).normalize();
        }
        Face best = null;
        for (Face face : faces) {
            best = best == null || face.above(from) > best.above(from) ? face : best;
        }
        return best.outward;
    }

    /** This much larger on every side. */
    ShieldBody grown(double by) {
        return new ShieldBody(middle, half.add(by, by, by), faces.stream().map(f -> new Face(f.outward, f.distance + by)).toList());
    }

    /** After which share of a straight way something comes in, or infinity; also if it starts inside. */
    double entry(Vec3 from, Vec3 to) {
        Vec3 start = from.subtract(middle);
        Vec3 way = to.subtract(from);
        return isStone() ? intoStone(start, way) : intoOval(start.multiply(1.0 / half.x, 1.0 / half.y, 1.0 / half.z), way.multiply(1.0 / half.x, 1.0 / half.y, 1.0 / half.z));
    }

    /** Seen in half lengths an oval is a ball of size 1. */
    private static double intoOval(Vec3 start, Vec3 way) {
        double length = way.lengthSqr();
        double inward = -start.dot(way);
        if (inward <= 0.0 || start.length() < 1.0 - ROUNDED) {
            return Double.POSITIVE_INFINITY;
        }
        double miss = start.cross(way).lengthSqr() / length;
        double share = miss < 1.0 ? Math.max(0.0, inward / length - Math.sqrt((1.0 - miss) / length)) : Double.POSITIVE_INFINITY;
        return share <= 1.0 ? share : Double.POSITIVE_INFINITY;
    }

    private double intoStone(Vec3 start, Vec3 way) {
        double enters = -1.0;
        double leaves = 1.0;
        for (Face face : faces) {
            double first = face.above(start);
            double more = way.dot(face.outward);
            if (first >= -ROUNDED * face.distance) {
                if (more >= 0.0) {
                    return Double.POSITIVE_INFINITY;
                }
                enters = Math.max(enters, Math.max(first, 0.0) / -more);
            } else if (first + more > 0.0) {
                leaves = Math.min(leaves, -first / more);
            }
        }
        return enters >= 0.0 && enters <= leaves ? enters : Double.POSITIVE_INFINITY;
    }

    /** The corners of each of the {@link #faces}, counter-clockwise as seen from outside; none for a face that the others cut away. */
    public List<List<Vec3>> corners() {
        List<List<Vec3>> all = new ArrayList<>(faces.size());
        double wide = 4.0 * half.length();
        for (Face face : faces) {
            Vec3 out = face.outward;
            Vec3 right = (Math.abs(out.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0)).cross(out).normalize();
            Vec3 up = out.cross(right);
            Vec3 on = out.scale(face.distance);
            List<Vec3> rest = List.of(on.add(right.add(up).scale(-wide)), on.add(right.subtract(up).scale(wide)), on.add(right.add(up).scale(wide)), on.add(up.subtract(right).scale(wide)));
            for (Face other : faces) {
                rest = other == face ? rest : below(rest, other);
            }
            all.add(rest);
        }
        return all;
    }

    private static List<Vec3> below(List<Vec3> corners, Face face) {
        List<Vec3> kept = new ArrayList<>(corners.size() + 1);
        for (int i = 0; i < corners.size(); i++) {
            Vec3 here = corners.get(i);
            Vec3 next = corners.get((i + 1) % corners.size());
            double a = face.above(here);
            double b = face.above(next);
            if (a <= 0.0) {
                kept.add(here);
            }
            if (a < 0.0 != b < 0.0 && a != 0.0 && b != 0.0) {
                kept.add(here.lerp(next, a / (a - b)));
            }
        }
        return kept.size() < 3 ? List.of() : kept;
    }

    /** In blocks. */
    double volume() {
        if (!isStone()) {
            return 4.0 / 3.0 * Math.PI * half.x * half.y * half.z;
        }
        double sum = 0.0;
        List<List<Vec3>> corners = corners();
        for (int i = 0; i < faces.size(); i++) {
            List<Vec3> face = corners.get(i);
            for (int k = 1; k + 1 < face.size(); k++) {
                sum += face.get(k).subtract(face.get(0)).cross(face.get(k + 1).subtract(face.get(0))).length() * faces.get(i).distance / 6.0;
            }
        }
        return sum;
    }
}
