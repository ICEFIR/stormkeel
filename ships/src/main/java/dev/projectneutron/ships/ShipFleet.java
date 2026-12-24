package dev.projectneutron.ships;

import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.ship.EngineFault;
import dev.projectneutron.neutron.ship.EngineWorld;
import dev.projectneutron.neutron.ship.Slipway;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3i;
import org.slf4j.Logger;

/**
 * All flying ships of one dimension and the engine world that moves them. One step per server tick for all, and all poses
 * are read together right after it. If the engine fails, its world is lost: the ships stay where they last were, and the
 * game goes on.
 */
final class ShipFleet implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final double TICK_SECONDS = 0.05;
    /** Metres per second squared, and radians per second squared: gentle enough to walk aboard. */
    private static final double MAX_PUSH = 3;
    private static final double MAX_TURN = 0.5;
    /** The same for a ship that slows down because the land ahead is not loaded. A rider still stands safely. */
    static final double BRAKE = 6;
    /** Blocks that a ship looks ahead for land at most: enough to stop from 72 m/s. One that a blow has thrown harder may be stopped hard. */
    private static final double FARTHEST = 512;
    /** Seconds by which a ship follows late what it is steered to. */
    private static final double STEER_LAG = 1;
    /** Blocks between the ship at rest and land that it would have to wait for. */
    private static final double GAP = 2;
    private static final String FAILED = "The ship engine failed. All ships of this dimension stand still; you can leave them safely.";

    /** Blocks around a ship in which another is woken, besides the way it flies in a second. */
    private static final double NEAR = 8;
    /** Slower than this, in metres per second, is standing still. */
    private static final double STILL = 0.05;
    private static final int CALM_TICKS = 40;

    /** @param point in coordinates of the ship, while the impulse goes along the axes of the world */
    private record Push(Vector3d point, Vec3 impulse) {}

    /** One ship under way. */
    private static final class Flight implements ShipMotion {
        private final ServerShip ship;
        private Course course;
        private long ticks;
        /** Nobody has launched it. It is in the engine only because something may touch it, and holds its place there. */
        private boolean resting;
        /** For how many ticks nothing has been near a resting ship and it has not moved. */
        private int calm;
        private ShipPose pose;
        /** Of its fastest block, in metres per second, at most. */
        private double speed;
        /** Whether the ground keeps it from moving, and for how many ticks. */
        private EngineWorld.Waits waits = EngineWorld.Waits.NO;
        private int waited;
        private Vector3i inside = new Vector3i();
        /** Of its centre, in metres per second. */
        private Vec3 velocity = Vec3.ZERO;
        /** In kilograms, as the engine has it. */
        private double mass;
        /** The most that one of its blocks weighs. */
        private int heaviest;
        /** At least as far as from any place aboard to its furthest corner. */
        private final double reach;
        /** Cells that are gone from the level and that the engine has not been told of. */
        private final Deque<BlockPos> damage = new ArrayDeque<>();
        private final Deque<Push> pushes = new ArrayDeque<>();
        /** Those of them that the engine has got for this tick. If it holds the ship back in that tick, it has forgotten them. */
        private final List<Push> told = new ArrayList<>();
        /** Metres per second by which the pushes make it faster than we thought. We do not know how easily a hull turns, but the engine does. */
        private double wilder;
        /** For how many ticks it has rested before land that is not loaded. */
        private int atEdge;
        /** Orders of its helm that the engine could not take. Only the first one is told. */
        private int wrong;
        /** What its thrusters did in the last tick, or null if it has none. */
        @Nullable
        private ShipDrive drive;

        private Flight(ServerShip ship, Course course) {
            this.ship = ship;
            this.course = course;
            this.pose = ship.pose();
            this.reach = Vec3.atLowerCornerOf(ship.size).length();
        }

        @Override
        public ShipPose poseAt(long tick) {
            return pose;
        }
    }

    /** A ship whose blocks are read for the engine, and then built into a hull if it is large. Until that is done it stands where it is. */
    private static final class Reading {
        private final ServerShip ship;
        private HullBlocks hull;
        /** From when all is read until it joins. A small one goes without. */
        @Nullable
        private Slipway.Launch launch;
        /** What it does as soon as it is in the engine, or null if nobody has launched it. */
        @Nullable
        private Course course;
        /** Cells that were shot away in the meantime. They may have been read before that. */
        private final List<BlockPos> damage = new ArrayList<>();
        /** Why the engine did not take it. */
        @Nullable
        private String refused;

        private Reading(ServerShip ship, @Nullable Course course, int mostBlocks) {
            this.ship = ship;
            this.course = course;
            hull = new HullBlocks(ship, mostBlocks);
        }
    }

    /** Where a ship is, and how fast it is or soon will be. */
    private record Way(ServerShip ship, AABB box, double speed) {
        private AABB in(double seconds) {
            return box.inflate(NEAR + speed * seconds);
        }
    }

    private final EngineWorld engine;
    final ShipGround ground;
    private final HullBlocks.Budget budget;
    private final Slipway slipway;
    private final Map<Integer, Flight> flights = new LinkedHashMap<>();
    private final Map<Integer, Reading> readings = new LinkedHashMap<>();
    /** Those of them that are being built, in the order in which they join. */
    private final Deque<Reading> laid = new ArrayDeque<>();
    /** Read into again and again. */
    private final Vector3d corner = new Vector3d();
    private final ShipGround.Room room = new ShipGround.Room();
    private final Quaterniond attitude = new Quaterniond();
    private final Map<ServerShip, List<BlockPos>> brokenOff = new LinkedHashMap<>();
    private final List<ServerShip> ended = new ArrayList<>();
    private EngineWorld.Ships newest;
    private boolean failed;
    /** A test makes do with fewer. */
    int mostShips = EngineWorld.MAX_SHIPS;
    int mostBlocks = EngineWorld.MAX_BLOCKS;
    private int turn;
    /** For measurements: nanoseconds that reading took in the last step, and how much of that the engine took for new ships. */
    long spentReading;
    long spentInserting;

    /** @param budget shared with the fleets of other dimensions, like the slipway */
    ShipFleet(HullBlocks.Budget budget, Slipway slipway, ServerLevel level) {
        this.budget = budget;
        this.slipway = slipway;
        engine = EngineWorld.open(1, level.getMinSection(), level.getMaxSection(), true);
        ground = new ShipGround(level, engine);
    }

    /** What would stop any launch now, or null. */
    @Nullable
    String whyNoLaunch() {
        if (failed) {
            return FAILED;
        }
        return hasRoom() ? null : "there are " + mostShips + " ships in the air here, and that is the limit";
    }

    private boolean hasRoom() {
        return flights.size() + readings.size() < mostShips;
    }

    /**
     * Hands the ship to the engine, at once if it is small. A large one first has to be read, and so do large ones close to
     * it; until then it stands still, and {@link #carries} tells when it flies. Gives the reason if it cannot be launched; then
     * nothing has changed.
     *
     * @param all every ship there is, also those of other dimensions
     */
    @Nullable
    String launch(ServerShip ship, Course course, Collection<ServerShip> all, long tick) {
        Flight there = flights.get(ship.id);
        Reading reading = readings.get(ship.id);
        String closed = there == null && reading == null ? whyNoLaunch() : null; // One that is awake has its place already.
        if (closed != null) {
            return closed;
        }
        if (there != null && !there.resting) {
            return "it is flying already";
        }
        String impossible = faultOf(course.at(0));
        if (impossible != null) {
            return impossible;
        }
        if (there != null) {
            there.resting = false;
            there.course = course;
            there.ticks = 0;
            return null;
        }
        if (reading != null && reading.course != null) {
            return "it is being launched already";
        }
        if (reading == null) {
            reading = new Reading(ship, course, mostBlocks);
            readings.put(ship.id, reading);
        }
        reading.course = course;
        try {
            wakeNeighbours(all, tick);
            read(tick);
        } catch (EngineFault fault) {
            standStill(fault);
            return FAILED;
        }
        return reading.refused;
    }

    /** Whether the ship flies this course, or will as soon as it is in the engine. */
    boolean follows(ServerShip ship, Course course) {
        Reading reading = readingOf(ship);
        return reading != null ? reading.course == course : carries(ship) && !flights.get(ship.id).resting && flights.get(ship.id).course == course;
    }

    /** False, and nothing changes, if the ship is neither flying nor about to, or nobody could fly that course. */
    boolean steer(ServerShip ship, Course course) {
        Reading reading = readingOf(ship);
        if (reading != null && reading.course != null && faultOf(course.at(0)) == null) {
            reading.course = course;
            return true;
        }
        Flight flight = carries(ship) ? flights.get(ship.id) : null;
        if (flight == null || flight.resting || faultOf(course.at(0)) != null) {
            return false;
        }
        flight.course = course;
        flight.ticks = 0;
        return true;
    }

    boolean carries(ServerShip ship) {
        Flight flight = flights.get(ship.id);
        return flight != null && flight.ship == ship; // A number can come back after a restart, with another ship.
    }

    @Nullable
    private Reading readingOf(ServerShip ship) {
        Reading reading = readings.get(ship.id);
        return reading != null && reading.ship == ship ? reading : null;
    }

    /** The ship is no longer the engine's. It stands where it is. */
    void remove(ServerShip ship) {
        Reading reading = readingOf(ship);
        if (reading != null) {
            readings.remove(ship.id);
            callOff(reading);
        }
        if (!carries(ship)) {
            return;
        }
        Flight flight = flights.remove(ship.id);
        ship.motion = ShipMotion.standing(flight.pose);
        try {
            engine.remove(ship.id);
        } catch (EngineFault fault) {
            standStill(fault);
        }
    }

    /** The one place where a course is judged. What passes here the engine takes; the rest would end the server's tick. */
    @Nullable
    private static String faultOf(Course.Wish wish) {
        double speed = wish.velocity().length();
        double length = wish.facing().lengthSquared();
        if (!(speed <= EngineWorld.MAX_SPEED)) { // Not a number is not below anything.
            return "no ship can fly at " + wish.velocity() + " m/s";
        }
        return Math.abs(length - 1) < 1.0E-3 ? null : "this is no direction to face: " + wish.facing();
    }

    /** For the test of what happens then. */
    void failNextTick() throws EngineFault {
        engine.failNextTick();
    }

    boolean hasFailed() {
        return failed;
    }

    /**
     * At the start of a server tick, before anything reads a pose. Tells what went wrong, or null.
     *
     * @param all every ship there is, also those of other dimensions
     */
    @Nullable
    String step(Collection<ServerShip> all, long tick) {
        spentReading = 0;
        spentInserting = 0;
        if (failed || flights.isEmpty() && readings.isEmpty() && ground.isIdle()) {
            return null;
        }
        try {
            long start = System.nanoTime();
            List.copyOf(readings.values()).stream().filter(reading -> !reading.ship.loaded || reading.ship.removal != null).forEach(reading -> remove(reading.ship));
            joinDue(tick);
            wakeNeighbours(all, tick);
            read(tick);
            spentReading = System.nanoTime() - start;
            if (flights.isEmpty()) {
                // The first one is still being read, or the last one has gone and its land has to go too.
                tellGround();
                engine.tick();
                return null;
            }
        } catch (EngineFault fault) {
            standStill(fault);
            return FAILED;
        }
        for (Flight flight : flights.values()) {
            Course.Wish wish = flight.course.at(flight.ticks++ * TICK_SECONDS);
            String impossible = faultOf(wish);
            if (impossible != null) {
                LOGGER.warn("Ship {} stops: {}", flight.ship.id, impossible);
                flight.course = Course.hover(flight.pose.rotation());
                wish = flight.course.at(0);
            }
            if (flight.resting) {
                engine.steer(flight.ship.id, vector(wish.velocity()), wish.facing(), MAX_PUSH, MAX_TURN, 1);
                continue;
            }
            if (flight.drive != null && flight.course == flight.ship.helm && flight.ship.helm.helmsman() != null) {
                try {
                    engine.order(flight.ship.id, bounded(flight, flight.ship.helm.order(flight.drive)));
                    continue;
                } catch (IllegalArgumentException wrong) { // No number may end the server's tick. The engine carries the ship by itself then.
                    if (flight.wrong++ == 0) {
                        LOGGER.error("An order for ship {} was wrong", flight.ship.id, wrong);
                    }
                }
            }
            // It must be able to stop before land that is not there. It looks as far as it needs at the speed that it is meant to
            // get, and three seconds more: at its present speed alone, a slow disk would keep a slow ship slow for ever.
            double speed = flight.velocity.length();
            double soon = Math.max(speed, wish.velocity().length());
            double far = Math.min(FARTHEST, soon * soon / (2 * BRAKE) + 3 * soon + 32);
            look(flight, wish.velocity(), soon, far, BRAKE, STEER_LAG);
            double share = Math.min(1, shareOf(wish.velocity())); // It keeps its course and does not slide along the edge.
            flight.atEdge = share < 1 && speed < 1 ? flight.atEdge + 1 : 0;
            engine.steer(flight.ship.id, vector(wish.velocity().scale(share)), wish.facing(), shareOf(flight.velocity) < 1 ? BRAKE : MAX_PUSH, MAX_TURN, 1);
        }
        turn = (turn + 1) % flights.size();
        try {
            tellGround();
            tellPushes();
            tellDamage();
            EngineWorld.Ships moved = engine.tick();
            newest = moved;
            hearOfDamage(moved);
            ground.dig();
            for (int i = 0; i < moved.count(); i++) {
                Flight flight = flights.get((int) moved.id(i));
                flight.pose = poseOf(flight.ship, moved.position(i, corner), moved.attitude(i, attitude));
                flight.mass = moved.mass(i);
                Vector3d velocity = moved.velocity(i, corner);
                flight.velocity = new Vec3(velocity.x, velocity.y, velocity.z);
                flight.waits = moved.waits(i);
                flight.waited = flight.waits == EngineWorld.Waits.NO ? 0 : flight.waited + 1;
                hearOfPushes(flight);
                if (flight.waits == EngineWorld.Waits.INSIDE_GROUND) {
                    flight.inside = moved.inside(i, new Vector3i());
                }
                flight.speed = moved.velocity(i, corner).length() + moved.spin(i, corner).length() * flight.reach;
                flight.calm = flight.speed < STILL ? flight.calm + 1 : 0;
            }
            EngineWorld.Flown flown = moved.flown();
            for (int i = 0; i < flown.count(); i++) {
                flights.get((int) flown.id(i)).drive.read(flown, i);
            }
            List.copyOf(flights.values()).stream().filter(flight -> flight.resting && flight.calm > CALM_TICKS).forEach(flight -> remove(flight.ship));
        } catch (EngineFault fault) {
            standStill(fault);
            return FAILED;
        }
        return null;
    }

    /**
     * How fast a ship may be so that it can still rest before land that is missing after this many blocks, if its brakes come so
     * many seconds late. Never below 0 and never more than the engine takes, whatever the numbers are.
     */
    static double fastest(double free, double brake, double late) {
        double way = Math.min(free - GAP, 2 * EngineWorld.MAX_REACH);
        if (!(way > 0 && brake > 0 && late >= 0)) { // Not a number is not above anything.
            return 0;
        }
        double lag = brake * late;
        double most = 2 * brake * way / (Math.sqrt(lag * lag + 2 * brake * way) + lag);
        return most >= 0 ? Math.min(EngineWorld.MAX_SPEED, most) : 0;
    }

    /** Fills {@link #room} and turns its blocks into metres per second: how fast the ship may be to each side. */
    private void look(Flight flight, Vec3 wish, double soon, double far, double brake, double late) {
        room.clear();
        AABB hull = ShipTargets.box(flight.ship, flight.pose);
        ground.look(hull, flight.reach / 2, wish, soon, far, room);
        if (flight.velocity.horizontalDistance() > 0.1) {
            ground.look(hull, flight.reach / 2, flight.velocity, soon, far, room);
        }
        for (int i = 0; i < 4; i++) {
            room.ways[i] = room.ways[i] < far ? fastest(room.ways[i], brake, late) : Double.POSITIVE_INFINITY;
        }
    }

    /** Which part of this velocity the ship may have. Above 1 all of it. */
    private double shareOf(Vec3 velocity) {
        double[] towards = {velocity.x, -velocity.x, velocity.z, -velocity.z};
        double share = room.speed / Math.max(velocity.length(), 1.0E-9);
        for (int i = 0; i < 4; i++) {
            if (towards[i] > 1.0E-6) {
                share = Math.min(share, room.ways[i] / towards[i]);
            }
        }
        return share;
    }

    /**
     * A ship that flies by its thrusters has to stop before land that is not there as well, with what it has: four fifths of
     * what the engine says, because to stay level comes first, and only once the thrusters have come round. Along the edge and
     * away from it the pilot stays free.
     */
    private EngineWorld.Order bounded(Flight flight, EngineWorld.Order order) {
        Vec3 level = flight.velocity.multiply(1, 0, 1);
        double speed = level.length();
        Vec3 asked = flight.ship.helm.wayAsked();
        double brake = 0.8 * Math.clamp(flight.drive.brake, 0, EngineWorld.MAX_ACCEL);
        double late = 4 * Math.clamp(flight.drive.brakesAfter, 0, 60);
        double soon = Math.max(speed, ShipHelm.AHEAD);
        look(flight, asked, soon, brake < 0.1 ? FARTHEST : Math.min(FARTHEST, soon * soon / (2 * brake) + soon * (late + 3) + 32), brake, late);
        flight.atEdge = speed < 1 && asked.length() > 1 && shareOf(asked) * asked.length() < 1 ? flight.atEdge + 1 : 0;
        Bound bound = Bound.of(room, level, asked);
        return bound == null ? order.noBound() : order.bound(bound.x, bound.z, bound.most);
    }

    /**
     * The one limit that the engine takes: metres per second along a level direction. There can be several at once, for each
     * side with missing land and for being near it at all. Whoever keeps to all of them also keeps to any sum of them, so what
     * is passed or soon will be goes into the sum, the more the further it is passed. Nothing is held back that keeps to all.
     */
    record Bound(double x, double z, double most) {
        /** Metres per second that the ship may gain towards where the pilot asks, before the limit comes round. */
        private static final double LEAD = 3;

        /** @param room with metres per second for each side, as {@link #look} leaves it */
        @Nullable
        static Bound of(ShipGround.Room room, Vec3 level, Vec3 asked) {
            Vec3 soon = level.add(asked.scale(LEAD / ShipHelm.AHEAD));
            Vec3 on = (level.length() < 0.5 ? asked : level).normalize();
            double[][] limits = {{1, 0, room.ways[0]}, {-1, 0, room.ways[1]}, {0, 1, room.ways[2]}, {0, -1, room.ways[3]}, {on.x, on.z, room.speed}};
            Bound nearest = null;
            double passed = Double.NEGATIVE_INFINITY;
            double x = 0;
            double z = 0;
            double most = 0;
            for (double[] limit : limits) {
                if (!(limit[2] < EngineWorld.MAX_SPEED) || limit[0] == 0 && limit[1] == 0) {
                    continue;
                }
                double over = Math.max(level.x * limit[0] + level.z * limit[1], soon.x * limit[0] + soon.z * limit[1]) - limit[2];
                if (over > passed) {
                    passed = over;
                    nearest = new Bound(limit[0], limit[1], Math.max(0, limit[2]));
                }
                if (over > 0) {
                    x += over * limit[0];
                    z += over * limit[1];
                    most += over * Math.max(0, limit[2]);
                }
            }
            double length = Math.sqrt(x * x + z * z);
            if (length < 1.0E-6) {
                return nearest; // None is passed, or two sides are against each other. The worst one counts then.
            }
            return new Bound(x / length, z / length, Math.min(EngineWorld.MAX_SPEED, most / length));
        }
    }

    // --- Parked ships are not in the engine and cost nothing, until something comes that could touch them. ---

    /** The way of a ship by its course and by the pushes that it is about to get. Those may turn it any way round. */
    private static Way wayOf(Flight flight) {
        AABB box = ShipTargets.box(flight.ship, flight.pose);
        double wish = flight.course.at(flight.ticks * TICK_SECONDS).velocity().length();
        double speed = wish <= EngineWorld.MAX_SPEED ? Math.max(wish, flight.speed) : flight.speed; // Not a number is not below anything.
        if (flight.pushes.isEmpty()) {
            return new Way(flight.ship, box, speed);
        }
        // The engine takes the damage first, so what is pushed can weigh far less than it does now.
        double lightest = Math.max(1, flight.mass - (double) flight.damage.size() * flight.heaviest);
        double faster = Math.min(EngineWorld.MAX_SPEED, flight.pushes.stream().mapToDouble(push -> push.impulse.length()).sum() / lightest);
        return new Way(flight.ship, box.minmax(new AABB(box.getCenter(), box.getCenter()).inflate(flight.reach)), speed + faster + flight.wilder);
    }

    /**
     * Has ships read that a moving one could reach within a second after that, and keeps those in the engine that are there. So
     * the larger a parked ship is, the earlier it is woken.
     */
    private void wakeNeighbours(Collection<ServerShip> all, long tick) {
        List<Way> ways = ways();
        if (ways.isEmpty()) {
            return;
        }
        ResourceKey<Level> world = ways.getFirst().ship.world;
        // Hulls are built while others are read, so this is more than it takes.
        double building = Math.max(0, slipway.lastDue() - tick) + 1 + (double) readings.size() / Slipway.SHIPS_PER_TICK;
        long waiting = readings.values().stream().filter(reading -> !reading.hull.isRead()).mapToLong(reading -> reading.hull.mostSteps()).sum();
        for (ServerShip ship : all) {
            Flight flight = flights.get(ship.id);
            boolean asleep = flight == null && !readings.containsKey(ship.id) && ship.motion instanceof ShipMotion.Standing && ship.loaded
                && ship.removal == null && ship.unfitUntil <= tick && hasRoom();
            if (ship.world != world || !asleep && (flight == null || !flight.resting)) {
                continue;
            }
            AABB box = ShipTargets.box(ship, ship.pose());
            int steps = HullBlocks.mostSteps(ship);
            double seconds = 1 + (building + (double) (waiting + steps) / HullBlocks.Budget.PER_TICK) * TICK_SECONDS;
            if (ways.stream().noneMatch(way -> way.ship != ship && way.in(seconds).intersects(box))) {
                continue;
            }
            if (flight != null) {
                flight.calm = 0;
            } else {
                readings.put(ship.id, new Reading(ship, null, mostBlocks));
                waiting += steps;
            }
        }
    }

    /** Of all ships that move or are about to. */
    private List<Way> ways() {
        List<Way> ways = new ArrayList<>();
        for (Flight flight : flights.values()) {
            if (!flight.resting || flight.speed >= STILL) {
                ways.add(wayOf(flight));
            }
        }
        for (Reading reading : readings.values()) {
            if (reading.course != null) {
                ways.add(wayOf(reading));
            }
        }
        return ways;
    }

    private static Way wayOf(Reading reading) {
        return new Way(reading.ship, ShipTargets.box(reading.ship, reading.ship.pose()), reading.course.at(0).velocity().length());
    }

    /** Reads on, one ship after the other. Those that are read go into the engine if they are small, and else are laid down. */
    private void read(long tick) throws EngineFault {
        for (Reading reading : List.copyOf(readings.values())) {
            try {
                reading.hull.read(budget);
            } catch (IllegalArgumentException | IllegalStateException refused) {
                refuse(reading, refused, tick);
            }
        }
        long start = System.nanoTime();
        for (Reading reading : List.copyOf(readings.values())) {
            if (!reading.hull.isRead() || reading.launch != null || reading.course != null && hasUnreadNeighbour(wayOf(reading))
                || reading.hull.isSmall() && !reading.hull.fits(budget)) {
                continue;
            }
            try {
                if (reading.hull.isSmall()) {
                    join(reading, EngineWorld.Hull.build(reading.hull.materials(), reading.hull.blocks()));
                } else {
                    reading.launch = slipway.lay(reading.hull.materials(), reading.hull.blocks(), tick);
                    laid.add(reading);
                }
            } catch (IllegalArgumentException | IllegalStateException refused) {
                refuse(reading, refused, tick);
            }
        }
        spentInserting += System.nanoTime() - start;
    }

    /** Large ships join in the very tick that was fixed when they were laid down, in that order. */
    private void joinDue(long tick) throws EngineFault {
        long start = System.nanoTime();
        while (!laid.isEmpty() && laid.getFirst().launch.due() <= tick) {
            Reading reading = laid.removeFirst();
            try {
                join(reading, reading.launch.take(tick));
            } catch (IllegalArgumentException | IllegalStateException refused) {
                refuse(reading, refused, tick);
            }
        }
        spentInserting += System.nanoTime() - start;
    }

    private void refuse(Reading reading, RuntimeException why, long tick) {
        readings.remove(reading.ship.id);
        reading.refused = why.getMessage();
        reading.ship.unfitUntil = tick + 1200;
        LOGGER.warn("Ship {} cannot fly, and others will fly through it: {}", reading.ship.id, why.getMessage());
        if (reading.course == reading.ship.helm) {
            reading.ship.helm.refused(why.getMessage());
        }
    }

    private void callOff(Reading reading) {
        if (reading.launch != null) {
            reading.launch.callOff();
            laid.remove(reading);
        }
    }

    /** Whoever set off now would fly through a ship that the engine does not have yet. Two that are launched together only wait until both are read. */
    private boolean hasUnreadNeighbour(Way way) {
        return hasNeighbour(way, other -> other.course == null || !other.hull.isRead());
    }

    /** Among those that the engine does not have yet. */
    private boolean hasNeighbour(Way way, Predicate<Reading> which) {
        AABB soon = way.in(1);
        return readings.values().stream().anyMatch(other -> other.ship != way.ship && which.test(other)
            && ShipTargets.box(other.ship, other.ship.pose()).intersects(soon));
    }

    // --- Damage and pushes. The level has changed already; the engine follows as fast as its limits for one tick allow. ---

    /** These blocks are gone, and the engine takes those of them that it has. They count from the next tick on, in this order. */
    void damage(ServerShip ship, List<BlockPos> gone) {
        Reading reading = readingOf(ship);
        if (reading != null) {
            gone.forEach(pos -> reading.damage.add(pos.subtract(ship.origin)));
        } else if (carries(ship)) {
            gone.forEach(pos -> flights.get(ship.id).damage.add(pos.subtract(ship.origin)));
        }
    }

    /** False if nobody has launched the ship, or if that is no push. A parked one holds its place, awake or not. */
    boolean push(ServerShip ship, Vec3 hostPoint, Vec3 worldImpulse) {
        Vec3 point = hostPoint.subtract(Vec3.atLowerCornerOf(ship.origin));
        if (!carries(ship) || flights.get(ship.id).resting || !(worldImpulse.length() <= EngineWorld.MAX_IMPULSE) || !(point.length() <= EngineWorld.MAX_REACH)) {
            return false; // Not a number is not below anything.
        }
        flights.get(ship.id).pushes.add(new Push(vector(point), worldImpulse));
        return true;
    }

    private static ShipGround.Need needOf(Flight flight) {
        Way way = wayOf(flight);
        return new ShipGround.Need(way.box, flight.pushes.isEmpty() ? flight.speed : way.speed);
    }

    /** Also around ships that are still being read, so that they need not wait again once they are in the engine. */
    private void tellGround() {
        List<ShipGround.Need> needs = new ArrayList<>();
        flights.values().forEach(flight -> needs.add(needOf(flight)));
        readings.values().forEach(reading -> needs.add(new ShipGround.Need(ShipTargets.box(reading.ship, reading.ship.pose()), 0)));
        ground.tell(needs);
    }

    /** For tests: all that says why a ship is as fast as it is. */
    String howItFlies(ServerShip ship) {
        Flight flight = carries(ship) ? flights.get(ship.id) : null;
        if (flight == null) {
            return "not in the engine";
        }
        Vec3 wish = flight.course.at(flight.ticks * TICK_SECONDS).velocity();
        Vec3 along = flight.velocity.length() < 0.5 ? wish : flight.velocity;
        return "wish " + wish + ", velocity " + flight.velocity + ", waits " + flight.waits + " for " + flight.waited + " ticks, at " + flight.pose.position()
            + ", " + ground.howItLoads(ShipTargets.box(ship, flight.pose), along);
    }

    /** For tests: whether it is not in the engine yet, but on its way there. */
    boolean isReading(ServerShip ship) {
        return readingOf(ship) != null;
    }

    /** For tests: whether its hull is being built. */
    boolean isLaid(ServerShip ship) {
        Reading reading = readingOf(ship);
        return reading != null && reading.launch != null;
    }

    /** For tests: whether the engine itself has stopped it in the last tick, which is not gentle. */
    boolean isHeld(ServerShip ship) {
        return flights.get(ship.id).waits != EngineWorld.Waits.NO;
    }

    /** Why the ship does not move although it flies, if that has lasted for a second. */
    @Nullable
    Component whatHolds(ServerShip ship) {
        Flight flight = carries(ship) ? flights.get(ship.id) : null;
        if (flight == null || flight.waited < 20 && flight.atEdge < 20) {
            return null;
        }
        return Component.literal(flight.waits != EngineWorld.Waits.INSIDE_GROUND ? "Your ship waits until the land around it is loaded"
            : "Your ship cannot start: there is ground inside it at " + flight.inside.x + ", " + flight.inside.y + ", " + flight.inside.z);
    }

    /** Each tick another ship comes first, for when there are more of them than fit into one. */
    private List<Flight> inTurn() {
        List<Flight> all = new ArrayList<>(flights.values());
        Collections.rotate(all, turn);
        return all;
    }

    /**
     * After the helms, which every ship needs. What does not fit comes next time, or what sends a ship towards one that is
     * not in the engine yet, or over ground that the engine does not know yet: a ship that waits for the ground would lose the push.
     */
    private void tellPushes() {
        int room = EngineWorld.MAX_COMMANDS - flights.size();
        List<Flight> waiting = inTurn();
        waiting.removeIf(flight -> flight.pushes.isEmpty() || flight.waits == EngineWorld.Waits.INSIDE_GROUND || hasNeighbour(wayOf(flight), other -> true)
            || !ground.isKnown(needOf(flight)));
        for (; room > 0 && !waiting.isEmpty(); waiting.removeIf(flight -> flight.pushes.isEmpty())) {
            for (Flight flight : waiting.subList(0, Math.min(room, waiting.size()))) { // One for each, and again.
                room--;
                Push push = flight.pushes.poll();
                flight.told.add(push);
                engine.push(flight.ship.id, push.point, flight.pose.rotation().transformInverse(vector(push.impulse), new Vector3d()));
            }
        }
    }

    /** After the tick that they were told for: either all of them count now, or none does and they come again. */
    private static void hearOfPushes(Flight flight) {
        if (flight.told.isEmpty()) {
            return;
        }
        if (flight.waits == EngineWorld.Waits.NO) {
            flight.wilder = 0;
        } else {
            flight.told.reversed().forEach(flight.pushes::addFirst);
            if (flight.waits == EngineWorld.Waits.FOR_GROUND) {
                flight.wilder = Math.max(40, 2 * flight.wilder); // So far around it the ground is loaded first. Until then it flies on.
            }
        }
        flight.told.clear();
    }

    /** For tests: whether some push has not reached the engine yet. */
    boolean hasPushes(ServerShip ship) {
        return carries(ship) && !flights.get(ship.id).pushes.isEmpty();
    }

    /** For tests: whether a push has come back that would throw the ship over ground that is not known. */
    boolean keepsAPush(ServerShip ship) {
        Flight flight = flights.get(ship.id);
        return flight.wilder > 0 && !flight.pushes.isEmpty();
    }

    private void tellDamage() {
        List<Flight> waiting = inTurn();
        waiting.removeIf(flight -> flight.damage.isEmpty());
        int ships = Math.min(waiting.size(), engine.batchesLeft());
        waiting = waiting.subList(0, ships); // Whose turn it is counts first.
        waiting.sort(Comparator.comparingInt(flight -> flight.damage.size())); // What the small ones leave over is for the large ones.
        for (Flight flight : waiting) {
            int count = Math.min(flight.damage.size(), engine.setsLeft() / ships--);
            if (count == 0) {
                continue;
            }
            EngineWorld.Edits edits = new EngineWorld.Edits();
            for (int i = 0; i < count; i++) {
                BlockPos cell = flight.damage.poll();
                edits.set(cell.getX(), cell.getY(), cell.getZ(), 0);
            }
            engine.damage(flight.ship.id, edits);
        }
    }

    /**
     * The engine cuts nothing apart by itself, because it gets no names for parts: it does not know the stairs and chests that
     * hold two pieces together. The level decides that, see {@link ShipTargets}. What the engine tells is which blocks a
     * collision has crushed, and the end of a ship that has hardly a block left.
     */
    private void hearOfDamage(EngineWorld.Ships news) throws EngineFault {
        for (EngineWorld.Refused refused : news.refused()) {
            LOGGER.error("The engine refused damage to ship {}: {}", refused.ship(), refused.reason());
        }
        engine.lost((id, x, y, z, material, crushed) -> {
            ServerShip ship = flights.get((int) id).ship;
            brokenOff.computeIfAbsent(ship, key -> new ArrayList<>()).add(ship.at(x, y, z));
        });
        for (long id : news.ended()) {
            Flight flight = flights.remove((int) id);
            flight.ship.motion = ShipMotion.standing(flight.pose);
            ended.add(flight.ship);
        }
    }

    /** For tests: the cells of the hull that the engine has now, and how fast it says that the ship moves. */
    Set<BlockPos> cellsOf(ServerShip ship) throws EngineFault {
        Set<BlockPos> cells = new HashSet<>();
        engine.cells(ship.id, (sx, sy, sz, bits) -> {
            for (int i = 0; i < 4096; i++) {
                if ((bits[i >> 6] >>> (i & 63) & 1) != 0) {
                    cells.add(new BlockPos(sx * 16 + (i & 15), sy * 16 + (i >> 8), sz * 16 + (i >> 4 & 15)));
                }
            }
        });
        return cells;
    }

    /** Null if it does not fly, or not by thrusters. */
    @Nullable
    ShipDrive driveOf(ServerShip ship) {
        return carries(ship) ? flights.get(ship.id).drive : null;
    }

    EngineWorld.State stateOf(ServerShip ship) {
        for (int i = 0; i < newest.count(); i++) {
            if (newest.id(i) == ship.id) {
                return newest.state(i);
            }
        }
        throw new IllegalStateException("Ship " + ship.id + " does not fly");
    }

    /** By ship, the blocks of the hull that are no longer part of it since the last time this was asked. */
    Map<ServerShip, List<BlockPos>> takeBrokenOff() {
        Map<ServerShip, List<BlockPos>> taken = new LinkedHashMap<>(brokenOff);
        brokenOff.clear();
        return taken;
    }

    /** Ships that are no more, as far as the engine is concerned. */
    List<ServerShip> takeEnded() {
        List<ServerShip> taken = List.copyOf(ended);
        ended.clear();
        return taken;
    }

    /** The world of a failed engine is lost. The last poses are good, because it publishes nothing of a tick that went wrong. */
    private void standStill(EngineFault fault) {
        LOGGER.error("The ship engine failed; {} ships stand still now", flights.size(), fault);
        failed = true;
        for (Flight flight : flights.values()) {
            flight.ship.motion = ShipMotion.standing(flight.pose);
        }
        readings.values().forEach(this::callOff);
        readings.clear();
        flights.clear();
        ground.close();
        engine.close();
    }

    // --- The engine places a ship by its own corner (0, 0, 0); our poses turn around a fixed point of the hull. ---

    private static ShipPose poseOf(ServerShip ship, Vector3dc corner, Quaterniondc attitude) {
        Quaterniond rotation = new Quaterniond(attitude);
        Vec3 pivot = ship.pose().pivot();
        Vector3d arm = rotation.transform(vector(pivot.subtract(Vec3.atLowerCornerOf(ship.origin))));
        return new ShipPose(new Vec3(corner.x() + arm.x, corner.y() + arm.y, corner.z() + arm.z), rotation, pivot);
    }

    /**
     * What was shot away since the ship was read is told in the same tick, before it first moves. If that is more than the
     * engine takes in a tick, the ship is read again instead.
     */
    private void join(Reading reading, EngineWorld.Hull hull) throws EngineFault {
        try (hull) { // Whatever comes of it: the engine keeps a hull until somebody takes it or gives it back.
            ServerShip ship = reading.ship;
            EngineWorld.Edits lost = new EngineWorld.Edits();
            List<BlockPos> cells = reading.damage.stream().filter(reading.hull::has).distinct().toList();
            if (!cells.isEmpty() && (cells.size() > engine.setsLeft() || engine.batchesLeft() == 0)) {
                reading.hull = new HullBlocks(ship, mostBlocks);
                reading.launch = null;
                reading.damage.clear();
                return;
            }
            ShipDrive drive = ShipDrive.of(reading.hull);
            ShipPose pose = ship.pose();
            Vec3 corner = pose.toWorld(Vec3.atLowerCornerOf(ship.origin));
            engine.join(ship.id, hull, vector(corner), pose.rotation(), new Vector3d(), new Vector3d());
            if (!cells.isEmpty()) {
                cells.forEach(cell -> lost.set(cell.getX(), cell.getY(), cell.getZ(), 0));
                engine.damage(ship.id, lost);
            }
            if (drive != null) {
                try {
                    engine.setThrusters(ship.id, drive.bow, drive.thrusters);
                } catch (IllegalArgumentException | IllegalStateException refused) { // Without them it would be another ship than the one that was built.
                    engine.remove(ship.id);
                    throw refused;
                }
            }
            readings.remove(ship.id);
            boolean resting = reading.course == null;
            Flight flight = new Flight(ship, resting ? Course.fly(Vec3.ZERO, pose.rotation().normalize(new Quaterniond())) : reading.course);
            flight.resting = resting;
            flight.drive = drive;
            flight.mass = reading.hull.mass();
            flight.heaviest = reading.hull.materials().stream().mapToInt(EngineWorld.Material::kg).max().orElse(0);
            flights.put(ship.id, flight);
            ship.motion = flight;
            LOGGER.info("Ship {} is in the engine with {} blocks", ship.id, hull.made().blocks());
        }
    }

    private static Vector3d vector(Vec3 v) {
        return new Vector3d(v.x, v.y, v.z);
    }

    @Override
    public void close() {
        if (!failed) {
            flights.values().forEach(flight -> flight.ship.motion = ShipMotion.standing(flight.pose));
            flights.clear();
            readings.values().forEach(this::callOff);
            readings.clear();
            ground.close();
            engine.close();
        }
    }
}
