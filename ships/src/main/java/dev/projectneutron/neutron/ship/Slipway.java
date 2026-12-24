package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.ship.EngineWorld.Blocks;
import dev.projectneutron.neutron.ship.EngineWorld.Hull;
import dev.projectneutron.neutron.ship.EngineWorld.Material;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Builds the hulls of large ships on a thread of its own, one after the other, so that the server's tick has only to let
 * them join. There is one for the whole server, used on the server's thread.
 *
 * <p>The tick in which a ship joins is fixed the moment it is laid down. It comes from the sizes of the ships alone, so it
 * is the same on every machine. Should a hull not be ready by then, that tick waits for it, and {@link #waits} counts it.
 *
 * <p>Whoever lays down ships takes each of them in the tick in which it is due, or calls it off. Those of one world are
 * taken in the order in which they were laid down.
 *
 * <p>What changes on the ship between being laid down and joining is the host's to remember: it goes to the engine as
 * {@link EngineWorld#edit} or {@link EngineWorld#damage} in the tick of joining, and so before the ship first moves.
 * The hull has only room within the box of the blocks it was built from. If a block comes to stand outside of it, or more
 * changes than fit a tick, the launch has to be called off and begun again.
 */
public final class Slipway implements AutoCloseable {
    /** Far less than the thread can do, even on a slow and busy machine: ours builds 50,000 blocks in a millisecond. */
    static final int BLOCKS_PER_TICK = 200_000;
    /** Most ships that join in one tick. With as many blocks as fit one, eight took the engine up to 1.3 milliseconds on our busy machine. */
    public static final int SHIPS_PER_TICK = 4;
    /** Most ships that are laid down and neither taken nor called off. As many as fly in two dimensions. */
    static final int MOST_LAID = 2 * EngineWorld.MAX_SHIPS;

    private final ExecutorService builder;
    /** All that are neither taken nor called off. */
    private final Set<Launch> laid = new LinkedHashSet<>();
    /** Up to which block the builder is taken, as if it did exactly {@link #BLOCKS_PER_TICK} since tick 0. */
    private long booked;
    private long lastDue;
    /** How many are due in that tick, and with how many blocks. */
    private int together;
    private long blocksTogether;
    private long waits;
    private long waitedNanos;
    private boolean closed;

    public Slipway() {
        this(Executors.newSingleThreadExecutor(work -> {
            Thread thread = new Thread(work, "Neutron slipway");
            thread.setDaemon(true);
            return thread;
        }));
    }

    /** @param builder does one thing after the other. It is shut down with this. */
    Slipway(ExecutorService builder) {
        this.builder = builder;
    }

    /** One ship on its way into the engine. It has to be taken or called off, or the Slipway closed. */
    public final class Launch {
        private final long due;
        // From here on under the lock of this launch, as two threads look at it.
        @Nullable
        private List<Material> materials;
        @Nullable
        private Blocks blocks;
        @Nullable
        private Hull hull;
        @Nullable
        private RuntimeException refused;
        private boolean built;
        private boolean over;

        private Launch(long due, List<Material> materials, Blocks blocks) {
            this.due = due;
            this.materials = materials;
            this.blocks = blocks;
        }

        /** The tick in which it joins, never the one in which it was laid down. Of ships due together, the first laid down goes first. */
        public long due() {
            return due;
        }

        private void build() {
            List<Material> table;
            Blocks all;
            synchronized (this) {
                if (over) {
                    return;
                }
                table = materials;
                all = blocks;
            }
            Hull made = null;
            RuntimeException why = null;
            try {
                made = Hull.build(table, all);
            } catch (RuntimeException e) {
                why = e;
            } catch (Throwable e) { // Whoever waits must not wait for ever.
                why = new IllegalStateException("The hull could not be built", e);
            }
            synchronized (this) {
                materials = null;
                blocks = null;
                built = true;
                if (!over) {
                    hull = made;
                    refused = why;
                } else if (made != null) {
                    made.close();
                }
                notifyAll();
            }
        }

        /**
         * Gives the hull, which is the caller's from now on. Once only.
         *
         * @throws IllegalArgumentException if the engine refuses the hull, with the reason. Then nothing is left of this.
         */
        public Hull take(long tick) {
            if (tick < due) {
                throw new IllegalStateException("The ship joins in tick " + due + ", not in " + tick);
            }
            laid.remove(this);
            synchronized (this) {
                if (over) {
                    throw new IllegalStateException("The ship was taken already or called off");
                }
                if (!built) {
                    await();
                }
                over = true;
                if (refused != null) {
                    throw refused;
                }
                Hull ready = hull;
                hull = null;
                return ready;
            }
        }

        private void await() {
            long start = System.nanoTime();
            boolean interrupted = false;
            while (!built) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    interrupted = true; // The result of a tick must not depend on it.
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
            waits++;
            waitedNanos += System.nanoTime() - start;
        }

        /** The ship is gone or stays where it is. Can be said at any time, and does not change when others join. */
        public void callOff() {
            laid.remove(this);
            synchronized (this) {
                over = true;
                materials = null;
                blocks = null;
                if (hull != null) {
                    hull.close();
                    hull = null;
                }
            }
        }
    }

    /**
     * Lays down a ship.
     *
     * @param table  its materials; blocks name them by their place in it, from 1
     * @param blocks not to be touched any more
     * @param tick   the present one. It never goes back.
     * @throws IllegalArgumentException if {@link #MOST_LAID} wait already. It depends on nothing but what was laid down,
     *                                  taken and called off before.
     */
    public Launch lay(List<Material> table, Blocks blocks, long tick) {
        if (closed) {
            throw new IllegalStateException("The slipway is closed");
        }
        if (laid.size() >= MOST_LAID) {
            throw new IllegalArgumentException("There are " + MOST_LAID + " ships being launched already");
        }
        int count = blocks.count();
        booked = Math.max(booked, tick * BLOCKS_PER_TICK) + Math.max(1, count);
        long due = Math.max(lastDue, Math.ceilDiv(booked, (long) BLOCKS_PER_TICK));
        if (due == lastDue && (together == SHIPS_PER_TICK || blocksTogether + count > BLOCKS_PER_TICK)) {
            due++;
        }
        together = due == lastDue ? together + 1 : 1;
        blocksTogether = due == lastDue ? blocksTogether + count : count;
        lastDue = due;
        Launch launch = new Launch(due, List.copyOf(table), blocks);
        laid.add(launch);
        builder.execute(launch::build);
        return launch;
    }

    /** The tick in which the last ship that was laid down is due. It can be over. */
    public long lastDue() {
        return lastDue;
    }

    /** How often a tick had to wait for a hull. */
    public long waits() {
        return waits;
    }

    /** For how long, all together. */
    public long waitedNanos() {
        return waitedNanos;
    }

    /** Calls off everything, and comes back when the builder has stopped. */
    @Override
    public void close() {
        closed = true;
        List.copyOf(laid).forEach(Launch::callOff);
        builder.shutdown();
        boolean interrupted = false;
        while (!builder.isTerminated()) {
            try {
                builder.awaitTermination(1, TimeUnit.MINUTES);
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
