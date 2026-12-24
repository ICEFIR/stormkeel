package dev.projectneutron.neutron.net;

/**
 * How far away a player is. The game measures it every 15 seconds and counts each time only a quarter, beginning at nothing, so for a minute it
 * takes everybody for much nearer than they are. Here the first times count as a plain mean: all of the first, half of the second. From the
 * fourth on it is the game's own way.
 */
public final class Delay {
    /** So many times ours counts. */
    public static final int GAMES = 3;

    private Delay() {}

    /** What is known after one more time: `measured` were there before, `old` was known, and the game would take `games` now. */
    public static int after(int measured, int old, int games) {
        return measured >= GAMES ? games : (old * measured + games * 4 - old * 3) / (measured + 1);
    }
}
