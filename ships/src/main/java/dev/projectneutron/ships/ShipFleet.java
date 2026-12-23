package dev.projectneutron.ships;

import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.ship.EngineFault;
import dev.projectneutron.neutron.ship.EngineWorld;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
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
    private static final String FAILED = "The ship engine failed. All ships of this dimension stand still; you can leave them safely.";

    /** @param point in coordinates of the ship, while the impulse goes along the axes of the world */
    private record Push(Vector3d point, Vec3 impulse) {}

    /** One ship under way. */
    private static final class Flight implements ShipMotion {
        private final ServerShip ship;
        private Course course;
        private long ticks;
        private ShipPose pose;
        /** Cells that are gone from the level and that the engine has not been told of. */
        private final Deque<BlockPos> damage = new ArrayDeque<>();
        private final Deque<Push> pushes = new ArrayDeque<>();

        private Flight(ServerShip ship, Course course) {
            this.ship = ship;
            this.course = course;
            this.pose = ship.pose();
        }

        @Override
        public ShipPose poseAt(long tick) {
            return pose;
        }
    }

    private final EngineWorld engine;
    private final Map<Integer, Flight> flights = new LinkedHashMap<>();
    /** Read into again and again. */
    private final Vector3d corner = new Vector3d();
    private final Quaterniond attitude = new Quaterniond();
    private final Map<ServerShip, List<BlockPos>> brokenOff = new LinkedHashMap<>();
    private final List<ServerShip> ended = new ArrayList<>();
    private EngineWorld.Ships newest;
    private boolean failed;
    private int turn;

    ShipFleet() {
        // Only sky for now, and collisions break nothing: both wait for the host to tell the engine what the ground is.
        engine = EngineWorld.open(1, 0, 0, false);
    }

    /** What would stop any launch now, or null. */
    @Nullable
    String whyNoLaunch() {
        if (failed) {
            return FAILED;
        }
        return flights.size() < EngineWorld.MAX_SHIPS ? null : "there are " + EngineWorld.MAX_SHIPS + " ships in the air here, and that is the limit";
    }

    /** Hands the ship to the engine. Gives the reason if the engine refuses it; then nothing has changed. */
    @Nullable
    String launch(ServerShip ship, Course course) {
        String closed = whyNoLaunch();
        if (closed != null) {
            return closed;
        }
        if (flights.containsKey(ship.id)) {
            return "it is flying already";
        }
        String impossible = faultOf(course.at(0));
        if (impossible != null) {
            return impossible;
        }
        try {
            insert(ship);
        } catch (IllegalArgumentException | IllegalStateException refused) {
            return refused.getMessage();
        } catch (EngineFault fault) {
            standStill(fault);
            return FAILED;
        }
        Flight flight = new Flight(ship, course);
        flights.put(ship.id, flight);
        ship.motion = flight;
        return null;
    }

    /** False, and nothing changes, if the ship is not flying or nobody could fly that course. */
    boolean steer(ServerShip ship, Course course) {
        Flight flight = carries(ship) ? flights.get(ship.id) : null;
        if (flight == null || faultOf(course.at(0)) != null) {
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

    /** The ship is no longer the engine's. It stands where it is. */
    void remove(ServerShip ship) {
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

    /** At the start of a server tick, before anything reads a pose. Tells what went wrong, or null. */
    @Nullable
    String step() {
        if (failed || flights.isEmpty()) {
            return null;
        }
        for (Flight flight : flights.values()) {
            Course.Wish wish = flight.course.at(flight.ticks++ * TICK_SECONDS);
            String impossible = faultOf(wish);
            if (impossible != null) {
                LOGGER.warn("Ship {} stops: {}", flight.ship.id, impossible);
                flight.course = Course.hover(flight.pose.rotation());
                wish = flight.course.at(0);
            }
            engine.steer(flight.ship.id, vector(wish.velocity()), wish.facing(), MAX_PUSH, MAX_TURN, 1);
        }
        turn = (turn + 1) % flights.size();
        try {
            tellPushes();
            tellDamage();
            EngineWorld.Ships moved = engine.tick();
            newest = moved;
            hearOfDamage(moved);
            for (int i = 0; i < moved.count(); i++) {
                Flight flight = flights.get((int) moved.id(i));
                flight.pose = poseOf(flight.ship, moved.position(i, corner), moved.attitude(i, attitude));
            }
        } catch (EngineFault fault) {
            standStill(fault);
            return FAILED;
        }
        return null;
    }

    // --- Damage and pushes. The level has changed already; the engine follows as fast as its limits for one tick allow. ---

    /** These blocks are gone, and the engine takes those of them that it has. They count from the next tick on, in this order. */
    void damage(ServerShip ship, List<BlockPos> gone) {
        if (carries(ship)) {
            gone.forEach(pos -> flights.get(ship.id).damage.add(pos.subtract(ship.origin)));
        }
    }

    /** False if the ship does not fly, or if that is no push. */
    boolean push(ServerShip ship, Vec3 hostPoint, Vec3 worldImpulse) {
        Vec3 point = hostPoint.subtract(Vec3.atLowerCornerOf(ship.origin));
        if (!carries(ship) || !(worldImpulse.length() <= EngineWorld.MAX_IMPULSE) || !(point.length() <= EngineWorld.MAX_REACH)) {
            return false; // Not a number is not below anything.
        }
        flights.get(ship.id).pushes.add(new Push(vector(point), worldImpulse));
        return true;
    }

    /** Each tick another ship comes first, for when there are more of them than fit into one. */
    private List<Flight> inTurn() {
        List<Flight> all = new ArrayList<>(flights.values());
        Collections.rotate(all, turn);
        return all;
    }

    /** After the helms, which every ship needs. What does not fit comes next time. */
    private void tellPushes() {
        int room = EngineWorld.MAX_COMMANDS - flights.size();
        List<Flight> waiting = inTurn();
        waiting.removeIf(flight -> flight.pushes.isEmpty());
        for (; room > 0 && !waiting.isEmpty(); waiting.removeIf(flight -> flight.pushes.isEmpty())) {
            for (Flight flight : waiting.subList(0, Math.min(room, waiting.size()))) { // One for each, and again.
                room--;
                Push push = flight.pushes.poll();
                engine.push(flight.ship.id, push.point, flight.pose.rotation().transformInverse(vector(push.impulse), new Vector3d()));
            }
        }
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
     * hold two pieces together. The level decides that, see {@link ShipTargets}. What the engine tells is the end of a ship
     * that has hardly a block left.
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
        flights.clear();
        engine.close();
    }

    // --- The engine places a ship by its own corner (0, 0, 0); our poses turn around a fixed point of the hull. ---

    private static ShipPose poseOf(ServerShip ship, Vector3dc corner, Quaterniondc attitude) {
        Quaterniond rotation = new Quaterniond(attitude);
        Vec3 pivot = ship.pose().pivot();
        Vector3d arm = rotation.transform(vector(pivot.subtract(Vec3.atLowerCornerOf(ship.origin))));
        return new ShipPose(new Vec3(corner.x() + arm.x, corner.y() + arm.y, corner.z() + arm.z), rotation, pivot);
    }

    private void insert(ServerShip ship) throws EngineFault {
        HullBlocks hull = HullBlocks.of(ship);
        ShipPose pose = ship.pose();
        Vec3 corner = pose.toWorld(Vec3.atLowerCornerOf(ship.origin));
        EngineWorld.Inserted inserted = engine.insert(
            ship.id, hull.materials(), hull.blocks(), vector(corner), pose.rotation(), new Vector3d(), new Vector3d()
        );
        LOGGER.info("Ship {} is in the engine with {} blocks", ship.id, inserted.blocks());
    }

    private static Vector3d vector(Vec3 v) {
        return new Vector3d(v.x, v.y, v.z);
    }

    @Override
    public void close() {
        if (!failed) {
            engine.close();
        }
    }
}
