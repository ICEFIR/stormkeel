package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.ShieldPeople;

/**
 * How the shield of a people looks. All its numbers are here; its shape comes from the server.
 *
 * @param colour of its light, `pale` where it is strongest, `cold` as it breaks
 * @param rest   how dense it is inside while nothing happens; `rim` its edge by day and `rimAtNight` by night
 * @param wakes  seconds until it stands, and `breaks` until it is gone
 * @param trail  how much light the wave of a hit leaves behind it, from 0 to 1; below 0 it is a haze with a breath of so many petals instead. How far and how fast it runs is the same for all, see {@link ShieldWave}
 */
record ShieldStyle(float[] colour, float[] pale, float[] cold, float rest, float rim, float rimAtNight, float wakes, float breaks, float trail) {
    private static final ShieldStyle FAE = new ShieldStyle(rgb(0.62f, 0.95f, 1.0f), rgb(1.0f, 1.0f, 1.0f), rgb(0.62f, 0.95f, 1.0f), 0.022f, 0.63f, 0.32f, 1.2f, 1.1f, -5.0f);
    private static final ShieldStyle HUMAN = new ShieldStyle(rgb(1.0f, 0.70f, 0.17f), rgb(1.0f, 0.90f, 0.50f), rgb(0.95f, 0.20f, 0.07f), 0.010f, 0.34f, 0.20f, 1.2f, 1.1f, 1.0f);
    private static final ShieldStyle DWARF = new ShieldStyle(rgb(1.0f, 0.31f, 0.0f), rgb(1.0f, 0.78f, 0.36f), rgb(0.55f, 0.08f, 0.03f), 0.016f, 0.46f, 0.36f, 1.8f, 1.6f, 0.0f);
    private static final ShieldStyle[] PLAIN = {plain(0.22f, 0.88f, 1.0f), plain(1.0f, 0.80f, 0.22f), plain(0.76f, 0.32f, 1.0f), plain(1.0f, 0.54f, 0.16f), plain(0.20f, 0.92f, 0.52f)};

    /** @param crystal colours only a shield that no people made */
    static ShieldStyle of(ShieldPeople people, int crystal) {
        return switch (people) {
            case FAE -> FAE;
            case HUMAN -> HUMAN;
            case DWARF -> DWARF;
            case PLAIN -> PLAIN[Math.clamp(crystal, 0, PLAIN.length - 1)];
        };
    }

    /** The trail as this player wants to see it: whoever chose rings gets one without a trail in place of the haze. */
    float front() {
        return trail < 0.0f && ShieldOptions.chosen.faeHits().get() == FaeHits.RING ? 0.0f : trail;
    }

    private static ShieldStyle plain(float red, float green, float blue) {
        return new ShieldStyle(rgb(red, green, blue), rgb(1.0f, 1.0f, 1.0f), rgb(red, green, blue), 0.022f, 0.42f, 0.32f, 1.2f, 1.1f, 0.0f);
    }

    private static float[] rgb(float red, float green, float blue) {
        return new float[] {red, green, blue};
    }
}
