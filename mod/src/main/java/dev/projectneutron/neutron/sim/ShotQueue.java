package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The shots of one batch in the order they are sent, and whose shot an answer is about. Rust knows a shot by its place in
 * this list, so a shot may only go on in the next batch if its place there is the same.
 *
 * @param <T> what flies
 */
final class ShotQueue<T> {
    /** One shield the shot may meet, and how the flight looks from its middle, see {@link ShieldWay}. */
    record Way(int shield, Vec3[] seen) {}

    /** A path, the part of the flight it is about, and the word that more of the shot follows. */
    private static final int ROOM_FOR_PATH = 3;

    private final List<T> shots = new ArrayList<>();
    /** So many commands stay free for whatever ends a batch. */
    private final int reserve;

    ShotQueue(int reserve) {
        this.reserve = reserve;
    }

    /**
     * Queues the shot and all its ways. If they do not fit into one batch, Rust keeps the shot open until the last has come.
     *
     * @param send sends the batch off, handles its answers and calls {@link #clear}
     */
    void add(ShieldCommands out, Runnable send, T shot, int damageKind, float halfHearts, float limit, List<Way> ways) {
        int need = 1;
        for (Way way : ways) {
            need += 2 * (way.seen.length - 1);
        }
        // Before the last path there must still be room for it and for the word that more follows, so that is part of the need.
        if (out.room() < need + 1 + reserve && !shots.isEmpty() || out.room() < 1 + ROOM_FOR_PATH + reserve) {
            send.run(); // in this order, so shots still come one after the other
        }
        int number = shots.size();
        out.shot(number, damageKind, halfHearts, limit);
        shots.add(shot);
        boolean inParts = false;
        for (Way way : ways) {
            int pieces = way.seen.length - 1;
            for (int i = 0; i < pieces; i++) {
                if (out.room() < ROOM_FOR_PATH + reserve) {
                    if (number != 0) {
                        throw new IllegalStateException("Shot " + number + " would go on as shot 0, and its hit would be somebody else's");
                    }
                    out.hold();
                    send.run();
                    shots.add(shot);
                }
                if (pieces > 1 || inParts) {
                    out.part((float) i / pieces, (float) (i + 1) / pieces);
                    inParts = pieces > 1;
                }
                out.path(way.shield, way.seen[i], way.seen[i + 1]);
            }
        }
    }

    /** Whose shot Rust means by this number, or null if there is none. */
    @Nullable T get(int number) {
        return number >= 0 && number < shots.size() ? shots.get(number) : null;
    }

    void clear() {
        shots.clear();
    }
}
