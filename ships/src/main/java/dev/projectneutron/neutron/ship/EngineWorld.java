package dev.projectneutron.neutron.ship;

import dev.projectneutron.neutron.sim.NativeSimLoader;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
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
 * <p>Metres, seconds, kilograms. Positions of a ship are those of its own (0, 0, 0) in the world. Whether
 * collisions break anything is said when a world is opened.
 *
 * <p>A mistake of the caller throws {@link IllegalArgumentException} or {@link IllegalStateException} and changes
 * nothing: what was asked for this tick before stays. A mistake of the engine throws {@link EngineFault}, and then the
 * world can only be closed.
 *
 * <p>A tick makes no garbage: commands go straight into a buffer, and {@link Ships} reads the results out of one.
 */
public final class EngineWorld implements AutoCloseable {
    /** Most ships that can be put in, and most of all with the parts that come off them. */
    public static final int MAX_SHIPS = 256;
    public static final int MAX_BODIES = 1024;
    /** Changes of ships in one tick: batches, and cells in all of them. */
    public static final int MAX_BATCHES = 64;
    public static final int MAX_SETS = 8192;
    /** Loads in all batches of a tick. */
    public static final int MAX_LOADS = 1024;
    /** Ties in all batches of a tick, and those of a ship that is put in. */
    public static final int MAX_TIES = 1024;
    public static final int MAX_SHIP_TIES = 1 << 16;
    /** Heaviest single load, and the farthest that it may be from the cell that carries it, per axis. */
    public static final double MAX_LOAD_KG = 1e9;
    public static final double MAX_LOAD_REACH = 1280;
    public static final int MAX_COMMANDS = 1024;
    /** Thrusters of one ship, and groups of them on all ships of a world. */
    public static final int MAX_THRUSTERS = 4096;
    public static final int MAX_GROUPS = 8192;
    /** The lever for the lift when it is amidships: the ship lifts what she weighed when her thrusters were named. */
    public static final double AMIDSHIPS = -1;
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
        "hull: abi u32, ties u32, materials u32, blocks u32; "
            + "material: kg u32, zero u32, strength f64, key u64; "
            + "block: cell 3i32, material u32; "
            + "tie: key u64, to 3i32, first u32, count u32, ends u32; "
            + "built: hull u64, blocks u64, fingerprint u64; "
            + "join: abi u32, zero u32, id u64, hull u64, position 3f64, attitude 4f64, velocity 3f64, spin 3f64; "
            + "tick: abi u32, commands u32, zero 3u64; "
            + "command: ship u64, kind u32, zero u32, numbers 16f64; "
            + "helm: velocity 3f64, facing 4f64, accel f64, turn f64, lift f64, zero 6f64; "
            + "push: point 3f64, impulse 3f64, zero 10f64; "
            + "drive: engines 2f64, wheel f64, lift f64, trim 2f64, wish 4f64, generation f64, people f64, way 2f64, most f64, zero f64; "
            + "fit: abi u32, thrusters u32, ship u64, bow u32, zero u32; "
            + "thruster: cell 3i32, make u32, way 3i32, zero u32, power f64; "
            + "ground: at 3i32, what u32; "
            + "rough: bits 64u64; "
            + "batch: ship u64, kind u32, sets u32, helm u32, at 3i32, loads u32, ties u32; "
            + "set: at 3i32, material u32; "
            + "load: key u64, kg f64, point 3f64, own 6f64, on 3i32, zero u32; "
            + "ticked: abi u32, ships u32, tick u64, micros u32, refused u32, splits u32, ended u32, lost u32, fallen u32, ids u64, dug u32, flown u32; "
            + "refused: batch u32, status u32, ship u64, at 3i32, zero u32; "
            + "split: ship u64, part u64; "
            + "ended: ship u64; "
            + "flown: ship u64, lift f64, push f64, turn f64, reserve f64, brake f64, after f64, power f64, engines 2f64, wheel f64, lever f64, trim 2f64, generation u32, groups u32; "
            + "group: number u32, share f32, at 3f32, push 3f32; "
            + "cells: abi u32, sections u32; "
            + "section: at 3i32, zero u32, bits 64u64; "
            + "lost: ship u64, at 3i32, material u32, crushed u32, zero u32; "
            + "dug: at 3i32; "
            + "fallen: ship u64, key u64; "
            + "ship: id u64, blocks u64, mass f64, position 3f64, attitude 4f64, centre 3f64, velocity 3f64, spin 3f64, waits u32, inside 3i32; "
            + "fault: abi u32, ships u32; "
            + "records: abi u32, ships u32, tick u64; "
            + "stored: id u64, record 208u8";
    private static final int ABI = nameOf(LAYOUT);
    static final int HULL_HEADER = 16;
    static final int MATERIAL_BYTES = 24;
    static final int BLOCK_BYTES = 16;
    static final int BUILT_BYTES = 24;
    static final int JOIN_BYTES = 128;
    static final int TICK_HEADER = 32;
    static final int COMMAND_BYTES = 144;
    static final int FIT_HEADER = 24;
    static final int THRUSTER_BYTES = 40;
    static final int SHIP_BYTES = 168;
    static final int GROUND_BYTES = 16;
    static final int ROUGH_BYTES = 512;
    static final int BATCH_BYTES = 40;
    static final int SET_BYTES = 16;
    static final int LOAD_BYTES = 104;
    static final int TIE_BYTES = 32;
    static final int TICKED_HEADER = 56;
    static final int REFUSED_BYTES = 32;
    static final int SPLIT_BYTES = 16;
    static final int ENDED_BYTES = 8;
    static final int FLOWN_BYTES = 120;
    static final int GROUP_BYTES = 32;
    static final int CELLS_HEADER = 8;
    static final int SECTION_BYTES = 528;
    static final int LOST_BYTES = 32;
    static final int DUG_BYTES = 12;
    static final int FALLEN_BYTES = 16;
    static final int RESULT_BYTES =
        TICKED_HEADER + MAX_BODIES * (SHIP_BYTES + SPLIT_BYTES + ENDED_BYTES + FLOWN_BYTES) + MAX_GROUPS * GROUP_BYTES
            + MAX_BATCHES * REFUSED_BYTES;
    static final int RECORDS_HEADER = 16;
    static final int RECORD_BYTES = 208;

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
    private static final int DRIVE = 3;

    private static final int NOTHING = 0;
    private static final int BUILD = 1;
    private static final int DAMAGE = 2;
    private static final int SAME_HELM = 0;
    private static final int HELM_AT = 1;
    private static final int NO_HELM = 2;

    private static final int SECTION = 4;
    private static final int ROUGH = 8;
    private static final int FORGET = 9;

    private static final int OK = 0;
    private static final int SIZE = 2;
    private static final int FAULT = 3;
    /** By number, as in {@code Status} on the other side. */
    private static final String[] REASONS = {
        "ok", "the caller lays out its buffers differently", "a buffer has the wrong length or cannot be used", "the world is spent",
        "the world is closed", "another thread opened the world", "a number is not finite or out of range",
        "no such ship", "the id is taken", "more than the engine takes",
        "unknown command, a second helm for a ship, or one for thrusters on a ship without any",
        "there are no blocks", "the box around the blocks is too large", "bad material", "two blocks are in one cell",
        "the blocks are in more than one piece", "the attitude is no rotation, or the place is beyond the world",
        "an entry about the ground makes no sense", "the cell is outside of the box that the ship was built for",
        "there is no block in the cell of the helm", "a batch makes no sense",
        "the ids do not lie above all that were granted or used before", "a load cannot be on this ship",
        "a tie needs blocks that are there, on one that is there and hangs on none",
        "this hull was never built, joined already or was given back",
        "a thruster has no such make, points nowhere, or shares its cell",
    };

    private final Thread owner = Thread.currentThread();
    private final ByteBuffer commands = buffer(TICK_HEADER + MAX_COMMANDS * COMMAND_BYTES);
    private final ByteBuffer results = buffer(RESULT_BYTES);
    private final ByteBuffer joining = buffer(JOIN_BYTES);
    private final ByteBuffer changes = buffer(
        MAX_BATCHES * BATCH_BYTES + MAX_SETS * SET_BYTES + MAX_LOADS * LOAD_BYTES
            + MAX_TIES * TIE_BYTES
    );
    private final ByteBuffer ground = buffer(MAX_ROUGH * (GROUND_BYTES + ROUGH_BYTES) + MAX_PLAIN * GROUND_BYTES);
    /** For what is asked now and then. If it does not fit, it gets a buffer of its own. */
    private final ByteBuffer more = buffer(CELLS_HEADER + 64 * SECTION_BYTES);
    /** Somebody is being told what is in {@link #more}, and may ask for something else meanwhile. */
    private boolean telling;
    private final Ships view = new Ships();
    private final Flown flown = new Flown();
    /** Where the numbers of each ship that flies by thrusters begin in {@link #results}. */
    private int[] flownAt = new int[8];
    private int flying;
    /** The ships in the world, by rising id, and which of them have a helm for the next tick. */
    private final long[] ids = new long[MAX_BODIES];
    private final boolean[] steered = new boolean[MAX_BODIES];
    /** And which of them have thrusters. */
    private final boolean[] fitted = new boolean[MAX_BODIES];
    private int ships;
    /** Commands for the next tick. */
    private int count;
    /** Entries in {@link #ground}. */
    private int rough;
    private int plain;
    /** Batches in {@link #changes}, and cells in all of them. */
    private int batches;
    private int sets;
    private int loads;
    private int ties;
    private final int low;
    private final int high;
    /** Ships in {@link #results}. */
    private int seen;
    /** What else came of the newest tick. */
    private List<Refused> refused = List.of();
    private List<Split> splits = List.of();
    private List<Long> ended = List.of();
    private List<Fallen> fallen = List.of();
    private int lost;
    private int dug;
    private long idsLeft;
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
        /** Breaks under enough force, if collisions break anything. */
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

        /** Batches that were refused, each as a whole. The rest of the tick went on. */
        public List<Refused> refused() {
            checkThread();
            return refused;
        }

        /** What broke off, by rising id of the ship it came from, its largest part first. */
        public List<Split> splits() {
            checkThread();
            return splits;
        }

        /** Ships that are no more. Their last blocks are among those of {@link EngineWorld#lost}. */
        public List<Long> ended() {
            checkThread();
            return ended;
        }

        /** How many blocks contact crushed, fell off as crumbs or were left of ships that ended. Those that a batch took away do not count. */
        public int lost() {
            checkThread();
            return lost;
        }

        /** How many cells of the ground ships crushed. {@link EngineWorld#dug} names them. */
        public int dug() {
            checkThread();
            return dug;
        }

        /**
         * Ties whose blocks fell off because the one they hung on is gone, by the ship they were on. Those blocks are not
         * among the {@link EngineWorld#lost}.
         */
        public List<Fallen> fallen() {
            checkThread();
            return fallen;
        }

        /** Those that have thrusters, by rising id. */
        public Flown flown() {
            checkThread();
            return flown;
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
            return TICKED_HEADER + i * SHIP_BYTES;
        }

        private Vector3d vector(int at, Vector3d into) {
            return into.set(results.getDouble(at), results.getDouble(at + 8), results.getDouble(at + 16));
        }
    }

    /**
     * What thrusters and their helm do, for each ship that has any, after the newest tick. It changes with the next one
     * like {@link Ships}, and takes no memory.
     */
    public final class Flown {
        private Flown() {}

        public int count() {
            checkThread();
            return flying;
        }

        public long id(int i) {
            return results.getLong(at(i));
        }

        /** Shares from 0 to 1 of what she can lift, push ahead or astern, and turn that are in use. */
        public double lift(int i) {
            return number(i, 0);
        }

        public double push(int i) {
            return number(i, 1);
        }

        public double turn(int i) {
            return number(i, 2);
        }

        /** All that she can lift now, next to her weight. Below 1 she sinks. */
        public double reserve(int i) {
            return number(i, 3);
        }

        /**
         * How hard she could brake along the bound of her order, or without one against the way she goes, in m/s². Plan with
         * less: to stay level comes first.
         */
        public double brake(int i) {
            return number(i, 4);
        }

        /** Seconds until she brakes that hard. */
        public double brakesAfter(int i) {
            return number(i, 5);
        }

        /** Kilowatts that thrusters and control take. */
        public double kilowatts(int i) {
            return number(i, 6) / 1000;
        }

        /** Where the levers stand. When a control lets go, they stay where it had them until the order moves one. */
        public Order levers(int i, Order into) {
            into.port = number(i, 7);
            into.starboard = number(i, 8);
            into.wheel = number(i, 9);
            into.lift = number(i, 10);
            into.bowUp = number(i, 11);
            into.starboardDown = number(i, 12);
            return into;
        }

        /** Of the control that flies her now, 0 for none. It wakes later than its power comes and goes later. */
        public int generation(int i) {
            return results.getInt(at(i) + 112);
        }

        /** How many groups of thrusters are left. */
        public int groups(int i) {
            return results.getInt(at(i) + 116);
        }

        /** Number of a group, as {@link EngineWorld#setThrusters} gave it for each thruster. */
        public int group(int i, int g) {
            return results.getInt(group(i, g, 0));
        }

        /** Share of its full push, below 0 if it pushes the other way. */
        public float share(int i, int g) {
            return results.getFloat(group(i, g, 4));
        }

        /** Its middle in ship coordinates, and its push along the axes of the ship in newtons. */
        public Vector3f middle(int i, int g, Vector3f into) {
            return vector(group(i, g, 8), into);
        }

        public Vector3f push(int i, int g, Vector3f into) {
            return vector(group(i, g, 20), into);
        }

        private int at(int i) {
            checkThread();
            if (i < 0 || i >= flying) {
                throw new IndexOutOfBoundsException("Ship " + i + " of " + flying + " that fly by thrusters");
            }
            return flownAt[i];
        }

        private Vector3f vector(int at, Vector3f into) {
            return into.set(results.getFloat(at), results.getFloat(at + 4), results.getFloat(at + 8));
        }

        private double number(int i, int which) {
            return results.getDouble(at(i) + 8 + 8 * which);
        }

        private int group(int i, int g, int field) {
            int at = at(i);
            if (g < 0 || g >= results.getInt(at + 116)) {
                throw new IndexOutOfBoundsException("Group " + g + " of " + results.getInt(at + 116));
            }
            return at + FLOWN_BYTES + g * GROUP_BYTES + field;
        }
    }

    /** Whose automatic control it is. */
    public enum People {
        HUMAN, DWARVEN, FAE
    }

    /** What is asked of the thrusters of a ship in one tick. Each number goes from -1 to 1. The engine only reads it. */
    public static final class Order {
        /** The levers, for a ship without a control or with one of the first generation. Astern is below 0. */
        public double port;
        public double starboard;
        /** To starboard. */
        public double wheel;
        /** Share of all lift, from 0 to 1, or {@link #AMIDSHIPS}. */
        public double lift = AMIDSHIPS;
        public double bowUp;
        public double starboardDown;
        /** The wish, for a control of the second generation or the third. */
        public double ahead;
        public double toStarboard;
        public double climb;
        public double turnToStarboard;
        /** Of the control that has power now, from 1 to 3, or 0. */
        public int generation;
        public People people = People.HUMAN;
        private double wayX;
        private double wayZ;
        private double most;

        /**
         * She shall not go faster than that along a level direction in the world, whoever steers and whatever is asked.
         * Her thrusters see to it as well as they can, so she may be a little over it, or far over while she still brakes.
         * It takes the place of no other check: where the ground is not known, {@link Waits} holds her.
         *
         * @param most m/s, not below 0
         */
        public Order bound(double wayX, double wayZ, double most) {
            double length = Math.sqrt(wayX * wayX + wayZ * wayZ);
            if (!(length > 1e-9 && length < 1e9 && most >= 0 && most <= MAX_SPEED)) {
                throw new IllegalArgumentException("Bad bound: " + wayX + ", " + wayZ + ", " + most);
            }
            this.wayX = wayX / length;
            this.wayZ = wayZ / length;
            this.most = most;
            return this;
        }

        public Order noBound() {
            wayX = 0;
            wayZ = 0;
            most = 0;
            return this;
        }
    }

    /** Which cells of a ship are thrusters, for {@link #setThrusters}. */
    public static final class Thrusters {
        private final List<int[]> all = new ArrayList<>();
        private double[] shares = new double[16];

        /**
         * @param make  its {@code id} in {@code config/balance/drives.toml}
         * @param wayX  which way the ship is pushed, along one of her own axes. A lift core pushes up however she lies; it
         *              needs some direction all the same
         * @param power share of its power that it gets, from 0 to 1
         */
        public Thrusters add(int x, int y, int z, int make, int wayX, int wayY, int wayZ, double power) {
            if (Math.abs((long) wayX) + Math.abs((long) wayY) + Math.abs((long) wayZ) != 1) {
                throw new IllegalArgumentException("A thruster pushes along one axis, not " + wayX + ", " + wayY + ", " + wayZ);
            }
            if (!(power >= 0 && power <= 1)) {
                throw new IllegalArgumentException("Power is a share from 0 to 1, not " + power);
            }
            if (all.size() == MAX_THRUSTERS) {
                throw new IllegalStateException("More than " + MAX_THRUSTERS + " thrusters");
            }
            if (all.size() == shares.length) {
                shares = Arrays.copyOf(shares, 2 * shares.length);
            }
            shares[all.size()] = power;
            all.add(new int[] {x, y, z, make, wayX, wayY, wayZ});
            return this;
        }

        public int count() {
            return all.size();
        }
    }

    /**
     * A batch that was refused. Nothing of it happened, so the level has to be put right.
     *
     * @param batch its number in the tick, from 0
     * @param x     the first cell at fault, in ship coordinates, if it is about one
     */
    public record Refused(int batch, long ship, String reason, int x, int y, int z) {}

    /** A part that broke off a ship. It has the cells it had there, at the same place in the world, and moves on as it did. */
    public record Split(long ship, long part) {}

    /** What hung on a block of a ship and fell with it, by the key it got. It comes once, also if it had no blocks. */
    public record Fallen(long ship, long key) {}

    /** Takes sections of a ship. The array is used again for the next one. */
    @FunctionalInterface
    public interface Sections {
        /** @param bits 64 words with one bit for each cell, {@code y << 8 | z << 4 | x} */
        void accept(int x, int y, int z, long[] bits);
    }

    @FunctionalInterface
    public interface Lost {
        /** @param crushed whether contact destroyed it. Otherwise it fell off, or was left of a ship that ended. */
        void accept(long ship, int x, int y, int z, int material, boolean crushed);
    }

    /** Takes cells of the world. */
    @FunctionalInterface
    public interface Dug {
        void accept(int x, int y, int z);
    }

    /** Blocks that hang on another, by their place among those added before. */
    private static final class Ties {
        private long[] keys = new long[4];
        /** The cell that carries them, the first of them, how many, and 1 if the tie ends. */
        private int[] numbers = new int[24];
        private int count;

        void add(long key, int x, int y, int z, int from, int until, boolean ends, int most) {
            if (from < 0 || from > until) {
                throw new IllegalArgumentException("There is no block " + from + " of " + until);
            }
            if (count == most) {
                throw new IllegalStateException("More than " + most + " ties");
            }
            if (count == keys.length) {
                keys = Arrays.copyOf(keys, count * 2);
                numbers = Arrays.copyOf(numbers, count * 12);
            }
            keys[count] = key;
            int at = count * 6;
            numbers[at] = x;
            numbers[at + 1] = y;
            numbers[at + 2] = z;
            numbers[at + 3] = from;
            numbers[at + 4] = until - from;
            numbers[at + 5] = ends ? 1 : 0;
            count++;
        }

        void put(ByteBuffer to) {
            for (int i = 0; i < count; i++) {
                to.putLong(keys[i]);
                for (int k = 0; k < 6; k++) {
                    to.putInt(numbers[i * 6 + k]);
                }
            }
        }
    }

    /**
     * Cells of a ship that are something else now, by its own coordinates, where its helm is, and weights that move along
     * with it. All of it happens in the same moment or nothing, so blocks that become a load leave the ship as heavy and as
     * balanced as it was. The last entry for a cell or a load counts. It can be used again after {@link #clear}.
     */
    public static final class Edits {
        private int[] numbers = new int[64];
        private int size;
        private int helm = SAME_HELM;
        private int helmX;
        private int helmY;
        private int helmZ;
        private long[] keys = new long[4];
        /** Weight, place and inertia of each load. */
        private double[] weights = new double[40];
        private final Matrix3d own = new Matrix3d();
        private final Matrix3d turn = new Matrix3d();
        private int[] carriers = new int[12];
        private int loads;
        private final Ties ties = new Ties();

        /** @param material place in the list of materials that came with the ship, from 1, or 0 for no block */
        public Edits set(int x, int y, int z, int material) {
            if (material < 0 || material > MAX_MATERIALS) {
                throw new IllegalArgumentException("There is no material " + material);
            }
            if (size == MAX_SETS * 4) {
                throw new IllegalStateException("More than " + MAX_SETS + " cells");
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

        /** The helm is in this cell now. If the ship breaks, the piece with it stays the ship if it has at least 64 blocks. */
        public Edits helm(int x, int y, int z) {
            helm = HELM_AT;
            helmX = x;
            helmY = y;
            helmZ = z;
            return this;
        }

        public Edits noHelm() {
            helm = NO_HELM;
            helmX = helmY = helmZ = 0;
            return this;
        }

        /**
         * Something that moves with the ship, is no block and has no size to speak of: cargo, fuel. What is wide, like a
         * petal or a turret, needs the other call, or the ship turns far too easily. It replaces the load with the same key
         * and stays until it is replaced or taken away.
         *
         * @param key   your name for it, one of its own on this ship
         * @param at    where its middle is, in ship coordinates
         * @param x     the cell that carries it, with y and z: the piece with this cell keeps the load if the ship breaks
         */
        public Edits load(long key, double kg, Vector3dc at, int x, int y, int z) {
            double atX = at.x();
            double atY = at.y();
            double atZ = at.z();
            // Not a number is not above anything.
            if (!(kg > 0 && kg <= MAX_LOAD_KG)) {
                throw new IllegalArgumentException("A load weighs more than 0 and up to " + MAX_LOAD_KG + " kg, not " + kg);
            }
            if (!(Math.abs(atX - x - 0.5) <= MAX_LOAD_REACH && Math.abs(atY - y - 0.5) <= MAX_LOAD_REACH
                && Math.abs(atZ - z - 0.5) <= MAX_LOAD_REACH)) {
                throw new IllegalArgumentException("A load is too far from the cell that carries it: " + atX + ", " + atY + ", " + atZ);
            }
            own.zero();
            return addLoad(key, kg, atX, atY, atZ, x, y, z);
        }

        /**
         * The same for blocks that left the hull and move on their own: a petal, a ring, a turret. In the batch that takes
         * them away, with their middle where it was and no turn, the ship stays as heavy, as balanced and as hard to turn as
         * before. Send it again whenever it has moved.
         *
         * @param at   where its middle is now, in ship coordinates
         * @param turn how it is turned now against the way it lay when it was added up, along the axes of the ship
         */
        public Edits load(long key, Moving what, Vector3dc at, Quaterniondc turn, int x, int y, int z) {
            double qx = turn.x();
            double qy = turn.y();
            double qz = turn.z();
            double qw = turn.w();
            double length = qx * qx + qy * qy + qz * qz + qw * qw;
            // Written so that something that is not a number fails too.
            if (!(Math.abs(length - 1) < 1e-3)) {
                throw new IllegalArgumentException("The turn of a load is no rotation: " + qx + ", " + qy + ", " + qz + ", " + qw);
            }
            load(key, what.kg(), at, x, y, z);
            double scale = 2 / length;
            this.turn.set(
                1 - scale * (qy * qy + qz * qz), scale * (qx * qy + qz * qw), scale * (qx * qz - qy * qw),
                scale * (qx * qy - qz * qw), 1 - scale * (qx * qx + qz * qz), scale * (qy * qz + qx * qw),
                scale * (qx * qz + qy * qw), scale * (qy * qz - qx * qw), 1 - scale * (qx * qx + qy * qy)
            );
            what.inertia(own);
            this.turn.mul(own, own);
            own.mul(this.turn.transpose());
            putOwn(loads - 1);
            return this;
        }

        private void putOwn(int load) {
            int i = load * 10 + 4;
            weights[i] = own.m00;
            weights[i + 1] = own.m11;
            weights[i + 2] = own.m22;
            weights[i + 3] = own.m01;
            weights[i + 4] = own.m12;
            weights[i + 5] = own.m20;
        }

        /** Takes a load away. Name the cell that carried it, or any other in the box of the ship. */
        public Edits noLoad(long key, int x, int y, int z) {
            own.zero();
            return addLoad(key, 0, x + 0.5, y + 0.5, z + 0.5, x, y, z);
        }

        private Edits addLoad(long key, double kg, double atX, double atY, double atZ, int x, int y, int z) {
            if (loads == MAX_LOADS) {
                throw new IllegalStateException("More than " + MAX_LOADS + " loads");
            }
            if (loads == keys.length) {
                keys = Arrays.copyOf(keys, loads * 2);
                weights = Arrays.copyOf(weights, loads * 20);
                carriers = Arrays.copyOf(carriers, loads * 6);
            }
            keys[loads] = key;
            weights[loads * 10] = kg;
            weights[loads * 10 + 1] = atX;
            weights[loads * 10 + 2] = atY;
            weights[loads * 10 + 3] = atZ;
            putOwn(loads);
            carriers[loads * 3] = x;
            carriers[loads * 3 + 1] = y;
            carriers[loads * 3 + 2] = z;
            loads++;
            return this;
        }

        /**
         * Hangs blocks on another one, like a plate on the hull. They weigh, collide and break like others, but hold nothing
         * together. When the block they hang on goes, they fall in the same tick, see {@link Ships#fallen}, unless another is
         * in its cell by then. When it breaks off with a part, they do too, under the same key.
         *
         * <p>A block belongs to the tie that named it last. A tie with the same key is replaced, and blocks of the old one
         * that are not named again are part of the hull. So to move it to another block, set all of its blocks again; if
         * that comes in the tick in which the old block goes, they stay.
         *
         * <p>The tie itself lives until the block it hangs on goes or {@link #untie} ends it. It may have no blocks of its
         * own, because others named them all, or lose them all. It still falls and is told like any other. So when you take
         * such a thing away yourself, end its tie too.
         *
         * @param key  your name for it, one of its own on this ship. Loads have names of their own.
         * @param x    the cell of the block they hang on, with y and z. It must not hang on another itself.
         * @param from {@link #count} before the first of them was set. All that were set since then hang on it, or none.
         */
        public Edits tie(long key, int x, int y, int z, int from) {
            ties.add(key, x, y, z, from, count(), false, MAX_TIES);
            return this;
        }

        /** Ends a tie. Its blocks stay and are part of the hull. If there is none with that key, nothing happens. */
        public Edits untie(long key) {
            ties.add(key, 0, 0, 0, count(), count(), true, MAX_TIES);
            return this;
        }

        public Edits clear() {
            size = 0;
            loads = 0;
            ties.count = 0;
            helm = SAME_HELM;
            helmX = helmY = helmZ = 0;
            return this;
        }

        public int count() {
            return size / 4;
        }
    }

    /**
     * Blocks that leave the hull together and then move on their own, added up: how heavy they are, where their middle is and
     * how hard they are to turn around it. Give the weights that the ship had for them.
     */
    public static final class Moving {
        /** All sums are counted from the first cell, so they are exact. */
        private int fromX;
        private int fromY;
        private int fromZ;
        private long kg;
        private long sumX;
        private long sumY;
        private long sumZ;
        private long sumXx;
        private long sumYy;
        private long sumZz;
        private long sumXy;
        private long sumYz;
        private long sumZx;

        /** A full cube in a cell of the ship. */
        public Moving add(int x, int y, int z, int kg) {
            if (kg <= 0 || this.kg + kg > MAX_LOAD_KG) {
                throw new IllegalArgumentException("A load weighs more than 0 and up to " + MAX_LOAD_KG + " kg");
            }
            if (this.kg == 0) {
                fromX = x;
                fromY = y;
                fromZ = z;
            }
            long dx = (long) x - fromX;
            long dy = (long) y - fromY;
            long dz = (long) z - fromZ;
            if (Math.abs(dx) > MAX_LOAD_REACH || Math.abs(dy) > MAX_LOAD_REACH || Math.abs(dz) > MAX_LOAD_REACH) {
                throw new IllegalArgumentException("Too far from the first cell: " + x + ", " + y + ", " + z);
            }
            this.kg += kg;
            sumX += kg * dx;
            sumY += kg * dy;
            sumZ += kg * dz;
            sumXx += kg * dx * dx;
            sumYy += kg * dy * dy;
            sumZz += kg * dz * dz;
            sumXy += kg * dx * dy;
            sumYz += kg * dy * dz;
            sumZx += kg * dz * dx;
            return this;
        }

        public double kg() {
            return kg;
        }

        /** Its middle when it was added up, in ship coordinates. */
        public Vector3d middle(Vector3d into) {
            if (kg == 0) {
                throw new IllegalStateException("It has no blocks");
            }
            return into.set(fromX + 0.5 + (double) sumX / kg, fromY + 0.5 + (double) sumY / kg, fromZ + 0.5 + (double) sumZ / kg);
        }

        /** Around its middle, as it was added up. Every cube adds a sixth of its weight of its own. */
        private void inertia(Matrix3d into) {
            double xx = about(sumXx, sumX, sumX);
            double yy = about(sumYy, sumY, sumY);
            double zz = about(sumZz, sumZ, sumZ);
            double xy = -about(sumXy, sumX, sumY);
            double yz = -about(sumYz, sumY, sumZ);
            double zx = -about(sumZx, sumZ, sumX);
            double cubes = kg / 6.0;
            into.set(yy + zz + cubes, xy, zx, xy, xx + zz + cubes, yz, zx, yz, xx + yy + cubes);
        }

        private double about(long products, long a, long b) {
            return products - (double) a * b / kg;
        }
    }

    /**
     * The blocks of a ship to be: full solid cubes in its own coordinates. They are written down as the engine reads them, so
     * that a ship with hundreds of thousands costs little more than the engine's own work when it goes in.
     */
    public static final class Blocks {
        /** Room before the blocks for the numbers of the ship and its materials. */
        private static final int FRONT = HULL_HEADER + MAX_MATERIALS * MATERIAL_BYTES;
        private ByteBuffer bytes;
        private final Ties ties = new Ties();

        public Blocks() {
            this(256);
        }

        /** @param expected how many there will be; more is no fault */
        public Blocks(int expected) {
            bytes = buffer(FRONT + Math.clamp(expected, 1, MAX_BLOCKS) * BLOCK_BYTES).position(FRONT);
        }

        private void makeRoom(int more) {
            if (bytes.remaining() < more) {
                bytes = buffer(Math.max(bytes.position() + more, 2 * bytes.capacity())).put(bytes.flip());
            }
        }

        /** Hangs all blocks that were added since number {@code from} on the one at x, y, z, like {@link Edits#tie}. No cell may be added twice. */
        public Blocks tie(long key, int x, int y, int z, int from) {
            ties.add(key, x, y, z, from, count(), false, MAX_SHIP_TIES);
            return this;
        }

        /** @param material place in the list of materials, from 1 */
        public Blocks add(int x, int y, int z, int material) {
            if (count() == MAX_BLOCKS) {
                throw new IllegalArgumentException("More than " + MAX_BLOCKS + " blocks");
            }
            makeRoom(BLOCK_BYTES);
            bytes.putInt(x).putInt(y).putInt(z).putInt(material);
            return this;
        }

        public int count() {
            return (bytes.position() - FRONT) / BLOCK_BYTES;
        }

        /** All that the engine wants to know, up to the position of what comes back. More blocks may be added afterwards. */
        private ByteBuffer written(List<Material> materials) {
            int count = count();
            makeRoom(ties.count * TIE_BYTES);
            int start = FRONT - materials.size() * MATERIAL_BYTES - HULL_HEADER;
            int end = bytes.position() + ties.count * TIE_BYTES;
            ByteBuffer in = bytes.slice(start, end - start).order(ByteOrder.LITTLE_ENDIAN);
            in.putInt(ABI).putInt(ties.count).putInt(materials.size()).putInt(count);
            for (Material m : materials) {
                in.putInt(m.kg).putInt(0).putDouble(m.strength).putLong(m.key);
            }
            in.position(in.position() + count * BLOCK_BYTES);
            ties.put(in);
            return in;
        }
    }

    /**
     * A hull that is built and waits to join a world. To build it is nearly all the work of bringing in a ship, and it
     * touches no world, so any thread may do it, also a virtual one. One thread at a time may use it. It lies outside of
     * Java's memory: {@link #join} uses it up, or somebody has to close it.
     */
    public static final class Hull implements AutoCloseable {
        private final long handle;
        private final Inserted made;
        private boolean gone;

        private Hull(long handle, Inserted made) {
            this.handle = handle;
            this.made = made;
        }

        /**
         * Refuses what is no ship: no blocks, two in one cell, or blocks in more than one piece. No world notices.
         *
         * @param table  its materials; blocks name them by their place in it, from 1
         * @param blocks belong to the engine until this is over
         */
        public static Hull build(List<Material> table, Blocks blocks) {
            List<Material> materials = List.copyOf(table);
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
            NativeSimLoader.ensureLoaded();
            ByteBuffer in = blocks.written(materials);
            ByteBuffer out = buffer(BUILT_BYTES);
            long status = nativeBuild(in, in.position(), out, BUILT_BYTES);
            if ((int) status == FAULT) {
                throw new IllegalStateException("The ship engine failed over the hull of a ship to be");
            }
            if (status != OK) {
                throw refused("A hull with this many blocks: ", blocks.count(), status);
            }
            return new Hull(out.getLong(0), new Inserted(out.getLong(8), out.getLong(16)));
        }

        /** What the engine made of the blocks. */
        public Inserted made() {
            return made;
        }

        private long use() {
            if (gone) {
                throw new IllegalStateException("This hull joined a world already, or was closed");
            }
            gone = true;
            return handle;
        }

        /** Gives it back if it has not joined a world. */
        @Override
        public void close() {
            if (!gone) {
                long status = nativeDiscard(use());
                if (status != OK) {
                    throw refused("Giving back hull ", handle, status);
                }
            }
        }

        /** How many hulls the library holds that neither joined a world nor were given back. For tests. */
        public static int waiting() {
            NativeSimLoader.ensureLoaded();
            return nativeHullsWaiting();
        }
    }

    private EngineWorld(int threads, int low, int high, boolean crushing) {
        this.low = low;
        this.high = high;
        handle = nativeCreate(threads, low, high, crushing);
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
     * @param crushing whether collisions break blocks of ships and ground that is {@link Ground#SOFT}. Then what
     *                 {@link #lost} and {@link #dug} name has to go from the level after each tick.
     */
    public static EngineWorld open(int threads, int low, int high, boolean crushing) {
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
        return new EngineWorld(threads, low, high, crushing);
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
     * Builds a hull and puts the ship into the world, all at once. For small ships; the hull of a large one is better
     * built beside the tick, see {@link Slipway}.
     *
     * @param table    its materials; blocks name them by their place in it, from 1
     */
    public Inserted insert(
        long id, List<Material> table, Blocks blocks, Vector3dc position, Quaterniondc attitude, Vector3dc velocity, Vector3dc spin
    ) throws EngineFault {
        check();
        Hull hull = Hull.build(table, blocks);
        join(id, hull, position, attitude, velocity, spin);
        return hull.made;
    }

    /**
     * Puts a ship into the world, with a hull that was built before. That takes some microseconds, whatever its size. The
     * hull is used up, also if the ship is refused. The id must never have named another ship.
     *
     * @param position of the ship's own (0, 0, 0)
     * @param velocity of its centre of mass
     */
    public void join(long id, Hull hull, Vector3dc position, Quaterniondc attitude, Vector3dc velocity, Vector3dc spin) throws EngineFault {
        try (hull) {
            // Whoever reads them out may call this world, so they come before anything else.
            Vector3d place = new Vector3d(position);
            Quaterniond turn = new Quaterniond(attitude);
            Vector3d speed = new Vector3d(velocity);
            Vector3d turning = new Vector3d(spin);
            check();
            if (id < 0) {
                throw new IllegalArgumentException("Ship ids start at 0, not at " + id);
            }
            joining.clear().putInt(ABI).putInt(0).putLong(id).putLong(hull.handle);
            put(joining, place);
            put(joining, turn);
            put(joining, speed);
            put(joining, turning);
            hull.use();
            judge("Ship ", id, nativeJoin(handle, joining, JOIN_BYTES));
        }
        int at = -1 - find(id);
        System.arraycopy(ids, at, ids, at + 1, ships - at);
        System.arraycopy(steered, at, steered, at + 1, ships - at);
        System.arraycopy(fitted, at, fitted, at + 1, ships - at);
        ids[at] = id;
        steered[at] = false;
        fitted[at] = false;
        ships++;
    }

    /** Takes back what was asked of a ship for the next tick, all of it or only the order to its thrusters. */
    private void dropCommands(long id, boolean onlyOrder) {
        int kept = 0;
        for (int i = 0; i < count; i++) {
            int from = TICK_HEADER + i * COMMAND_BYTES;
            if (commands.getLong(from) != id || onlyOrder && commands.getInt(from + 8) != DRIVE) {
                commands.put(TICK_HEADER + kept++ * COMMAND_BYTES, commands, from, COMMAND_BYTES);
            } else if (onlyOrder) {
                steered[find(id)] = false;
            }
        }
        count = kept;
    }

    /** Takes a ship out, with what was asked of it for the next tick. */
    public void remove(long id) throws EngineFault {
        check();
        judge("Removing ship ", id, nativeRemove(handle, id));
        int at = find(id);
        ships--;
        System.arraycopy(ids, at + 1, ids, at, ships - at);
        System.arraycopy(steered, at + 1, steered, at, ships - at);
        System.arraycopy(fitted, at + 1, fitted, at, ships - at);
        dropCommands(id, false);
        for (int i = 0, from = 0; i < batches; i++) {
            if (changes.getLong(from) == id) {
                changes.putInt(from + 8, NOTHING);
            }
            from += BATCH_BYTES + changes.getInt(from + 12) * SET_BYTES + changes.getInt(from + 32) * LOAD_BYTES
                + changes.getInt(from + 36) * TIE_BYTES;
        }
    }

    /**
     * Sets cells of a ship to what the level has there now, in the next tick, before anything is steered or pushed. If that
     * cannot be, {@link Ships#refused} says so after the tick. What it cuts loose breaks off in the same tick, or in one of
     * the next if much breaks at once or too few ids are left.
     */
    public void edit(long id, Edits edits) {
        batch(id, BUILD, edits);
    }

    /**
     * Shoots cells of a ship away; the materials do not matter, and a cell without a block does no harm. A ship of which
     * fewer than 8 blocks are left ends.
     */
    public void damage(long id, Edits edits) {
        if (edits.helm != SAME_HELM || edits.loads > 0 || edits.ties.count > 0) {
            throw new IllegalArgumentException("Damage moves neither the helm nor loads nor ties");
        }
        batch(id, DAMAGE, edits);
    }

    /** How many batches, and how many cells, loads and ties in all, still fit into this tick. */
    public int batchesLeft() {
        check();
        return MAX_BATCHES - batches;
    }

    public int setsLeft() {
        check();
        return MAX_SETS - sets;
    }

    public int loadsLeft() {
        check();
        return MAX_LOADS - loads;
    }

    public int tiesLeft() {
        check();
        return MAX_TIES - ties;
    }

    private void batch(long id, int kind, Edits edits) {
        check();
        known(id);
        if (batches == MAX_BATCHES || edits.count() > MAX_SETS - sets || edits.loads > MAX_LOADS - loads
            || edits.ties.count > MAX_TIES - ties) {
            throw new IllegalStateException(
                "More than " + MAX_BATCHES + " batches, " + MAX_SETS + " cells, " + MAX_LOADS + " loads or " + MAX_TIES + " ties in one tick"
            );
        }
        changes.putLong(id).putInt(kind).putInt(edits.count());
        changes.putInt(edits.helm).putInt(edits.helmX).putInt(edits.helmY).putInt(edits.helmZ);
        changes.putInt(edits.loads).putInt(edits.ties.count);
        for (int i = 0; i < edits.size; i++) {
            changes.putInt(edits.numbers[i]);
        }
        for (int i = 0; i < edits.loads; i++) {
            changes.putLong(edits.keys[i]);
            for (int k = 0; k < 10; k++) {
                changes.putDouble(edits.weights[i * 10 + k]);
            }
            for (int k = 0; k < 3; k++) {
                changes.putInt(edits.carriers[i * 3 + k]);
            }
            changes.putInt(0);
        }
        edits.ties.put(changes);
        ties += edits.ties.count;
        batches++;
        sets += edits.count();
        loads += edits.loads;
    }

    /**
     * Gives the engine ids for parts, from the first up to {@code until}, that one excluded. They lie above all it got before.
     * Nobody else may ever use them, so they are stored as gone before this is called; {@link ShipIds} does that.
     */
    public void grant(long from, long until) throws EngineFault {
        check();
        judge("Granting ids from ", from, nativeGrant(handle, from, until));
        idsLeft += until - from;
    }

    /** Ids that no part has taken yet. A ship that may need more than there are stays whole until there are enough. */
    public long idsLeft() {
        check();
        return idsLeft;
    }

    /** Tells which cells of a ship hold a block now, section by section, leaving out empty ones. */
    public void cells(long id, Sections to) throws EngineFault {
        check();
        known(id);
        ByteBuffer out = telling ? buffer(more.capacity()) : more;
        long status = nativeCells(handle, id, out, out.capacity());
        if ((int) status == SIZE) {
            out = buffer(CELLS_HEADER + (int) (status >>> 32) * SECTION_BYTES);
            status = nativeCells(handle, id, out, out.capacity());
        }
        judge("Cells of ship ", id, status);
        long[] bits = new long[64];
        int at = CELLS_HEADER;
        boolean outer = telling;
        telling = true;
        try {
            for (int left = out.getInt(4); left > 0; left--) {
                for (int i = 0; i < 64; i++) {
                    bits[i] = out.getLong(at + 16 + i * 8);
                }
                to.accept(out.getInt(at), out.getInt(at + 4), out.getInt(at + 8), bits);
                at += SECTION_BYTES;
            }
        } finally {
            telling = outer;
        }
    }

    /** Names the blocks that {@link Ships#lost} counts, each once, by the ship they belonged to. Good until the next tick. */
    public void lost(Lost to) throws EngineFault {
        check();
        if (lost == 0) {
            return;
        }
        int bytes = lost * LOST_BYTES;
        ByteBuffer out = !telling && bytes <= more.capacity() ? more : buffer(bytes);
        judge("Lost blocks of tick ", tick, nativeLost(handle, out, bytes));
        boolean outer = telling;
        telling = true;
        try {
            for (int at = 0; at < bytes; at += LOST_BYTES) {
                to.accept(out.getLong(at), out.getInt(at + 8), out.getInt(at + 12), out.getInt(at + 16), out.getInt(at + 20), out.getInt(at + 24) != 0);
            }
        } finally {
            telling = outer;
        }
    }

    /**
     * Names the cells of the ground that {@link Ships#dug} counts, each once. The engine has taken them out already, so do not
     * send that change back. To keep a block, send its cell again with {@link #setCell}. Good until the next tick.
     */
    public void dug(Dug to) throws EngineFault {
        check();
        if (dug == 0) {
            return;
        }
        int bytes = dug * DUG_BYTES;
        ByteBuffer out = !telling && bytes <= more.capacity() ? more : buffer(bytes);
        judge("Dug cells of tick ", tick, nativeDug(handle, out, bytes));
        boolean outer = telling;
        telling = true;
        try {
            for (int at = 0; at < bytes; at += DUG_BYTES) {
                to.accept(out.getInt(at), out.getInt(at + 4), out.getInt(at + 8));
            }
        } finally {
            telling = outer;
        }
    }

    /** Place of a ship in {@link #ids}, or where it would be, as {@link Arrays#binarySearch} tells it. */
    private int find(long id) {
        return Arrays.binarySearch(ids, 0, ships, id);
    }

    /**
     * Steers a ship during the next tick, once per ship. Without this a ship that has no thrusters falls. Those it has push
     * nothing meanwhile, but are told as if they carried her, and so are ready when an {@link #order} comes.
     *
     * @param velocity world velocity to reach, m/s
     * @param facing   attitude to hold
     * @param maxAccel strongest push, m/s², on top of the lift
     * @param maxTurn  strongest turn, rad/s²
     * @param lift     share of the weight that is carried, 0 to 1
     */
    public void steer(long id, Vector3dc velocity, Quaterniondc facing, double maxAccel, double maxTurn, double lift) {
        // All numbers are read once and first. Whose vector it is may do anything meanwhile, even call this world.
        double vx = velocity.x();
        double vy = velocity.y();
        double vz = velocity.z();
        double qx = facing.x();
        double qy = facing.y();
        double qz = facing.z();
        double qw = facing.w();
        check();
        within("velocity", vx, vy, vz, MAX_SPEED);
        double length = qx * qx + qy * qy + qz * qz + qw * qw;
        // Written so that something that is not a number fails too.
        if (!(Math.abs(length - 1) < 1e-3)) {
            throw new IllegalArgumentException("The attitude to hold is no rotation: " + qx + ", " + qy + ", " + qz + ", " + qw);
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
        commands.putDouble(vx).putDouble(vy).putDouble(vz);
        commands.putDouble(qx).putDouble(qy).putDouble(qz).putDouble(qw);
        commands.putDouble(maxAccel).putDouble(maxTurn).putDouble(lift);
        zeros(6);
        steered[ship] = true;
        count++;
    }

    /**
     * Says which cells of a ship are thrusters, instead of all that was said before; none gives them up. It counts at once,
     * also right after the ship joined, and in flight: those that stay go on pushing as they did. A thruster whose block is
     * lost drops out by itself. One that is named where there is no block is left out.
     *
     * @param bow which of the ship's own axes her bow lies along: 0 for x, 1 for -z, 2 for -x, 3 for z
     * @return the number of its group for each thruster, as {@link Flown#group} names it, or -1 for one that is left out
     */
    public int[] setThrusters(long id, int bow, Thrusters thrusters) throws EngineFault {
        check();
        known(id);
        if (bow < 0 || bow > 3) {
            throw new IllegalArgumentException("The bow lies along one of four axes, not " + bow);
        }
        int count = thrusters.count();
        ByteBuffer in = buffer(FIT_HEADER + count * THRUSTER_BYTES);
        in.putInt(ABI).putInt(count).putLong(id).putInt(bow).putInt(0);
        for (int i = 0; i < count; i++) {
            for (int number : thrusters.all.get(i)) {
                in.putInt(number);
            }
            in.putInt(0).putDouble(thrusters.shares[i]);
        }
        ByteBuffer out = buffer(4 * Math.max(count, 1));
        judge("Thrusters of ship ", id, nativeFit(handle, in, in.capacity(), out, out.capacity()));
        fitted[find(id)] = count > 0;
        if (count == 0) {
            dropCommands(id, true);
        }
        int[] groups = new int[count];
        out.asIntBuffer().get(groups);
        return groups;
    }

    /**
     * Gives the thrusters of a ship their power, a share from 0 to 1 for each that was named, in that order. It is a call of
     * its own, for when the supply changes and not for every tick.
     */
    public void setPower(long id, double[] shares) throws EngineFault {
        check();
        known(id);
        if (shares.length > MAX_THRUSTERS) {
            throw new IllegalArgumentException("More than " + MAX_THRUSTERS + " shares: " + shares.length);
        }
        int bytes = 8 * shares.length;
        ByteBuffer in = !telling && bytes <= more.capacity() ? more : buffer(bytes);
        for (int i = 0; i < shares.length; i++) {
            in.putDouble(8 * i, shares[i]);
        }
        judge("Power for ship ", id, nativePower(handle, id, in, bytes));
    }

    /**
     * Asks the thrusters of a ship to fly her during the next tick, once per ship and instead of {@link #steer}. Without
     * either the engines stop, the wheel goes amidships, and a control that has power holds her.
     */
    public void order(long id, Order order) {
        check();
        lever(order.port);
        lever(order.starboard);
        lever(order.wheel);
        lever(order.bowUp);
        lever(order.starboardDown);
        lever(order.ahead);
        lever(order.toStarboard);
        lever(order.climb);
        lever(order.turnToStarboard);
        if (!(order.lift == AMIDSHIPS || order.lift >= 0 && order.lift <= 1)) {
            throw new IllegalArgumentException("The lift is a share from 0 to 1 or amidships, not " + order.lift);
        }
        if (order.generation < 0 || order.generation > 3) {
            throw new IllegalArgumentException("No control has the generation " + order.generation);
        }
        int ship = known(id);
        if (!fitted[ship]) {
            throw new IllegalArgumentException("This ship has no thrusters: " + id);
        }
        if (steered[ship]) {
            throw new IllegalArgumentException("There is a helm for this ship already: " + id);
        }
        command(id, DRIVE);
        commands.putDouble(order.port).putDouble(order.starboard).putDouble(order.wheel).putDouble(order.lift);
        commands.putDouble(order.bowUp).putDouble(order.starboardDown);
        commands.putDouble(order.ahead).putDouble(order.toStarboard).putDouble(order.climb).putDouble(order.turnToStarboard);
        commands.putDouble(order.generation).putDouble(order.people.ordinal());
        commands.putDouble(order.wayX).putDouble(order.wayZ).putDouble(order.most).putDouble(0);
        steered[ship] = true;
        count++;
    }

    /** Pushes a ship during the next tick, in newton seconds along its own axes, at a point in its own coordinates. */
    public void push(long id, Vector3dc point, Vector3dc impulse) {
        double px = point.x();
        double py = point.y();
        double pz = point.z();
        double ix = impulse.x();
        double iy = impulse.y();
        double iz = impulse.z();
        check();
        within("point", px, py, pz, MAX_REACH);
        within("impulse", ix, iy, iz, MAX_IMPULSE);
        known(id);
        command(id, PUSH);
        commands.putDouble(px).putDouble(py).putDouble(pz);
        commands.putDouble(ix).putDouble(iy).putDouble(iz);
        zeros(10);
        count++;
    }

    private int known(long id) {
        int ship = find(id);
        if (ship < 0) {
            throw new IllegalArgumentException("No such ship: " + id);
        }
        return ship;
    }

    private static void lever(double says) {
        if (!(Math.abs(says) <= 1)) {
            throw new IllegalArgumentException("A lever goes from -1 to 1, not to " + says);
        }
    }

    private void zeros(int numbers) {
        for (int i = 0; i < numbers; i++) {
            commands.putDouble(0);
        }
    }

    /** Begins a command. Its sixteen numbers follow, and then it counts. */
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
        long status = nativeTick(
            handle, commands, length, ground, ground.position(), changes, changes.position(), results, results.capacity()
        );
        if ((int) status == FAULT) {
            throw fault(results);
        }
        judge("Tick ", tick, status);
        count = 0;
        rough = 0;
        plain = 0;
        ground.clear();
        batches = 0;
        sets = 0;
        loads = 0;
        ties = 0;
        changes.clear();
        Arrays.fill(steered, 0, ships, false);
        seen = results.getInt(4);
        tick = results.getLong(8);
        readNews();
        return view;
    }

    /** Reads what came besides the ships. In most ticks that is nothing. */
    private void readNews() throws EngineFault {
        ships = seen;
        for (int i = 0; i < ships; i++) {
            ids[i] = results.getLong(TICKED_HEADER + i * SHIP_BYTES);
        }
        int refusals = results.getInt(20);
        int parts = results.getInt(24);
        int ends = results.getInt(28);
        lost = results.getInt(32);
        int fell = results.getInt(36);
        idsLeft = results.getLong(40);
        dug = results.getInt(48);
        int at = TICKED_HEADER + seen * SHIP_BYTES;
        refused = refusals == 0 ? List.of() : new ArrayList<>();
        for (int i = 0; i < refusals; i++, at += REFUSED_BYTES) {
            refused.add(new Refused(
                results.getInt(at), results.getLong(at + 8), reason(results.getInt(at + 4)), results.getInt(at + 16), results.getInt(at + 20),
                results.getInt(at + 24)
            ));
        }
        splits = parts == 0 ? List.of() : new ArrayList<>();
        for (int i = 0; i < parts; i++, at += SPLIT_BYTES) {
            splits.add(new Split(results.getLong(at), results.getLong(at + 8)));
        }
        ended = ends == 0 ? List.of() : new ArrayList<>();
        for (int i = 0; i < ends; i++, at += ENDED_BYTES) {
            ended.add(results.getLong(at));
        }
        flying = results.getInt(52);
        Arrays.fill(fitted, 0, ships, false);
        if (flying > flownAt.length) {
            flownAt = new int[Math.max(flying, 2 * flownAt.length)];
        }
        for (int i = 0; i < flying; i++) {
            flownAt[i] = at;
            fitted[find(results.getLong(at))] = true;
            at += FLOWN_BYTES + results.getInt(at + 116) * GROUP_BYTES;
        }
        fallen = fell == 0 ? List.of() : readFallen(fell);
    }

    private List<Fallen> readFallen(int fell) throws EngineFault {
        int bytes = fell * FALLEN_BYTES;
        ByteBuffer out = !telling && bytes <= more.capacity() ? more : buffer(bytes);
        judge("Fallen ties of tick ", tick, nativeFallen(handle, out, bytes));
        List<Fallen> ties = new ArrayList<>(fell);
        for (int at = 0; at < bytes; at += FALLEN_BYTES) {
            ties.add(new Fallen(out.getLong(at), out.getLong(at + 8)));
        }
        return ties;
    }

    private void forgetNews() {
        seen = 0;
        flying = 0;
        lost = 0;
        dug = 0;
        refused = List.of();
        splits = List.of();
        ended = List.of();
        fallen = List.of();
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
        forgetNews();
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
        forgetNews();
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
        return new IllegalArgumentException(what + which + " was refused: " + reason((int) status) + " (" + (status >>> 32) + ")");
    }

    private static String reason(int code) {
        return code >= 0 && code < REASONS.length ? REASONS[code] : "status " + code;
    }

    private static void within(String name, double x, double y, double z, double most) {
        // Not a number is not below anything.
        if (!(Math.abs(x) <= most && Math.abs(y) <= most && Math.abs(z) <= most)) {
            throw new IllegalArgumentException("Bad " + name + ": " + x + ", " + y + ", " + z);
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

    private static native long nativeCreate(int threads, int low, int high, boolean crushing);

    private static native long nativeClose(long world);

    private static native long nativeBuild(ByteBuffer in, int inLength, ByteBuffer out, int outLength);

    private static native long nativeDiscard(long hull);

    private static native int nativeHullsWaiting();

    private static native long nativeJoin(long world, ByteBuffer in, int inLength);

    private static native long nativeFit(long world, ByteBuffer in, int inLength, ByteBuffer out, int outLength);

    private static native long nativePower(long world, long ship, ByteBuffer in, int inLength);

    private static native long nativeTick(
        long world, ByteBuffer in, int inLength, ByteBuffer ground, int groundLength, ByteBuffer changes, int changesLength, ByteBuffer out,
        int outLength
    );

    private static native long nativeGrant(long world, long from, long until);

    private static native long nativeCells(long world, long ship, ByteBuffer out, int outLength);

    private static native long nativeLost(long world, ByteBuffer out, int outLength);

    private static native long nativeDug(long world, ByteBuffer out, int outLength);

    private static native long nativeFallen(long world, ByteBuffer out, int outLength);

    private static native long nativeRemove(long world, long ship);

    private static native long nativeRecords(long world, ByteBuffer out, int outLength);

    private static native long nativeFailNextTick(long world);
}
