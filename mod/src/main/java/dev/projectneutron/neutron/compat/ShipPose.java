package dev.projectneutron.neutron.compat;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Rigid transform from host-level coordinates to the drawn world.
 *
 * @param position world position of the pivot
 * @param rotation ship to world rotation
 * @param pivot    host-level position the ship rotates around
 */
public record ShipPose(Vec3 position, Quaterniond rotation, Vec3 pivot) {
    public Vec3 toWorld(Vec3 host) {
        return directionToWorld(host.subtract(pivot)).add(position);
    }

    public Vec3 toHost(Vec3 world) {
        return directionToHost(world.subtract(position)).add(pivot);
    }

    public Vec3 directionToWorld(Vec3 host) {
        Vector3d v = rotation.transform(new Vector3d(host.x, host.y, host.z));
        return new Vec3(v.x, v.y, v.z);
    }

    public Vec3 directionToHost(Vec3 world) {
        Vector3d v = rotation.transformInverse(new Vector3d(world.x, world.y, world.z));
        return new Vec3(v.x, v.y, v.z);
    }

    /** Ship heading in Minecraft degrees: add it to a host yaw to get a world yaw. */
    public float yawDegrees() {
        Vec3 forward = directionToWorld(new Vec3(1, 0, 0));
        return (float) (Mth.atan2(forward.z, forward.x) * Mth.RAD_TO_DEG);
    }

    /**
     * Between two poses with the same pivot, the short way round. A turn of half a circle has two short ways: the signs of the
     * two rotations tell which, so a rounding error must not change it, as it does in a plain slerp.
     */
    public static ShipPose lerp(ShipPose from, ShipPose to, double t) {
        Quaterniond turn = to.rotation.mul(from.rotation.conjugate(new Quaterniond()), new Quaterniond());
        if (turn.w < -1.0e-9) {
            turn.set(-turn.x, -turn.y, -turn.z, -turn.w);
        }
        double length = Math.sqrt(turn.x * turn.x + turn.y * turn.y + turn.z * turn.z);
        double angle = 2.0 * Math.atan2(length, turn.w);
        Quaterniond rotation = length == 0.0 ? new Quaterniond() : new Quaterniond().rotationAxis(angle * t, turn.x / length, turn.y / length, turn.z / length);
        return new ShipPose(from.position.lerp(to.position, t), rotation.mul(from.rotation), to.pivot);
    }
}
