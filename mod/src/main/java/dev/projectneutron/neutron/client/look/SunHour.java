package dev.projectneutron.neutron.client.look;

import net.minecraft.util.Mth;
import org.joml.Vector3f;

/**
 * What the hour does to the light.
 *
 * @param way   to the sun in the world, at night to the moon; a new one for every hour asked for, so it may be turned in place
 * @param low   1 with the sun at the horizon, 0 high in the sky and deep in the night
 * @param night 1 at night
 * @param glow  how strongly the glow round lights shows
 */
record SunHour(Vector3f way, float low, float night, float glow) {
    /** By day a lamp has to stand up to the sun. */
    private static final float GLOW_BY_DAY = 0.35f;
    /** The game's sun runs exactly overhead, so shadows would fall under things and no wall to the north or south would ever get sun. */
    static final float TOWARDS_SOUTH = 30.0f * Mth.DEG_TO_RAD;

    /** @param sunAngle the game's: 0 at noon, then growing */
    static SunHour of(float sunAngle) {
        float height = Mth.cos(sunAngle);
        float day = smooth(0.1f, 0.6f, height);
        float night = 1.0f - smooth(-0.1f, 0.1f, height);
        float afterglow = smooth(-0.4f, -0.1f, height);
        // The change from sun to moon is a jump, so it happens at the horizon: night is 0.5 there, and sun.glsl lets neither shine.
        float up = height >= 0.0f ? 1.0f : -1.0f;
        Vector3f way = new Vector3f(-Mth.sin(sunAngle), height * Mth.cos(TOWARDS_SOUTH), height * Mth.sin(TOWARDS_SOUTH)).mul(up);
        return new SunHour(way, (1.0f - day) * afterglow, night, Mth.lerp(day, 1.0f, GLOW_BY_DAY));
    }

    /** 0 below {@code from}, 1 above {@code to}, and no corner in between. */
    private static float smooth(float from, float to, float value) {
        float t = Mth.clamp((value - from) / (to - from), 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }
}
