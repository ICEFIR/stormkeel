package dev.projectneutron.neutron.client.look;

import net.minecraft.util.Mth;
import org.joml.Vector3f;

/**
 * The colours of a clear sky, by how high the sun stands: the clock says nothing, for a blue hour with the sun in sight would be wrong.
 *
 * @param high     overhead
 * @param towards  low over the horizon right where the sun stands, and {@code opposite}: on the other side. Sunbeams have the first one too
 * @param reaches  the sine of the height at which the low colour towards the sun has gone over into the high one
 * @param belt     how strong the pale rose belt opposite the sun is, 0 to 1
 */
record SkyTable(Vector3f high, Vector3f towards, Vector3f opposite, float reaches, float belt) {
    /** The sun's height in degrees, then red, green and blue of high, towards and opposite, the height in degrees where low goes over into high, the belt. */
    private static final float[][] EVENING = {
        {45.0f, 0.27f, 0.485f, 0.865f, 0.66f, 0.795f, 0.95f, 0.66f, 0.795f, 0.95f, 33.0f, 0.0f},
        {20.0f, 0.28f, 0.48f, 0.845f, 0.77f, 0.81f, 0.875f, 0.65f, 0.77f, 0.925f, 33.0f, 0.0f},
        {12.0f, 0.32f, 0.45f, 0.74f, 0.909f, 0.776f, 0.58f, 0.63f, 0.71f, 0.83f, 33.0f, 0.35f},
        {7.0f, 0.3f, 0.36f, 0.6f, 0.949f, 0.694f, 0.396f, 0.56f, 0.62f, 0.74f, 33.0f, 1.0f},
        {2.0f, 0.24f, 0.3f, 0.55f, 0.958f, 0.615f, 0.34f, 0.47f, 0.54f, 0.69f, 24.0f, 1.0f},
        {-2.0f, 0.17f, 0.23f, 0.47f, 0.901f, 0.524f, 0.33f, 0.36f, 0.44f, 0.61f, 20.0f, 0.8f},
        {-5.0f, 0.12f, 0.17f, 0.38f, 0.768f, 0.459f, 0.36f, 0.25f, 0.33f, 0.51f, 16.0f, 0.35f},
        {-9.0f, 0.075f, 0.11f, 0.27f, 0.36f, 0.31f, 0.38f, 0.14f, 0.2f, 0.35f, 13.0f, 0.0f},
        {-14.0f, 0.065f, 0.095f, 0.235f, 0.16f, 0.19f, 0.32f, 0.135f, 0.185f, 0.325f, 24.0f, 0.0f},
        {-20.0f, 0.058f, 0.085f, 0.21f, 0.125f, 0.17f, 0.305f, 0.125f, 0.17f, 0.305f, 33.0f, 0.0f},
    };
    /** Paler and cooler. By day and deep in the night both are the same, so that they can take turns there. */
    private static final float[][] MORNING = {
        {45.0f, 0.27f, 0.485f, 0.865f, 0.66f, 0.795f, 0.95f, 0.66f, 0.795f, 0.95f, 33.0f, 0.0f},
        {20.0f, 0.28f, 0.48f, 0.845f, 0.77f, 0.81f, 0.875f, 0.65f, 0.77f, 0.925f, 33.0f, 0.0f},
        {12.0f, 0.34f, 0.5f, 0.79f, 0.86f, 0.8f, 0.74f, 0.66f, 0.75f, 0.86f, 33.0f, 0.35f},
        {7.0f, 0.36f, 0.48f, 0.74f, 0.9f, 0.76f, 0.68f, 0.6f, 0.68f, 0.8f, 28.0f, 0.8f},
        {2.0f, 0.31f, 0.42f, 0.68f, 0.9f, 0.69f, 0.63f, 0.51f, 0.6f, 0.75f, 20.0f, 0.9f},
        {-2.0f, 0.21f, 0.29f, 0.53f, 0.8f, 0.58f, 0.58f, 0.39f, 0.48f, 0.65f, 19.0f, 0.7f},
        {-5.0f, 0.14f, 0.2f, 0.42f, 0.62f, 0.47f, 0.53f, 0.27f, 0.36f, 0.54f, 15.0f, 0.3f},
        {-9.0f, 0.075f, 0.11f, 0.27f, 0.36f, 0.31f, 0.38f, 0.14f, 0.2f, 0.35f, 13.0f, 0.0f},
        {-14.0f, 0.065f, 0.095f, 0.235f, 0.16f, 0.19f, 0.32f, 0.135f, 0.185f, 0.325f, 24.0f, 0.0f},
        {-20.0f, 0.058f, 0.085f, 0.21f, 0.125f, 0.17f, 0.305f, 0.125f, 0.17f, 0.305f, 33.0f, 0.0f},
    };

    /** @param sun the sine of its height above the horizon */
    static SkyTable at(float sun, boolean isMorning) {
        float[][] rows = isMorning ? MORNING : EVENING;
        float degrees = (float) Math.toDegrees(Math.asin(Mth.clamp(sun, -1.0f, 1.0f)));
        int next = 1;
        while (next < rows.length - 1 && degrees < rows[next][0]) {
            next++;
        }
        float[] from = rows[next - 1], to = rows[next], now = new float[from.length];
        float share = Mth.clamp((degrees - from[0]) / (to[0] - from[0]), 0.0f, 1.0f);
        for (int i = 0; i < now.length; i++) {
            now[i] = Mth.lerp(share, from[i], to[i]);
        }
        return new SkyTable(new Vector3f(now[1], now[2], now[3]), new Vector3f(now[4], now[5], now[6]), new Vector3f(now[7], now[8], now[9]), Mth.sin(now[10] * Mth.DEG_TO_RAD), now[11]);
    }
}
