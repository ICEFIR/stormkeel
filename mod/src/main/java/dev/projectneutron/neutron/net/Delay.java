package dev.projectneutron.neutron.net;

import com.google.common.collect.MapMaker;
import java.util.Map;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;

/**
 * How far away a player is, in milliseconds there and back. The game measures it every 15 seconds and counts each time only a quarter, beginning at
 * nothing, so for a minute it takes everybody for much nearer than they are. This is our own mean of the same answers, and the game's number stays
 * as it is: all of the first counts, half of the second, a third of the third, and from then on a quarter as in the game.
 */
public final class Delay {
    private static final int MOST = 4;

    /** So many answers, and their mean. */
    record Mean(int answers, float ms) {
        Mean and(int answer) {
            int all = Math.min(answers + 1, MOST);
            return new Mean(all, ms + (answer - ms) / all);
        }
    }

    // Answers come in the network's own threads.
    private static final Map<ServerCommonPacketListenerImpl, Mean> KNOWN = new MapMaker().weakKeys().makeMap();

    private Delay() {}

    public static void answered(ServerCommonPacketListenerImpl connection, int ms) {
        KNOWN.merge(connection, new Mean(1, ms), (known, first) -> known.and(ms));
    }

    /** 0 before the first answer. */
    public static float of(ServerCommonPacketListenerImpl connection) {
        return KNOWN.get(connection) instanceof Mean mean ? mean.ms : 0;
    }
}
