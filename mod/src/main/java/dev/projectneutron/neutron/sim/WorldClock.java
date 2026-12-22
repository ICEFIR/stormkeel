package dev.projectneutron.neutron.sim;

/**
 * Moves the living world (trade, wars, Strain) by one hour for every hour the server is played.
 *
 * It counts the server's own ticks and never looks at real time: a slow server has a slow world, and a paused or frozen
 * game has none. It counts in hundredths of a tick, so that the speed is a percentage and nothing is rounded.
 */
final class WorldClock {
    static final int TICKS_PER_HOUR = 60 * 60 * 20;
    static final long FULL_HOUR = 100L * TICKS_PER_HOUR;
    /** A hundred hours of the world for one played: still far less than one for each tick. */
    static final int MAX_SPEED_PERCENT = 10_000;

    private long progress;

    /** How far the next hour is, from 0 to just below {@link #FULL_HOUR}. */
    long progress() {
        return progress;
    }

    static boolean isPossible(long progress) {
        return progress >= 0 && progress < FULL_HOUR;
    }

    void set(long saved) {
        if (!isPossible(saved)) {
            throw new IllegalArgumentException("a world clock cannot stand at " + saved);
        }
        progress = saved;
    }

    /** One tick with somebody on the server. Returns whether an hour of the world has passed with it. */
    boolean tick(int speedPercent) {
        int step = Math.clamp(speedPercent, 0, MAX_SPEED_PERCENT);
        if (progress + step < FULL_HOUR) {
            progress += step;
            return false;
        }
        progress += step - FULL_HOUR;
        return true;
    }
}
