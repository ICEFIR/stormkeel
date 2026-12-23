package dev.projectneutron.ships;

import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.ship.EngineFault;
import dev.projectneutron.neutron.ship.EngineWorld;
import java.util.LinkedHashMap;
import java.util.Map;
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

    /** One ship under way. */
    private static final class Flight implements ShipMotion {
        private final ServerShip ship;
        private Course course;
        private long ticks;
        private ShipPose pose;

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
    private boolean failed;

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
        try {
            EngineWorld.Ships moved = engine.tick();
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
