package dev.projectneutron.neutron.ship;

import java.util.function.LongConsumer;

/**
 * The one counter for the names of all ships and parts of a server, in every dimension. No id comes twice, not after the
 * ship has ended, not after a crash and not from an older save.
 *
 * <p>For that, ids are taken in blocks. Before the first id of a block is used, the end of the block is handed to the host,
 * which stores it so that it survives whatever the ships survive. A server that starts again goes on from the stored
 * number. What was left of a block is lost; there are enough. It belongs to one thread.
 */
public final class ShipIds {
    /** Ids in a block. */
    public static final int BLOCK = 4096;
    /** A world gets a new block when it has fewer left. The largest ships break into some hundred parts at most. */
    public static final int LOW = 1024;

    private final LongConsumer store;
    /** What is left for {@link #take}, the end excluded. */
    private long next;
    private long end;
    private long stored;
    /** The host is storing a number right now. */
    private boolean storing;

    /**
     * @param stored what was stored last, or 0 for a new server
     * @param store  stores a number for good before it returns. If it throws, no id is given. It must not ask for ids itself.
     */
    public ShipIds(long stored, LongConsumer store) {
        if (stored < 0) {
            throw new IllegalArgumentException("Ids start at 0, not at " + stored);
        }
        this.store = store;
        this.next = stored;
        this.end = stored;
        this.stored = stored;
    }

    /** An id for a new ship. */
    public long take() {
        checkNotStoring();
        if (next == end) {
            next = block();
            end = stored;
        }
        return next++;
    }

    /** Sees to it that a world has ids for the parts of its ships. Call it before every tick. */
    public void topUp(EngineWorld world) throws EngineFault {
        checkNotStoring();
        if (world.idsLeft() >= LOW) {
            return;
        }
        long from = block();
        world.grant(from, stored);
    }

    /** Begins a new block, which ends at {@link #stored} then. */
    private long block() {
        long from = stored;
        long until = Math.addExact(from, BLOCK);
        storing = true;
        try {
            store.accept(until);
        } finally {
            storing = false;
        }
        stored = until;
        return from;
    }

    private void checkNotStoring() {
        if (storing) {
            throw new IllegalStateException("Ids cannot be asked for while their number is being stored");
        }
    }
}
