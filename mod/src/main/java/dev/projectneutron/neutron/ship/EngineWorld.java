package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.sim.NativeSimLoader;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3i;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The ships of one dimension in Hearthcrag, our ship engine. Whoever opens a world owns it, and only the thread that
 * opened it may use it. When to call what within a server tick is written in
 * {@code docs/design/hearthcrag-host-contract.md}; the layout of the buffers in {@code sim/neutron-ffi/src/ships.rs}.
 *
 * <p>Metres, seconds, kilograms. Positions of a ship are those of its own (0, 0, 0) in the world. Damage is off.
 *
 * <p>A mistake of the caller throws {@link IllegalArgumentException} or {@link IllegalStateException} and changes
 * nothing: what was asked for this tick before stays. A mistake of the engine throws {@link EngineFault}, and then the
 * world can only be closed.
 *
 * <p>A tick makes no garbage: commands go straight into a buffer, and {@link Ships} reads the results out of one.
 */
public final class EngineWorld implements AutoCloseable {
    public static final int MAX_SHIPS = 256;
    public static final int MAX_COMMANDS = 1024;
    public static final int MAX_BLOCKS = 1 << 20;
    public static final int MAX_MATERIALS = 255;
    /** Rough sections in one tick, and all other entries about the ground. */
    public static final int MAX_ROUGH = 64;
    public static final int MAX_PLAIN = 8192;
    /** Farthest section that can hold ground, along x and z. */
    public static final int MAX_SECTION = 6_250_000;
    public static final double MAX_SPEED = 1000;
    public static final double MAX_ACCEL = 1000;
    /** Farthest point from a ship's own origin that can be pushed, and the largest push, per axis. */
    public static final double MAX_REACH = 4096;
    public static final double MAX_IMPULSE = 1e9;
    /** The system property that allows {@link #failNextTick}. For tests only. */
    public static final String TEST_FAULTS = "neutron.ship.testFaults";

    /** Every field of every buffer, in order: the same text as in {@code ships.rs}. Change it there and here with the code. */
    static final String LAYOUT =
        "insert: abi u32, zero u32, id u64, position 3f64, attitude 4f64, velocity 3f64, spin 3f64, materials u32, blocks u32; "
            + "material: kg u32, zero u32, strength f64, key u64; "
            + "block: cell 3i32, material u32; "
            + "inserted: blocks u64, fingerprint u64; "
            + "tick: abi u32, commands u32, zero 3u64; "
            + "command: ship u64, kind u32, zero u32, numbers 10f64; "
            + "helm: velocity 3f64, facing 4f64, accel f64, turn f64, lift f64; "
            + "push: point 3f64, impulse 3f64, zero 4f64; "
            + "ground: at 3i32, what u32; "
            + "rough: bits 64u64; "
            + "ticked: abi u32, ships u32, tick u64, micros u32, zero 3u32; "
            + "ship: id u64, blocks u64, mass f64, position 3f64, attitude 4f64, centre 3f64, velocity 3f64, spin 3f64, waits u32, inside 3i32; "
            + "fault: abi u32, ships u32; "
            + "records: abi u32, ships u32, tick u64; "
            + "stored: id u64, record 200u8";
    private static final int ABI = nameOf(LAYOUT);
    static final int INSERT_HEADER = 128;
    static final int MATERIAL_BYTES = 24;
    static final int BLOCK_BYTES = 16;
    static final int INSERTED_BYTES = 16;
    static final int TICK_HEADER = 32;
    static final int COMMAND_BYTES = 96;
    static final int SHIP_BYTES = 168;
    static final int GROUND_BYTES = 16;
    static final int ROUGH_BYTES = 512;
    static final int RECORDS_HEADER = 16;
    static final int RECORD_BYTES = 200;

    /** Where the numbers of a ship begin. */
    private static final int BLOCKS = 8;
    private static final int MASS = 16;
    private static final int POSITION = 24;
    private static final int ATTITUDE = 48;
    private static final int CENTRE = 80;
    private static final int VELOCITY = 104;
    private static final int SPIN = 128;
    private static final int WAITS = 152;
    private static final int INSIDE = 156;

    private static final int HELM = 1;
    private static final int PUSH = 2;

    private static final int SECTION = 4;
    private static final int ROUGH = 8;
    private static final int FORGET = 9;

    private static final int OK = 0;
    private static final int FAULT = 3;
    /** By number, as in {@code Status} on the other side. */
    private static final String[] REASONS = {
        "ok", "the caller lays out its buffers differently", "a buffer has the wrong length or cannot be used", "the world is spent",
        "the world is closed", "another thread opened the world", "a number is not finite or out of range",
        "no such ship", "the id is taken", "more than the engine takes", "unknown command, or a second helm for a ship",
        "there are no blocks", "the box around the blocks is too large", "bad material", "two blocks are in one cell",
        "the blocks are in more than one piece", "the attitude is no rotation, or the place is beyond the world",
        "an entry about the ground makes no sense",
    };

    private final Thread owner = Thread.currentThread();
    private final ByteBuffer commands = buffer(TICK_HEADER + MAX_COMMANDS * COMMAND_BYTES);
    private final ByteBuffer results = buffer(TICK_HEADER + MAX_SHIPS * SHIP_BYTES);
    private final ByteBuffer ground = buffer(MAX_ROUGH * (GROUND_BYTES + ROUGH_BYTES) + MAX_PLAIN * GROUND_BYTES);
    private final Ships view = new Ships();
    /** The ships in the world, by rising id, and which of them have a helm for the next tick. */
    private final long[] ids = new long[MAX_SHIPS];
    private final boolean[] steered = new boolean[MAX_SHIPS];
    private int ships;
    /** Commands for the next tick. */
    private int count;
    /** Entries in {@link #ground}. */
    private int rough;
    private int plain;
    private final int low;
    private final int high;
    /** Ships in {@link #results}. */
    private int seen;
    private long tick;
    private boolean spent;
    private boolean closed;
    /** Comes last: nothing after it can fail and leave a world without an owner. */
    private final long handle;

    /**
     * @param key      what names the material for good, for instance a hash of the block's name
     * @param kg       weight of one block
     * @param strength force in newtons that crushes one block
     */
    public record Material(long key, int kg, double strength) {}

    /** What the engine made of a list of blocks: how many, and the sum of their marks. */
    public record Inserted(long blocks, long fingerprint) {}

    /** What a cell of the ground holds. By number, as on the other side. */
    public enum Ground {
        EMPTY,
        /** Will break under enough force, once there is damage. */
        SOFT,
        /** Never breaks. */
        HARD
    }

    /** Whether a ship moves. By number, as on the other side. */
    public enum Waits {
        /** It moved. */
        NO,
        /** Something within its reach is not known: send the sections around it. */
        FOR_GROUND,
        /** It has never moved here, and ground is inside it, see {@link Ships#inside}. */
        INSIDE_GROUND;

        private static final Waits[] ALL = values();
    }

    /** What to store of a ship besides its blocks. */
    public record Stored(long id, byte[] record) {}

    /**
     * A copy of what a tick said about a ship, to keep.
     *
     * @param position world position of the ship's own (0, 0, 0)
     * @param centre   centre of mass in ship coordinates; the ship turns around it
     * @param velocity of the centre of mass, along world axes
     * @param spin     radians per second around world axes
     * @param waits    whether it stood still for the ground's sake
     */
    public record State(
        long id, long blocks, double mass, Vector3dc position, Quaterniondc attitude, Vector3dc centre, Vector3dc velocity, Vector3dc spin,
        Waits waits
    ) {}

    /**
     * All ships after the newest tick, by rising id. There is one view for each world, and the next tick changes what it
     * shows. After a fault or once the world is closed it is empty. Numbers go into an object of the caller, which is
     * given back.
     */
    public final class Ships {
        private Ships() {}

        public int count() {
            checkThread();
            return seen;
        }

        public long id(int i) {
            return results.getLong(at(i));
        }

        public long blocks(int i) {
            return results.getLong(at(i) + BLOCKS);
        }

        /** Kilograms. */
        public double mass(int i) {
            return results.getDouble(at(i) + MASS);
        }

        /** World position of the ship's own (0, 0, 0). */
        public Vector3d position(int i, Vector3d into) {
            return vector(at(i) + POSITION, into);
        }

        public Quaterniond attitude(int i, Quaterniond into) {
            int at = at(i) + ATTITUDE;
            return into.set(results.getDouble(at), results.getDouble(at + 8), results.getDouble(at + 16), results.getDouble(at + 24));
        }

        /** Centre of mass in ship coordinates. The ship turns around it. */
        public Vector3d centre(int i, Vector3d into) {
            return vector(at(i) + CENTRE, into);
        }

        /** Of the centre of mass, along world axes. */
        public Vector3d velocity(int i, Vector3d into) {
            return vector(at(i) + VELOCITY, into);
        }

        /** Radians per second around world axes. */
        public Vector3d spin(int i, Vector3d into) {
            return vector(at(i) + SPIN, into);
        }

        /** Whether the ship stood still in this tick. It keeps its motion meanwhile. */
        public Waits waits(int i) {
            return Waits.ALL[results.getInt(at(i) + WAITS)];
        }

        /** The world cell that is inside a ship which waits for that reason. */
        public Vector3i inside(int i, Vector3i into) {
            int at = at(i) + INSIDE;
            return into.set(results.getInt(at), results.getInt(at + 4), results.getInt(at + 8));
        }

        /** A copy to keep. */
        public State state(int i) {
            return new State(
                id(i), blocks(i), mass(i), position(i, new Vector3d()), attitude(i, new Quaterniond()), centre(i, new Vector3d()),
                velocity(i, new Vector3d()), spin(i, new Vector3d()), waits(i)
            );
        }

        private int at(int i) {
            checkThread();
            if (i < 0 || i >= seen) {
                throw new IndexOutOfBoundsException("Ship " + i + " of " + seen);
            }
            return TICK_HEADER + i * SHIP_BYTES;
        }

        private Vector3d vector(int at, Vector3d into) {
            return into.set(results.getDouble(at), results.getDouble(at + 8), results.getDouble(at + 16));
        }
    }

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

    private EngineWorld(int threads, int low, int high) {
        this.low = low;
        this.high = high;
        handle = nativeCreate(threads, low, high);
        if (handle == 0) {
            throw new IllegalStateException("Too many worlds are open, or the engine could not start");
        }
    }

    /**
     * Opens a world for the calling thread. That has to be a platform thread, because a virtual one moves from one to
     * another. The number of threads the engine uses changes nothing but speed.
     *
     * @param low  lowest section with ground, by its place in sections of 16 blocks
     * @param high the one above the highest. If it is the same, there is only sky. Otherwise ships wait until the sections
     *             around them are sent.
     */
    public static EngineWorld open(int threads, int low, int high) {
        if (threads < 1 || threads > 64) {
            throw new IllegalArgumentException("Between 1 and 64 threads, not " + threads);
        }
        if (low > high || low < -(1 << 20) || high > 1 << 20) {
            throw new IllegalArgumentException("No heights for ground: " + low + " to " + high);
        }
        if (Thread.currentThread().isVirtual()) {
            throw new IllegalStateException("A virtual thread cannot own a world of the ship engine");
        }
        NativeSimLoader.ensureLoaded();
        int layout;
        try {
            layout = nativeLayout();
        } catch (UnsatisfiedLinkError e) {
            throw new IllegalStateException("The native library is older than this mod: it has no ship engine", e);
        }
        checkLayout(layout);
        return new EngineWorld(threads, low, high);
    }

    static void checkLayout(int theirs) {
        if (theirs != ABI) {
            throw new IllegalStateException(String.format(
                "The native library and this mod do not belong together: their buffers are laid out as %08x there and %08x here", theirs, ABI
            ));
        }
    }

    /** FNV-1a, 32 bits. */
    static int nameOf(String layout) {
        int hash = 0x811c9dc5;
        for (int i = 0; i < layout.length(); i++) {
            hash = (hash ^ layout.charAt(i)) * 0x01000193;
        }
        return hash;
    }

    /**
     * Puts a ship into the world. The id must never have named another ship.
     *
     * @param position of the ship's own (0, 0, 0)
     * @param velocity of its centre of mass
     */
    public Inserted insert(
        long id, List<Material> materials, Blocks blocks, Vector3dc position, Quaterniondc attitude, Vector3dc velocity, Vector3dc spin
    ) throws EngineFault {
        check();
        if (id < 0) {
            throw new IllegalArgumentException("Ship ids start at 0, not at " + id);
        }
        if (materials.size() > MAX_MATERIALS) {
            throw new IllegalArgumentException("More than " + MAX_MATERIALS + " materials");
        }
        for (int i = 0; i < materials.size(); i++) {
            Material m = materials.get(i);
            // Not a number is not above anything.
            if (m.kg <= 0 || !(m.strength > 0) || Double.isInfinite(m.strength)) {
                throw new IllegalArgumentException("Material " + (i + 1) + " needs a weight and a strength above 0: " + m);
            }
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
        judge("Ship ", id, nativeInsert(handle, in, in.position(), out, INSERTED_BYTES));
        int at = -1 - find(id);
        System.arraycopy(ids, at, ids, at + 1, ships - at);
        System.arraycopy(steered, at, steered, at + 1, ships - at);
        ids[at] = id;
        steered[at] = false;
        ships++;
        return new Inserted(out.getLong(0), out.getLong(8));
    }

    /** Takes a ship out, with what was asked of it for the next tick. */
    public void remove(long id) throws EngineFault {
        check();
        judge("Removing ship ", id, nativeRemove(handle, id));
        int at = find(id);
        ships--;
        System.arraycopy(ids, at + 1, ids, at, ships - at);
        System.arraycopy(steered, at + 1, steered, at, ships - at);
        int kept = 0;
        for (int i = 0; i < count; i++) {
            int from = TICK_HEADER + i * COMMAND_BYTES;
            if (commands.getLong(from) != id) {
                commands.put(TICK_HEADER + kept++ * COMMAND_BYTES, commands, from, COMMAND_BYTES);
            }
        }
        count = kept;
    }

    /** Place of a ship in {@link #ids}, or where it would be, as {@link Arrays#binarySearch} tells it. */
    private int find(long id) {
        return Arrays.binarySearch(ids, 0, ships, id);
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
        // Written so that something that is not a number fails too.
        if (!(Math.abs(length - 1) < 1e-3)) {
            throw new IllegalArgumentException("The attitude to hold is no rotation: " + facing);
        }
        if (!(maxAccel >= 0 && maxAccel <= MAX_ACCEL && maxTurn >= 0 && maxTurn <= MAX_ACCEL)) {
            throw new IllegalArgumentException("Bad acceleration " + maxAccel + " or turn " + maxTurn);
        }
        if (!(lift >= 0 && lift <= 1)) {
            throw new IllegalArgumentException("The lift is a share from 0 to 1, not " + lift);
        }
        int ship = known(id);
        if (steered[ship]) {
            throw new IllegalArgumentException("There is a helm for this ship already: " + id);
        }
        command(id, HELM);
        put(commands, velocity);
        put(commands, facing);
        commands.putDouble(maxAccel).putDouble(maxTurn).putDouble(lift);
        steered[ship] = true;
        count++;
    }

    /** Pushes a ship during the next tick, in newton seconds along its own axes, at a point in its own coordinates. */
    public void push(long id, Vector3dc point, Vector3dc impulse) {
        check();
        within("point", point, MAX_REACH);
        within("impulse", impulse, MAX_IMPULSE);
        known(id);
        command(id, PUSH);
        put(commands, point);
        put(commands, impulse);
        commands.putDouble(0).putDouble(0).putDouble(0).putDouble(0);
        count++;
    }

    private int known(long id) {
        int ship = find(id);
        if (ship < 0) {
            throw new IllegalArgumentException("No such ship: " + id);
        }
        return ship;
    }

    /** Begins a command. Its ten numbers follow, and then it counts. */
    private void command(long id, int kind) {
        if (count == MAX_COMMANDS) {
            throw new IllegalStateException("More than " + MAX_COMMANDS + " commands in one tick");
        }
        commands.position(TICK_HEADER + count * COMMAND_BYTES);
        commands.putLong(id).putInt(kind).putInt(0);
    }

    /** How many rough sections, and how many other entries about the ground, still fit into this tick. */
    public int roughLeft() {
        check();
        return MAX_ROUGH - rough;
    }

    public int plainLeft() {
        check();
        return MAX_PLAIN - plain;
    }

    /**
     * Says what a section holds, by its place in sections of 16 blocks. In a tick, sections count before single cells, so
     * read a section when you send it, and go on reporting every change with {@link #setCell}.
     *
     * @param bits 64 words with one bit for each cell, {@code y << 8 | z << 4 | x}; they are copied
     */
    public void sendSection(int x, int y, int z, long[] bits) {
        if (bits.length != 64) {
            throw new IllegalArgumentException("A section has 64 words, not " + bits.length);
        }
        long any = 0;
        long all = -1;
        for (long word : bits) {
            any |= word;
            all &= word;
        }
        if (any == 0 || all == -1) {
            sendSection(x, y, z, any == 0 ? Ground.EMPTY : Ground.SOFT);
            return;
        }
        checkSection(x, y, z);
        if (rough == MAX_ROUGH) {
            throw new IllegalStateException("More than " + MAX_ROUGH + " rough sections in one tick");
        }
        rough++;
        ground.putInt(x).putInt(y).putInt(z).putInt(ROUGH);
        for (long word : bits) {
            ground.putLong(word);
        }
    }

    /** The same for a section that holds the same everywhere. */
    public void sendSection(int x, int y, int z, Ground everywhere) {
        checkSection(x, y, z);
        plain(x, y, z, SECTION + everywhere.ordinal());
    }

    /** A section is no longer kept up to date. Ships near it wait. */
    public void forgetSection(int x, int y, int z) {
        checkSection(x, y, z);
        plain(x, y, z, FORGET);
    }

    /** A world cell holds something else now. If its section was not sent, this is left out: the section will have it. */
    public void setCell(int x, int y, int z, Ground now) {
        checkSection(x >> 4, y >> 4, z >> 4);
        plain(x, y, z, now.ordinal());
    }

    private void checkSection(int x, int y, int z) {
        check();
        if (y < low || y >= high || Math.abs((long) x) > MAX_SECTION || Math.abs((long) z) > MAX_SECTION) {
            throw new IllegalArgumentException("There is no ground in section " + x + ", " + y + ", " + z);
        }
    }

    private void plain(int x, int y, int z, int what) {
        if (plain == MAX_PLAIN) {
            throw new IllegalStateException("More than " + MAX_PLAIN + " entries about the ground in one tick");
        }
        plain++;
        ground.putInt(x).putInt(y).putInt(z).putInt(what);
    }

    /**
     * Moves every ship by one tick of a twentieth of a second, over the ground as it was last told. What it gives is always
     * the same view, and shows this tick until the next.
     *
     * @throws EngineFault if the engine failed. Then this world can only be closed, and the poses of the tick before are the
     *                     last good ones.
     */
    public Ships tick() throws EngineFault {
        check();
        commands.putInt(0, ABI).putInt(4, count);
        int length = TICK_HEADER + count * COMMAND_BYTES;
        long status = nativeTick(handle, commands, length, ground, ground.position(), results, results.capacity());
        if ((int) status == FAULT) {
            throw fault(results);
        }
        judge("Tick ", tick, status);
        count = 0;
        rough = 0;
        plain = 0;
        ground.clear();
        Arrays.fill(steered, 0, ships, false);
        seen = results.getInt(4);
        tick = results.getLong(8);
        return view;
    }

    /** Ticks since the world was opened. */
    public long engineTick() {
        check();
        return tick;
    }

    /** What to store of every ship besides its blocks, by rising id. */
    public List<Stored> records() throws EngineFault {
        check();
        ByteBuffer out = buffer(RECORDS_HEADER + ships * (8 + RECORD_BYTES));
        judge("Records of tick ", tick, nativeRecords(handle, out, out.capacity()));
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
    public void failNextTick() throws EngineFault {
        if (!Boolean.getBoolean(TEST_FAULTS)) {
            throw new UnsupportedOperationException("Only for tests, with -D" + TEST_FAULTS + "=true");
        }
        check();
        judge("The fault after tick ", tick, nativeFailNextTick(handle));
    }

    /** Closes the world, also a spent one. A second time does nothing. */
    @Override
    public void close() {
        checkThread();
        if (closed) {
            return;
        }
        long status = nativeClose(handle);
        if (status != OK) {
            throw refused("Closing after tick ", tick, status);
        }
        closed = true;
        seen = 0;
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

    /** Takes note of a fault, with the ships that a tick may have named. */
    private EngineFault fault(ByteBuffer named) {
        spent = true;
        seen = 0;
        List<Long> among = new ArrayList<>();
        for (int i = 0; named != null && i < named.getInt(4); i++) {
            among.add(named.getLong(8 + 8 * i));
        }
        return new EngineFault(among);
    }

    private void judge(String what, long which, long status) throws EngineFault {
        if ((int) status == FAULT) {
            throw fault(null);
        }
        if (status != OK) {
            throw refused(what, which, status);
        }
    }

    private static IllegalArgumentException refused(String what, long which, long status) {
        int code = (int) status;
        String reason = code >= 0 && code < REASONS.length ? REASONS[code] : "status " + code;
        return new IllegalArgumentException(what + which + " was refused: " + reason + " (" + (status >>> 32) + ")");
    }

    private static void within(String name, Vector3dc v, double most) {
        // Not a number is not below anything.
        if (!(Math.abs(v.x()) <= most && Math.abs(v.y()) <= most && Math.abs(v.z()) <= most)) {
            throw new IllegalArgumentException("Bad " + name + ": " + v);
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

    // Private, because the library trusts that nobody else uses the buffers or closes the world during a call.

    private static native int nativeLayout();

    private static native long nativeCreate(int threads, int low, int high);

    private static native long nativeClose(long world);

    private static native long nativeInsert(long world, ByteBuffer in, int inLength, ByteBuffer out, int outLength);

    private static native long nativeTick(
        long world, ByteBuffer in, int inLength, ByteBuffer ground, int groundLength, ByteBuffer out, int outLength
    );

    private static native long nativeRemove(long world, long ship);

    private static native long nativeRecords(long world, ByteBuffer out, int outLength);

    private static native long nativeFailNextTick(long world);
}
