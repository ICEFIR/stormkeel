package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.sim.NativeSimLoader;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The ships of one dimension in Hearthcrag, our ship engine. Whoever opens a world owns it, and only the thread that
 * opened it may use it. When to call what within a server tick is written in
 * {@code docs/design/hearthcrag-host-contract.md}; the layout of the buffers in {@code sim/neutron-ffi/src/ships.rs}.
 *
 * <p>Metres, seconds, kilograms. Positions of a ship are those of its own (0, 0, 0) in the world. Damage is off, and
 * there is no ground yet.
 *
 * <p>A mistake of the caller throws {@link IllegalArgumentException} or {@link IllegalStateException} and changes
 * nothing. A mistake of the engine throws {@link EngineFault}.
 */
public final class EngineWorld implements AutoCloseable {
    public static final int MAX_SHIPS = 256;
    public static final int MAX_COMMANDS = 1024;
    public static final int MAX_BLOCKS = 1 << 20;
    public static final int MAX_MATERIALS = 255;
    public static final double MAX_SPEED = 1000;
    public static final double MAX_ACCEL = 1000;
    /** Farthest point from a ship's own origin that can be pushed, and the largest push, per axis. */
    public static final double MAX_REACH = 4096;
    public static final double MAX_IMPULSE = 1e9;
    /** The system property that allows {@link #failNextTick}. For tests only. */
    public static final String TEST_FAULTS = "neutron.ship.testFaults";

    private static final int ABI = 1;
    private static final int INSERT_HEADER = 128;
    private static final int MATERIAL_BYTES = 24;
    private static final int BLOCK_BYTES = 16;
    private static final int INSERTED_BYTES = 16;
    private static final int TICK_HEADER = 32;
    private static final int COMMAND_BYTES = 96;
    private static final int SHIP_BYTES = 160;
    private static final int RECORDS_HEADER = 16;
    private static final int RECORD_BYTES = 196;
    private static final long LAYOUT = (long) ABI << 32 | COMMAND_BYTES << 16 | SHIP_BYTES;

    private static final int HELM = 1;
    private static final int PUSH = 2;

    private static final int OK = 0;
    private static final int FAULT = 3;
    /** By number, as in {@code Status} on the other side. */
    private static final String[] REASONS = {
        "ok", "the caller was built for another layout", "a buffer has the wrong length", "the world is spent",
        "the world is closed", "another thread opened the world", "a number is not finite or out of range",
        "no such ship", "the id is taken", "more than the engine takes", "unknown command, or a second helm for a ship",
        "there are no blocks", "the box around the blocks is too large", "bad material", "two blocks are in one cell",
        "the blocks are in more than one piece", "the attitude is no rotation, or the place is beyond the world",
    };

    private final Thread owner = Thread.currentThread();
    private final long handle;
    private final ByteBuffer commands = buffer(TICK_HEADER + MAX_COMMANDS * COMMAND_BYTES);
    private final ByteBuffer results = buffer(TICK_HEADER + MAX_SHIPS * SHIP_BYTES);
    private final Set<Long> ships = new HashSet<>();
    private final Set<Long> steered = new HashSet<>();
    private int count;
    private long tick;
    private boolean spent;
    private boolean closed;

    /**
     * @param key      what names the material for good, for instance a hash of the block's name
     * @param kg       weight of one block
     * @param strength force in newtons that crushes one block
     */
    public record Material(long key, int kg, double strength) {}

    /** What the engine made of a list of blocks: how many, and the sum of their marks. */
    public record Inserted(long blocks, long fingerprint) {}

    /** What to store of a ship besides its blocks. */
    public record Stored(long id, byte[] record) {}

    /**
     * A ship after a tick.
     *
     * @param position world position of the ship's own (0, 0, 0)
     * @param centre   centre of mass in ship coordinates; the ship turns around it
     * @param velocity of the centre of mass, along world axes
     * @param spin     radians per second around world axes
     */
    public record State(
        long id, long blocks, double mass, Vector3dc position, Quaterniondc attitude, Vector3dc centre, Vector3dc velocity, Vector3dc spin
    ) {}

    /** The blocks of a ship to be: full solid cubes in its own coordinates. */
    public static final class Blocks {
        private int[] numbers = new int[1024];
        private int size;

        /** @param material place in the list of materials, from 1 */
        public Blocks add(int x, int y, int z, int material) {
            if (size == MAX_BLOCKS * 4) {
                throw new IllegalArgumentException("More than " + MAX_BLOCKS + " blocks");
            }
            if (size == numbers.length) {
                numbers = Arrays.copyOf(numbers, size * 2);
            }
            numbers[size++] = x;
            numbers[size++] = y;
            numbers[size++] = z;
            numbers[size++] = material;
            return this;
        }

        public int count() {
            return size / 4;
        }
    }

    private EngineWorld(long handle) {
        this.handle = handle;
    }

    /** Opens a world. The number of threads changes nothing but speed. */
    public static EngineWorld open(int threads) {
        if (threads < 1 || threads > 64) {
            throw new IllegalArgumentException("Between 1 and 64 threads, not " + threads);
        }
        NativeSimLoader.ensureLoaded();
        long layout;
        try {
            layout = nativeLayout();
        } catch (UnsatisfiedLinkError e) {
            throw new IllegalStateException("The native library is older than this mod: it has no ship engine", e);
        }
        checkLayout(layout);
        long handle = nativeCreate(threads);
        if (handle == 0) {
            throw new IllegalStateException("Too many worlds are open, or the engine could not start");
        }
        return new EngineWorld(handle);
    }

    static void checkLayout(long theirs) {
        if (theirs != LAYOUT) {
            throw new IllegalStateException(
                "The native library and this mod do not belong together: " + layout(theirs) + " there, " + layout(LAYOUT) + " here"
            );
        }
    }

    private static String layout(long l) {
        return "version " + (l >>> 32) + " with " + (l >>> 16 & 0xffff) + " bytes a command and " + (l & 0xffff) + " a ship";
    }

    /**
     * Puts a ship into the world. The id must never have named another ship.
     *
     * @param position of the ship's own (0, 0, 0)
     * @param velocity of its centre of mass
     */
    public Inserted insert(
        long id, List<Material> materials, Blocks blocks, Vector3dc position, Quaterniondc attitude, Vector3dc velocity, Vector3dc spin
    ) {
        check();
        if (id < 0) {
            throw new IllegalArgumentException("Ship ids start at 0, not at " + id);
        }
        if (materials.size() > MAX_MATERIALS) {
            throw new IllegalArgumentException("More than " + MAX_MATERIALS + " materials");
        }
        ByteBuffer in = buffer(INSERT_HEADER + materials.size() * MATERIAL_BYTES + blocks.count() * BLOCK_BYTES);
        in.putInt(ABI).putInt(0).putLong(id);
        put(in, position);
        put(in, attitude);
        put(in, velocity);
        put(in, spin);
        in.putInt(materials.size()).putInt(blocks.count());
        for (Material m : materials) {
            in.putInt(m.kg).putInt(0).putDouble(m.strength).putLong(m.key);
        }
        for (int i = 0; i < blocks.size; i++) {
            in.putInt(blocks.numbers[i]);
        }
        ByteBuffer out = buffer(INSERTED_BYTES);
        long status = nativeInsert(handle, in, in.position(), out, INSERTED_BYTES);
        if (status != OK) {
            throw refused("Ship " + id, status);
        }
        ships.add(id);
        return new Inserted(out.getLong(0), out.getLong(8));
    }

    public void remove(long id) {
        check();
        long status = nativeRemove(handle, id);
        if (status != OK) {
            throw refused("Removing ship " + id, status);
        }
        ships.remove(id);
        if (!steered.isEmpty() || count > 0) {
            dropCommandsOf(id);
        }
    }

    /** What was asked of a ship that has left goes with it. */
    private void dropCommandsOf(long id) {
        int kept = 0;
        for (int i = 0; i < count; i++) {
            int from = TICK_HEADER + i * COMMAND_BYTES;
            if (commands.getLong(from) != id) {
                commands.put(TICK_HEADER + kept++ * COMMAND_BYTES, commands, from, COMMAND_BYTES);
            }
        }
        count = kept;
        steered.remove(id);
    }

    /**
     * Steers a ship during the next tick, once per ship. Without this it falls.
     *
     * @param velocity world velocity to reach, m/s
     * @param facing   attitude to hold
     * @param maxAccel strongest push, m/s², on top of the lift
     * @param maxTurn  strongest turn, rad/s²
     * @param lift     share of the weight that is carried, 0 to 1
     */
    public void steer(long id, Vector3dc velocity, Quaterniondc facing, double maxAccel, double maxTurn, double lift) {
        check();
        within("velocity", velocity, MAX_SPEED);
        double length = facing.x() * facing.x() + facing.y() * facing.y() + facing.z() * facing.z() + facing.w() * facing.w();
        require(Math.abs(length - 1) < 1e-3, "The attitude to hold is no rotation: ", facing);
        require(maxAccel >= 0 && maxAccel <= MAX_ACCEL, "Bad acceleration: ", maxAccel);
        require(maxTurn >= 0 && maxTurn <= MAX_ACCEL, "Bad turn: ", maxTurn);
        require(lift >= 0 && lift <= 1, "The lift is a share from 0 to 1, not ", lift);
        require(!steered.contains(id), "There is a helm for this ship already: ", id);
        command(id, HELM, velocity.x(), velocity.y(), velocity.z(), facing.x(), facing.y(), facing.z(), facing.w(), maxAccel, maxTurn, lift);
        steered.add(id);
    }

    /** Pushes a ship during the next tick, in newton seconds along its own axes, at a point in its own coordinates. */
    public void push(long id, Vector3dc point, Vector3dc impulse) {
        check();
        within("point", point, MAX_REACH);
        within("impulse", impulse, MAX_IMPULSE);
        command(id, PUSH, point.x(), point.y(), point.z(), impulse.x(), impulse.y(), impulse.z(), 0, 0, 0, 0);
    }

    private void command(long id, int kind, double... numbers) {
        require(ships.contains(id), "No such ship: ", id);
        if (count == MAX_COMMANDS) {
            throw new IllegalStateException("More than " + MAX_COMMANDS + " commands in one tick");
        }
        commands.position(TICK_HEADER + count * COMMAND_BYTES);
        commands.putLong(id).putInt(kind).putInt(0);
        for (double v : numbers) {
            commands.putDouble(v);
        }
        count++;
    }

    /**
     * Moves every ship by one tick of a twentieth of a second. Gives all ships by rising id.
     *
     * @throws EngineFault if the engine failed. Then this world can only be closed.
     */
    public List<State> tick() throws EngineFault {
        check();
        commands.putInt(0, ABI).putInt(4, count);
        int length = TICK_HEADER + count * COMMAND_BYTES;
        count = 0;
        steered.clear();
        long status = nativeTick(handle, commands, length, results, results.capacity());
        if ((int) status == FAULT) {
            spent = true;
            List<Long> named = new ArrayList<>();
            for (int i = 0; i < results.getInt(4); i++) {
                named.add(results.getLong(8 + 8 * i));
            }
            throw new EngineFault(named);
        }
        if (status != OK) {
            throw refused("The tick", status);
        }
        tick = results.getLong(8);
        List<State> states = new ArrayList<>(results.getInt(4));
        results.position(TICK_HEADER);
        for (int i = 0; i < results.getInt(4); i++) {
            states.add(new State(
                results.getLong(), results.getLong(), results.getDouble(), vector(results),
                new Quaterniond(results.getDouble(), results.getDouble(), results.getDouble(), results.getDouble()),
                vector(results), vector(results), vector(results)
            ));
            results.getLong();
        }
        return states;
    }

    /** Ticks since the world was opened. */
    public long engineTick() {
        return tick;
    }

    /** What to store of every ship besides its blocks, by rising id. */
    public List<Stored> records() {
        check();
        ByteBuffer out = buffer(RECORDS_HEADER + ships.size() * (8 + RECORD_BYTES));
        long status = nativeRecords(handle, out, out.capacity());
        if (status != OK) {
            throw refused("The records", status);
        }
        List<Stored> stored = new ArrayList<>();
        out.position(RECORDS_HEADER);
        for (int i = 0; i < out.getInt(4); i++) {
            long id = out.getLong();
            byte[] record = new byte[RECORD_BYTES];
            out.get(record);
            stored.add(new Stored(id, record));
        }
        return stored;
    }

    /** Makes the engine panic in the next tick. Only where {@link #TEST_FAULTS} is set. */
    public void failNextTick() {
        if (!Boolean.getBoolean(TEST_FAULTS)) {
            throw new UnsupportedOperationException("Only for tests, with -D" + TEST_FAULTS + "=true");
        }
        check();
        long status = nativeFailNextTick(handle);
        if (status != OK) {
            throw refused("The fault to test", status);
        }
    }

    /** Closes the world, also a spent one. A second time does nothing. */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        checkThread();
        long status = nativeClose(handle);
        closed = true;
        if (status != OK) {
            throw refused("Closing", status);
        }
    }

    private void checkThread() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("This world belongs to " + owner.getName() + ", not to " + Thread.currentThread().getName());
        }
    }

    private void check() {
        checkThread();
        if (closed || spent) {
            throw new IllegalStateException(closed ? "The world is closed" : "The world is spent since the engine failed");
        }
    }

    private RuntimeException refused(String what, long status) {
        int code = (int) status;
        if (code == FAULT) {
            spent = true;
            return new IllegalStateException(what + ": the ship engine failed, the world is spent");
        }
        String reason = code >= 0 && code < REASONS.length ? REASONS[code] : "status " + code;
        return new IllegalArgumentException(what + " was refused: " + reason + " (" + (status >>> 32) + ")");
    }

    private static void within(String name, Vector3dc v, double most) {
        // Not a number is not below anything.
        boolean good = Math.abs(v.x()) <= most && Math.abs(v.y()) <= most && Math.abs(v.z()) <= most;
        require(good, "Bad " + name + ": ", v);
    }

    private static void require(boolean good, String what, Object value) {
        if (!good) {
            throw new IllegalArgumentException(what + value);
        }
    }

    private static ByteBuffer buffer(int bytes) {
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static void put(ByteBuffer to, Vector3dc v) {
        to.putDouble(v.x()).putDouble(v.y()).putDouble(v.z());
    }

    private static void put(ByteBuffer to, Quaterniondc q) {
        to.putDouble(q.x()).putDouble(q.y()).putDouble(q.z()).putDouble(q.w());
    }

    private static Vector3dc vector(ByteBuffer from) {
        return new Vector3d(from.getDouble(), from.getDouble(), from.getDouble());
    }

    static native long nativeLayout();

    static native long nativeCreate(int threads);

    static native long nativeClose(long world);

    static native long nativeInsert(long world, ByteBuffer in, int inLength, ByteBuffer out, int outLength);

    static native long nativeTick(long world, ByteBuffer in, int inLength, ByteBuffer out, int outLength);

    static native long nativeRemove(long world, long ship);

    static native long nativeRecords(long world, ByteBuffer out, int outLength);

    static native long nativeFailNextTick(long world);
}
