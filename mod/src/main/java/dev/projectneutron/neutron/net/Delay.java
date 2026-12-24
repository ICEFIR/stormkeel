package dev.projectneutron.neutron.net;

import net.minecraft.server.network.ServerCommonPacketListenerImpl;

/**
 * How far away a player is, in milliseconds there and back. The game measures it every 15 seconds and counts each time only a quarter, beginning at
 * nothing, so for a minute it takes everybody for much nearer than they are. This is our own mean of the same answers, and the game's number stays
 * as it is: all of the first counts, half of the second, a third of the third, and from then on a quarter as in the game.
 */
public record Delay(int answers, float ms) {
    public static final Delay UNKNOWN = new Delay(0, 0);
    private static final int MOST = 4;

    /** Every connection keeps its own, so it is gone with it. */
    public interface Kept {
        Delay neutron$delay();
    }

    /** {@link #UNKNOWN} before the first answer. */
    public static Delay of(ServerCommonPacketListenerImpl connection) {
        return ((Kept) connection).neutron$delay();
    }

    public Delay and(int answer) {
        int all = Math.min(answers + 1, MOST);
        return new Delay(all, ms + (answer - ms) / all);
    }
}
