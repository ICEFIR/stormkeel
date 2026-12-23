package dev.projectneutron.ships;

import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

/**
 * For tests only: a motion that is known in advance, 15 m/s along +X while yaw and pitch each swing 25 degrees either way.
 * With it a test can say where a ship must be. Ships in the game are moved by the engine.
 */
public record FixedPath(Vec3 start, long startTick, Vec3 pivot, double speed, double swing) implements ShipMotion {
    public static final double METRES_PER_TICK = 15.0 / 20.0;
    public static final double MAX_ANGLE = Math.toRadians(25);
    private static final double YAW_PERIOD = 200;
    private static final double PITCH_PERIOD = 140;

    /** A new ship that sets off at once. */
    public static ServerShip launch(ResourceKey<Level> world, Vec3 start, Vec3i size) {
        return launch(world, start, size, METRES_PER_TICK, MAX_ANGLE);
    }

    public static ServerShip launch(ResourceKey<Level> world, Vec3 start, Vec3i size, double speed, double swing) {
        ServerShip ship = ServerShips.get().create(world, start, size);
        ship.motion = new FixedPath(start, ship.tick(), ship.pose().pivot(), speed, swing);
        return ship;
    }

    @Override
    public ShipPose poseAt(long tick) {
        double t = tick - startTick;
        double yaw = swing * Math.sin(2 * Math.PI * t / YAW_PERIOD);
        double pitch = swing * Math.sin(2 * Math.PI * t / PITCH_PERIOD);
        return new ShipPose(start.add(speed * t, 0, 0), new Quaterniond().rotateY(yaw).rotateZ(pitch), pivot);
    }
}
