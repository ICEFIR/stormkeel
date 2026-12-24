package dev.projectneutron.neutron.client;

/**
 * What a blow does to a shield, for the shields of all peoples. It spreads from the place of the hit as a true circle: what counts is the
 * straight distance in blocks, so in every direction it is equally fast. How heavy the blow was, from 0 to 1, says how bright and broad it
 * is and how far it runs. The graphics card has the same in {@code wave.glsl}.
 */
final class ShieldWave {
    /** Blocks in a second, and how much more for the heaviest. */
    static final float SPEED = 60.0f;
    static final float FASTER = 0.35f;
    /** Blocks that the lightest runs; the heaviest runs e to the power of {@link #FARTHER} times as far. */
    static final float LEAST_REACH = 10.0f;
    static final float FARTHER = 3.4f;
    static final float LEAST_WIDE = 1.0f;
    static final float WIDER = 5.0f;
    /** Seconds that the last of its light needs. */
    private static final float RESTS = 0.7f;

    private ShieldWave() {}

    static float speed(float blow) {
        return SPEED * (1.0f + FASTER * blow * blow);
    }

    static float reach(float blow) {
        return LEAST_REACH * (float) Math.exp(FARTHER * blow);
    }

    static float wide(float blow) {
        return LEAST_WIDE + WIDER * blow;
    }

    /** Seconds until nothing of it is left. */
    static float lasts(float blow) {
        return reach(blow) / speed(blow) + RESTS;
    }

    /** Place and age in one number, as the shader reads it; below 0 there is none. */
    static float told(float blow, float age) {
        return age < 0.0f || age >= lasts(blow) ? -1.0f : 16.0f * Math.round(blow * 63.0f) + Math.min(age, 15.9f);
    }

    /** How dense its light is so far from the hit; plainer than on the graphics card. @param least it is at least so wide */
    static double at(float blow, float age, double away, double least) {
        double front = speed(blow) * age;
        double left = (0.35 + 0.65 * blow) * (1.0 - smooth(0.35, 1.0, front / reach(blow)));
        double wide = Math.max(least, wide(blow) * (1.0 + 0.5 * front / reach(blow)));
        return left * hill((away - front) / wide) + 0.13 * smooth(0.55, 1.0, blow) * Math.exp(-2.5 * age);
    }

    static double hill(double x) {
        return Math.exp(-x * x);
    }

    static double smooth(double from, double to, double x) {
        double share = Math.clamp((x - from) / (to - from), 0.0, 1.0);
        return share * share * (3.0 - 2.0 * share);
    }
}
