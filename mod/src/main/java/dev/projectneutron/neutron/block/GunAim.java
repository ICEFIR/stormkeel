package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.sim.GunTuning;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Where a gun points, in degrees: to the side of its front, to the right as seen from behind it, and up from the horizon.
 */
public record GunAim(float side, float up) {
    public static final GunAim AHEAD = new GunAim(0.0f, 0.0f);

    /** @param front Minecraft's angle for where the gun faces */
    static GunAim at(Vec3 direction, float front) {
        double yaw = Math.toDegrees(Math.atan2(-direction.x, direction.z));
        double up = Math.toDegrees(Math.atan2(direction.y, direction.horizontalDistance()));
        return new GunAim(Mth.wrapDegrees((float) yaw - front), (float) up);
    }

    Vec3 direction(float front) {
        return Vec3.directionFromRotation(-up, front + side);
    }

    /**
     * One tick nearer to where it shall point, no farther than it can turn. It never turns through what lies behind it, but
     * goes the long way round.
     */
    GunAim towards(GunAim wanted, GunTuning gun) {
        return new GunAim(
            Mth.approach(side, Mth.clamp(wanted.side, -gun.traverse(), gun.traverse()), gun.turnPerTick()),
            Mth.approach(up, Mth.clamp(wanted.up, gun.lowest(), gun.highest()), gun.turnPerTick())
        );
    }
}
