package dev.projectneutron.neutron.net;

import net.minecraft.world.phys.Vec3;

/** How a shell flies, exactly as in {@code flights.rs}, so that a client need not be told where it is. */
public final class ShellFlight {
    private static final double TICK_SECONDS = 0.05;
    /** Blocks per second, each second. */
    private static final double GRAVITY = 9.81;
    private static final Vec3 FALL = new Vec3(0.0, -0.5 * GRAVITY * TICK_SECONDS * TICK_SECONDS, 0.0);

    private ShellFlight() {}

    /** The way it takes in one tick with this speed at its beginning. */
    public static Vec3 way(Vec3 speed) {
        return speed.scale(TICK_SECONDS).add(FALL);
    }

    /** Its speed when that tick is over. */
    public static Vec3 after(Vec3 speed) {
        return speed.add(0.0, -GRAVITY * TICK_SECONDS, 0.0);
    }

    /** With which speed it takes this way. */
    public static Vec3 speed(Vec3 way) {
        return way.subtract(FALL).scale(1.0 / TICK_SECONDS);
    }
}
