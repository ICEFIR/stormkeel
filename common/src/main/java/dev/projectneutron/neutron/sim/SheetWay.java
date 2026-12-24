package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec2;

/**
 * How one sheet of light moves until something else is told of it, as in Rust ({@code shield_sheets.rs}). So the server and the players
 * know where it is without being told in every tick.
 *
 * @param now     how far it is from its place, along its width and height; `goal` where it is to be
 * @param hurries to a shot, which may also be back at its place. Else it glides home
 */
public record SheetWay(Vec2 now, Vec2 goal, boolean hurries) {
    public static final SheetWay REST = new SheetWay(Vec2.ZERO, Vec2.ZERO, false);
    /** So far it is pushed in a tick, and so far it goes home at most. */
    public static final float FAST = 1.0f;
    private static final float SOFT = 0.25f;

    public boolean isAtRest() {
        return now.equals(Vec2.ZERO) && goal.equals(Vec2.ZERO);
    }

    public SheetWay after(float ticks) {
        Vec2 way = goal.add(now.negated());
        float left = way.length();
        if (left == 0.0f) {
            return this;
        }
        float step = hurries ? FAST * ticks : home(left, ticks);
        return new SheetWay(step >= left ? goal : now.add(way.scale(step / left)), goal, hurries);
    }

    /** In steps of at most a tick, as it grows slower on its way. */
    private static float home(float left, float ticks) {
        float gone = 0.0f;
        for (float rest = ticks; rest > 0.0f && gone < left; rest -= 1.0f) {
            gone += Math.min(1.0f, rest) * Math.min(SOFT, 0.12f * (left - gone) + 0.02f);
        }
        return gone;
    }
}
