package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * The boxes of the ships that reach beyond the land one sees. The finished picture does not say what is a ship, and only land may end at the view
 * distance: a ship fades by the air alone.
 */
final class ShipBoxes {
    /** As in {@code gone.glsl}. */
    static final int MOST = 8;
    /** Barrels, wings and the like stand out of her blocks. */
    private static final double MORE = 8.0;

    private ShipBoxes() {}

    /**
     * @param eye  the watcher in the world
     * @param view from the world, seen from the eye, into the camera's space
     * @param from so far away, in blocks, land begins to fade
     * @return for each ship the way from the camera's space into her box, which goes from 0 to 1 in all directions; the nearest first
     */
    static List<Matrix4f> beyond(List<SubLevelAdapter.DrawnShip> ships, Vec3 eye, Matrix4f view, double from) {
        record Found(double near, Matrix4f way) {}
        List<Found> found = new ArrayList<>();
        Matrix4f back = new Matrix4f(view).invert();
        for (SubLevelAdapter.DrawnShip ship : ships) {
            AABB box = AABB.encapsulatingFullBlocks(ship.low(), ship.high()).inflate(MORE);
            Matrix4f way = new Matrix4f().scale(1.0f / (float) box.getXsize(), 1.0f / (float) box.getYsize(), 1.0f / (float) box.getZsize()).mul(into(ship, eye, box));
            Matrix4f out = new Matrix4f(way).invert();
            double far = 0.0;
            for (int corner = 0; corner < 8; corner++) {
                Vector3f at = out.transformPosition(new Vector3f(corner & 1, corner >> 1 & 1, corner >> 2));
                far = Math.max(far, Math.max(Math.hypot(at.x, at.z), Math.abs(at.y)));
            }
            if (far > from) {
                found.add(new Found(box.distanceToSqr(ship.aboard().apply(eye)), way.mul(back)));   // 0 for her the watcher stands on
            }
        }
        return found.stream().sorted(Comparator.comparingDouble(Found::near)).limit(MOST).map(Found::way).toList();
    }

    /** From the world, seen from the eye, to where she is stored, counted from the low corner of her box: she lies millions of blocks away. */
    private static Matrix4f into(SubLevelAdapter.DrawnShip ship, Vec3 eye, AABB box) {
        Vec3 start = ship.aboard().apply(eye), x = ship.aboard().apply(eye.add(1, 0, 0)).subtract(start), y = ship.aboard().apply(eye.add(0, 1, 0)).subtract(start), z = ship.aboard().apply(eye.add(0, 0, 1)).subtract(start);
        return new Matrix4f((float) x.x, (float) x.y, (float) x.z, 0.0f, (float) y.x, (float) y.y, (float) y.z, 0.0f, (float) z.x, (float) z.y, (float) z.z, 0.0f,
            (float) (start.x - box.minX), (float) (start.y - box.minY), (float) (start.z - box.minZ), 1.0f);
    }
}
