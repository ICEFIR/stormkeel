package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the sheets of light of a dwarven ship stand: a row along each side, some before bow and stern, and some flat above and below.
 * One rule for every ship. Only her length, width and height at rest count; a longer ship has larger sheets, not more of them.
 */
public final class ShieldSheets {
    public static final double GAP = 4.0;
    /** The ship for which the sheets were drawn first, and theirs. All others follow from her. */
    private static final double LENGTH = 169.0;
    private static final double WIDE = 44.0;
    private static final double HIGH = 52.0;
    /** The sheets that stand lean outwards by so much. */
    private static final double LEAN = Math.tan(Math.toRadians(5.0));

    /** @param middle from the middle of the ship, along her axes as the three directions; `out` is away from her */
    public record Sheet(Vec3 middle, Vec3 right, Vec3 up, Vec3 out, double width, double height) {}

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

    private ShieldSheets() {}

    /** @param half half her length along each axis */
    public static List<Sheet> round(Vec3 half) {
        boolean alongZ = half.z > half.x;
        double length = Math.max(half.x, half.z);
        double width = Math.min(half.x, half.z);
        double large = Math.min(1.0, 2.0 * length / LENGTH);
        double grow = Math.max(1.0, 2.0 * length / LENGTH);
        double side = width + 5.0 + 8.0 * large;
        Row along = Row.of(2.0 * length + 19.0 * large, WIDE * grow);
        Row up = Row.of(2.0 * half.y + 5.0 * large, HIGH * grow);
        Row across = Row.of(2.0 * side + 10.0 * large, HIGH * grow);
        Row ends = Row.of(2.0 * side - 6.0 * large, WIDE * grow);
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
        return new Sheet(turned(alongZ, middle), up.cross(away), up, away, width, height);
    }

    private static Vec3 turned(boolean alongZ, Vec3 v) {
        return alongZ ? new Vec3(-v.z, v.y, v.x) : v;
    }
}
