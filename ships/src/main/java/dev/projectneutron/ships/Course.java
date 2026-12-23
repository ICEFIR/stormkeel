package dev.projectneutron.ships;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** What the helm asks of a ship: a velocity in the world and an attitude. The engine finds the forces, within the ship's limits. */
public interface Course {
    /** @param velocity metres per second */
    record Wish(Vec3 velocity, Quaterniond facing) {}

    /** @param seconds since this course was set */
    Wish at(double seconds);

    /** Straight on with this velocity and attitude. */
    static Course fly(Vec3 velocity, Quaterniond facing) {
        Wish wish = new Wish(velocity, facing);
        return seconds -> wish;
    }

    /** Comes to rest, level, with the bow where it points now. */
    static Course hover(Quaterniond now) {
        Vector3d ahead = now.transform(new Vector3d(0, 0, -1));
        return fly(Vec3.ZERO, new Quaterniond().rotateY(Math.atan2(-ahead.x, -ahead.z)));
    }
}
