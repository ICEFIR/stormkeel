package dev.projectneutron.neutron.module;

/**
 * How the blades move, from the ticks that have passed: a small breath in which they barely stir, quick through the middle, and a
 * long soft end. Opening, they stir at once and go a little too far before they settle. Shutting, they do neither: behind them may be
 * something they have not looked for, and at the end there is the hull.
 */
public record Swing(double from, double goal, int ticks) {
    /** Ticks of the breath. The blades give up their bodies in them. */
    public static final int BREATH = 8;
    private static final int TRAVEL = 28;
    /** How far they stir in the breath, as a share of the whole way; they look ahead further than that before it. */
    static final double STIR = 0.02;
    private static final double SETTLE = 0.02;

    public Swing(double from, double goal) {
        this(from, goal, BREATH + Math.max(6, (int) Math.ceil(TRAVEL * Math.abs(goal - from))));
    }

    /** Where a swing must begin to be here once its breath is over. */
    static double setOut(double here, double goal) {
        return goal > here ? Math.max(0, (here - goal * STIR) / (1 - STIR)) : here;
    }

    /** How far open after so many ticks: 0 shut, 1 open. */
    public double at(double passed) {
        double way = goal - from, start = Math.max(0, way) * STIR;
        if (passed <= BREATH) {
            return from + start * Math.max(0, passed / BREATH);
        }
        double u = Math.min(1, (passed - BREATH) / (ticks - BREATH));
        double v = 1 - Math.pow(1 - u, 1.7), gone = v * v * (3 - 2 * v);
        double over = way > 0 && u > 0.55 ? SETTLE * way * Math.sin(Math.PI * (u - 0.55) / 0.45) : 0;
        return from + start + (way - start) * gone + over;
    }
}
