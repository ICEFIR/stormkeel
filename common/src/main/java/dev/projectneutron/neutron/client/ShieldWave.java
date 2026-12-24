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
    /** Blocks that the lightest runs, and how many more the heaviest. An arrow, a gun of 100 mm and one of 800 are three clear steps: 20, 50 and 270. */
    static final float LEAST_REACH = 4.0f;
    static final float FARTHER = 285.0f;
    static final float STEPS = 1.65f;
    static final float LEAST_WIDE = 1.0f;
    static final float WIDER = 5.0f;
    /** Seconds that the last of its light needs. */
    private static final float RESTS = 0.7f;

    /** From this on a blow is a heavy one, which small ones never hide. */
    private static final float HEAVY = 0.45f;
    /** So much weaker is the second front of the heaviest. */
    static final float SECOND = 0.55f;

    private ShieldWave() {}

    /** Which of too many hits is not shown: the one with the least of this. A heavy one stays as long as its wave runs, and so does the one that broke the shield. */
    static float worth(float blow, float age, boolean broke) {
        float left = Math.max(0.0f, 1.0f - age / lasts(blow));
        return left == 0.0f ? 0.0f : broke ? 3.0f + left : blow >= HEAVY ? 1.0f + blow + 0.01f * left : (0.35f + 0.65f * blow) * left;
    }

    /** So many blocks the second front runs behind the first. */
    static float behind(float blow) {
        return 9.0f + 17.0f * blow;
    }

    /** How strong the second front is beside the first; 0 for all but heavy blows. */
    static float second(float blow) {
        return SECOND * (float) smooth(0.5, 0.9, blow);
    }

    /** How much light is left of it after so many blocks, from 1 to 0. It fades from the start, faster on its way, and dies away softly. */
    static float left(float blow, float away) {
        float share = Math.min(1.0f, away / reach(blow));
        return (float) Math.pow(1.0f - share * share, 1.5);
    }

    static float speed(float blow) {
        return SPEED * (1.0f + FASTER * blow * blow);
    }

    static float reach(float blow) {
        return LEAST_REACH + FARTHER * (float) Math.pow(blow, STEPS);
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
        double left = (0.35 + 0.65 * blow) * left(blow, (float) front);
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
