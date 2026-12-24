package dev.projectneutron.neutron.module;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** A box with any turn: its middle, half its sizes, and which way its three edges run. */
public record Turned(Vector3d middle, Vector3d half, Vector3d[] edges) {
    static Turned of(AABB box, Quaterniond turn, Vector3d pivot, Vector3d shift) {
        Vector3d middle = turn.transform(new Vector3d(box.getCenter().x, box.getCenter().y, box.getCenter().z).sub(pivot)).add(pivot).add(shift);
        return new Turned(middle, new Vector3d(box.getXsize() / 2, box.getYsize() / 2, box.getZsize() / 2),
            new Vector3d[] {turn.transform(new Vector3d(1, 0, 0)), turn.transform(new Vector3d(0, 1, 0)), turn.transform(new Vector3d(0, 0, 1))});
    }

    static Turned upright(AABB box) {
        return of(box, new Quaterniond(), new Vector3d(), new Vector3d());
    }

    double reach(Vector3d axis) {
        return half.x * Math.abs(axis.dot(edges[0])) + half.y * Math.abs(axis.dot(edges[1])) + half.z * Math.abs(axis.dot(edges[2]));
    }

    /** All directions that can part two boxes, each one block long. */
    List<Vector3d> partings(Turned other) {
        List<Vector3d> all = new ArrayList<>(15);
        for (int i = 0; i < 15; i++) {
            Vector3d axis = i < 3 ? new Vector3d(edges[i]) : i < 6 ? new Vector3d(other.edges[i - 3]) : new Vector3d(edges[(i - 6) / 3]).cross(other.edges[(i - 6) % 3]);
            if (axis.lengthSquared() > 1e-6) {
                all.add(axis.normalize());
            }
        }
        return all;
    }

    /** Whether two boxes share more than a touch: none of the fifteen directions that can part two boxes does. */
    public boolean cuts(Turned other, double play) {
        Vector3d between = new Vector3d(other.middle).sub(middle);
        for (int i = 0; i < 15; i++) {
            Vector3d axis = i < 3 ? new Vector3d(edges[i]) : i < 6 ? new Vector3d(other.edges[i - 3]) : new Vector3d(edges[(i - 6) / 3]).cross(other.edges[(i - 6) % 3]);
            if (axis.lengthSquared() > 1e-9 && Math.abs(between.dot(axis.normalize())) >= reach(axis) + other.reach(axis) - play) {
                return false;
            }
        }
        return true;
    }

    public boolean holds(double x, double y, double z) {
        Vector3d from = new Vector3d(x, y, z).sub(middle);
        return Math.abs(from.dot(edges[0])) <= half.x && Math.abs(from.dot(edges[1])) <= half.y && Math.abs(from.dot(edges[2])) <= half.z;
    }

    public AABB around() {
        double x = reach(new Vector3d(1, 0, 0)), y = reach(new Vector3d(0, 1, 0)), z = reach(new Vector3d(0, 0, 1));
        return new AABB(middle.x - x, middle.y - y, middle.z - z, middle.x + x, middle.y + y, middle.z + z);
    }

    static Vector3d step(Direction way) {
        return new Vector3d(way.getStepX(), way.getStepY(), way.getStepZ());
    }
}
