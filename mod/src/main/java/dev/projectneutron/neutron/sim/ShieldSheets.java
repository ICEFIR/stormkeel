package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * The sheets of light round a dwarven ship: a row along each side, some before bow and stern, and some flat above and below.
 * One rule for every ship. Only her length, width and height at rest count; a larger ship has larger sheets, not more of them.
 *
 * <p>Rust has the same rule, moves the sheets and decides what they catch ({@code shield_sheets.rs}). Here they are drawn, and it is
 * said what is near and what is sheltered. All places are seen from the middle of the ship, along her axes.
 */
public final class ShieldSheets {
    public static final double GAP = 4.0;
    /** No ship has more. */
    public static final int MOST = 30;
    /** Farther from its place no sheet is pushed. */
    public static final double MOST_PUSH = 8.0;
    /** So many ticks ahead Rust looks at a shot. */
    static final double LOOK_AHEAD = 10.0;
    /** The ship for which the sheets were drawn first, and theirs. All others follow from her. */
    private static final double LENGTH = 169.0;
    private static final double WIDE = 44.0;
    private static final double HIGH = 52.0;
    /** So much is cut off their corners. */
    private static final double CUT = 7.0;
    /** The sheets that stand lean outwards by so much. */
    private static final double LEAN = Math.tan(Math.toRadians(5.0));

    /**
     * @param middle from the middle of the ship, along her axes as the three directions; `out` is away from her
     * @param width  of all of it, as `height`
     * @param edges  of each straight edge of its outline the direction out of it, along the width and the height, and how far it is from the middle
     */
    public record Sheet(Vec3 middle, Vec3 right, Vec3 up, Vec3 out, double width, double height, double[][] edges) {
        /** @param corners of its outline from its middle, counter-clockwise as seen from outside; it nowhere bends inwards */
        static Sheet of(Vec3 middle, Vec3 right, Vec3 up, Vec3 out, double[][] corners) {
            double[][] edges = new double[corners.length][];
            double width = 0.0;
            double height = 0.0;
            for (int i = 0; i < corners.length; i++) {
                double[] from = corners[i];
                double[] to = corners[(i + 1) % corners.length];
                double x = to[1] - from[1];
                double y = from[0] - to[0];
                double length = Math.hypot(x, y);
                edges[i] = new double[] {x / length, y / length, (x * from[0] + y * from[1]) / length};
                width = Math.max(width, 2.0 * Math.abs(from[0]));
                height = Math.max(height, 2.0 * Math.abs(from[1]));
            }
            return new Sheet(middle, right, up, out, width, height, edges);
        }

        /** How far a place is before it; below 0 behind it. */
        double before(Vec3 place) {
            return place.subtract(middle).dot(out);
        }

        /** By how much a place is past the edge that it is past most; 0 or less over the sheet. */
        double past(Vec3 place) {
            Vec3 from = place.subtract(middle);
            double x = from.dot(right);
            double y = from.dot(up);
            double most = Double.NEGATIVE_INFINITY;
            for (double[] edge : edges) {
                most = Math.max(most, x * edge[0] + y * edge[1] - edge[2]);
            }
            return most;
        }
    }

    /** So many of about one size, with gaps, that they are together as long as this. */
    private record Row(int count, double size) {
        static Row of(double length, double size) {
            int count = Math.max(1, (int) Math.round((length + GAP) / (size + GAP)));
            return new Row(count, (length + GAP) / count - GAP);
        }

        double at(int i) {
            return (i - (count - 1) / 2.0) * (size + GAP);
        }

        double reach() {
            return count * (size + GAP) / 2.0;
        }
    }

    private final Vec3 ship;
    private final List<Sheet> all;
    private final double reach;

    /** @param ship half her length along each axis */
    public ShieldSheets(Vec3 ship) {
        this.ship = ship;
        all = round(ship);
        reach = all.stream().mapToDouble(s -> s.middle.length() + Math.hypot(s.width, s.height) / 2.0).max().orElseThrow() + MOST_PUSH;
    }

    public Vec3 ship() {
        return ship;
    }

    /** By their numbers in Rust. */
    public List<Sheet> all() {
        return all;
    }

    /** No sheet is ever farther out. */
    double reach() {
        return reach;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ShieldSheets sheets && sheets.ship.equals(ship);
    }

    @Override
    public int hashCode() {
        return ship.hashCode();
    }

    /** Whether a place lies behind all of them, where the ship is. */
    boolean holds(Vec3 place) {
        for (Sheet sheet : all) {
            if (sheet.before(place) > 0.0) {
                return false;
            }
        }
        return true;
    }

    /** Whether a place may be right before one, wherever that is pushed. */
    boolean isBefore(Vec3 place) {
        for (Sheet sheet : all) {
            if (sheet.before(place) > -0.01 && sheet.past(place) <= MOST_PUSH) {
                return true;
            }
        }
        return false;
    }

    /** Which one was hit at this place. */
    public int at(Vec3 place) {
        int best = 0;
        double least = Double.POSITIVE_INFINITY;
        for (int i = 0; i < all.size(); i++) {
            double away = Math.abs(all.get(i).before(place)) + Math.max(0.0, all.get(i).past(place));
            if (away < least) {
                least = away;
                best = i;
            }
        }
        return best;
    }

    /** After which share of a straight way something comes from outside through one that is pushed so far, or infinity. As in Rust, which decides. */
    double entry(Vec3 from, Vec3 to, Vec2[] pushes) {
        double first = Double.POSITIVE_INFINITY;
        for (int i = 0; i < all.size(); i++) {
            Sheet sheet = all.get(i);
            double before = sheet.before(from);
            double after = sheet.before(to);
            if (before >= -1.0e-4 && after <= 0.0 && after < before) {
                double share = Math.clamp(before / (before - after), 0.0, 1.0);
                Vec3 there = from.lerp(to, share).subtract(sheet.right.scale(pushes[i].x)).subtract(sheet.up.scale(pushes[i].y));
                if (share < first && sheet.past(there) <= 0.0) {
                    first = share;
                }
            }
        }
        return first;
    }

    private static List<Sheet> round(Vec3 half) {
        boolean alongZ = half.z > half.x;
        double length = Math.max(half.x, half.z);
        double width = Math.min(half.x, half.z);
        double large = Math.min(1.0, 2.0 * length / LENGTH);
        double grow = Math.max(1.0, 2.0 * length / LENGTH);
        double side = width + 5.0 + 8.0 * large;
        Row along;
        Row up;
        Row across;
        Row ends;
        while (true) {
            along = Row.of(2.0 * length + 19.0 * large, WIDE * grow);
            up = Row.of(2.0 * half.y + 5.0 * large, HIGH * grow);
            across = Row.of(2.0 * side + 10.0 * large, HIGH * grow);
            ends = Row.of(2.0 * side - 6.0 * large, WIDE * grow);
            if (2 * (up.count * (along.count + ends.count) + across.count * along.count) <= MOST) {
                break;
            }
            grow *= 1.1;
        }
        double end = along.reach() + 3.0 + 4.0 * large;
        double flat = up.reach() - GAP / 2.0 + 4.0 + 5.0 * large;
        List<Sheet> all = new ArrayList<>();
        for (int way = -1; way <= 1; way += 2) {
            for (int j = 0; j < up.count; j++) {
                for (int i = 0; i < along.count; i++) {
                    all.add(sheet(alongZ, new Vec3(along.at(i), up.at(j) - large, way * side), new Vec3(0.0, LEAN, way), new Vec3(0.0, 1.0, 0.0), along.size, up.size));
                }
                for (int i = 0; i < ends.count; i++) {
                    all.add(sheet(alongZ, new Vec3(way * end, up.at(j) - large, ends.at(i)), new Vec3(way, LEAN, 0.0), new Vec3(0.0, 1.0, 0.0), ends.size, up.size));
                }
            }
            for (int j = 0; j < across.count; j++) {
                for (int i = 0; i < along.count; i++) {
                    all.add(sheet(alongZ, new Vec3(along.at(i), way * flat - large, across.at(j)), new Vec3(0.0, way, 0.0), new Vec3(0.0, 0.0, 1.0), along.size, across.size));
                }
            }
        }
        return List.copyOf(all);
    }

    /** @param out and `upwards` for a ship along x */
    private static Sheet sheet(boolean alongZ, Vec3 middle, Vec3 out, Vec3 upwards, double width, double height) {
        Vec3 away = turned(alongZ, out).normalize();
        Vec3 about = turned(alongZ, upwards);
        Vec3 up = about.subtract(away.scale(about.dot(away))).normalize();
        double cut = CUT * Math.min(width / WIDE, height / HIGH);
        double x = width / 2.0;
        double y = height / 2.0;
        double[][] corners = {{x, cut - y}, {x, y - cut}, {x - cut, y}, {cut - x, y}, {-x, y - cut}, {-x, cut - y}, {cut - x, -y}, {x - cut, -y}};
        return Sheet.of(turned(alongZ, middle), up.cross(away), up, away, corners);
    }

    private static Vec3 turned(boolean alongZ, Vec3 v) {
        return alongZ ? new Vec3(-v.z, v.y, v.x) : v;
    }
}
