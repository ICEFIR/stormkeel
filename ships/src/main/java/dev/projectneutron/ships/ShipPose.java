package dev.projectneutron.ships;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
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
    public static final StreamCodec<RegistryFriendlyByteBuf, ShipPose> STREAM_CODEC = StreamCodec.of(
        (buf, pose) -> {
            buf.writeVec3(pose.position);
            buf.writeDouble(pose.rotation.x).writeDouble(pose.rotation.y).writeDouble(pose.rotation.z).writeDouble(pose.rotation.w);
            buf.writeVec3(pose.pivot);
        },
        buf -> new ShipPose(
            buf.readVec3(),
            new Quaterniond(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble()),
            buf.readVec3()
        )
    );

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

    public static ShipPose lerp(ShipPose from, ShipPose to, double t) {
        return new ShipPose(from.position.lerp(to.position, t), from.rotation.slerp(to.rotation, t, new Quaterniond()), to.pivot);
    }
}
