package dev.projectneutron.neutron.client;

import net.minecraft.world.phys.Vec3;

/**
 * What a blow does to a shield, for the shields of all peoples. It spreads from the place of the hit as a true circle: what counts is the
 * straight distance in blocks, so in every direction it is equally fast. How heavy the blow was, from 0 to 1, says how broad it is and
 * how far it runs; its force, see {@link dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit#force}, how bright. The graphics card has the same in {@code wave.glsl}.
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
    /** How strong the ring is that a great blossom leaves. */
    static final float RUNS_ON = 0.75f;

    private ShieldWave() {}

    /** Which of too many hits is not shown: the one with the least of this. A strong one stays as long as its wave runs, and so does the one that broke the shield. */
    static float worth(float blow, float force, float age, boolean broke) {
        float left = Math.max(0.0f, 1.0f - age / lasts(blow));
        return left == 0.0f ? 0.0f : broke ? 3.0f + left : force >= HEAVY ? 1.0f + force + 0.01f * left : (0.35f + 0.65f * force) * left;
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

    /** How heavy, how strong and how old, in one number, as the shader reads it; below 0 there is none. */
    static float told(float blow, float force, float age) {
        return age < 0.0f || age >= lasts(blow) ? -1.0f : 16.0f * (64 * Math.round(force * 63.0f) + Math.round(blow * 63.0f)) + Math.min(age, 15.9f);
    }

    /** How dense its light is so far from the hit; plainer than on the graphics card. @param least it is at least so wide */
    static double at(float blow, float force, float age, double away, double least) {
        double front = speed(blow) * age;
        double left = (0.35 + 0.65 * force) * left(blow, (float) front);
        double wide = Math.max(least, wide(blow) * (1.0 + 0.5 * front / reach(blow)));
        return left * hill((away - front) / wide);
    }

    /** How much all of the shield glows from a strong hit. Of several only the most counts, or they would make it white. */
    static double whole(float force, float age) {
        return 0.13 * smooth(0.55, 1.0, force) * Math.exp(-2.5 * age);
    }

    /** How far a blossom has opened there, as a part of how far a ring would have run. It is turned by its place, so that all see the same one. */
    static double petal(Vec3 half, Vec3 hit, Vec3 place, float petals, float blow) {
        Vec3 out = hit.multiply(1.0 / (half.x * half.x), 1.0 / (half.y * half.y), 1.0 / (half.z * half.z)).normalize();
        Vec3 side = (Math.abs(out.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0)).cross(out).normalize();
        Vec3 way = place.subtract(hit);
        double turn = 0.5 * petals * (Math.atan2(way.dot(side), way.dot(out.cross(side))) + hit.dot(new Vec3(0.37, 0.61, 0.83)));
        double notch = 0.28 + 0.12 * blow;
        return 1.0 - notch + notch * Math.pow(Math.abs(Math.cos(turn)), 0.55);
    }

    /** How dense the light of a blossom is there, which the coarse net of {@link ShieldByHand} and of the shader turns into a haze: full of it up to its edge, and a great one is gone while it still is a flower. @param away as far as it is, or farther where the petals reach less far; @param least as long as it is smaller than that, it is a full spot of that size, or it would lie unseen between the places that are drawn */
    static double blossom(float blow, float force, float age, double away, double least) {
        double front = speed(blow) * age;
        double share = Math.min(1.0, front / (reach(blow) * (1.0 - 0.6 * smooth(0.34, 0.95, blow))));
        double full = away / Math.max(front, least);
        double open = Math.min(1.0, front / least);
        return (0.35 + 0.65 * force) * Math.pow(1.0 - share * share, 1.2) * 0.72 * (1.0 - open + open * Math.pow(smooth(0.05, 0.82, full), 1.4)) * (1.0 - smooth(0.94, 1.02, full));
    }

    /** The thin ring that runs on from a great blossom as its petals fade, as far as any wave of its weight. @param away as far as it is, whatever the petals; @param least it is at least so wide */
    static double runsOn(float blow, float force, float age, double away, double least) {
        double front = speed(blow) * age;
        double share = Math.min(1.0, front / (reach(blow) * (1.0 - 0.6 * smooth(0.34, 0.95, blow))));
        return RUNS_ON * smooth(0.5, 0.9, blow) * smooth(0.4, 0.85, share) * (0.35 + 0.65 * force) * left(blow, (float) front) * hill((away - front) / Math.max(least, 0.45 * wide(blow)));
    }

    static double hill(double x) {
        return Math.exp(-x * x);
    }

    static double smooth(double from, double to, double x) {
        double share = Math.clamp((x - from) / (to - from), 0.0, 1.0);
        return share * share * (3.0 - 2.0 * share);
    }
}
