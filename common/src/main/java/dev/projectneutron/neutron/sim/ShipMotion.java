package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.compat.ShipPose;
import dev.projectneutron.neutron.compat.Ships;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * How a ship goes from one pose to the next within a tick: its turning point straight on, and everything else about it, all at
 * an even pace. Times go from 0 to 1. Points on the ship are places in its level.
 */
final class ShipMotion {
    private static final ShipPose STILL = new ShipPose(Vec3.ZERO, new Quaterniond(), Vec3.ZERO);
    /** The ground. */
    static final ShipMotion REST = new ShipMotion(STILL, STILL);
    /** So far, in blocks, may the straight pieces of an arc be off it. */
    private static final double OFF_ARC = 0.01;
    /**
     * Never more pieces than this. Each costs two commands, and a shell can look at 512 in a tick: with more, a few shields that
     * swing about one place would already be too many for it. Only a ship that is whirled round gets there. Off the axis by 120
     * blocks and with half a turn in a tick the pieces are then off the arc by 0.04 blocks.
     */
    static final int MOST_PIECES = 64;

    /** So much of a tick to both sides is as good as a moment: long enough for places far out in a level. */
    private static final double MOMENT = 1.0e-3;

    private final ShipPose before;
    private final ShipPose now;
    /** How far it turns, and about which axis as seen from the ship. */
    private final double angle;
    private final Vec3 axis;
    /** The turn of one tick, along the axes of the world. */
    private final Vec3 spin;
    private final boolean rests;

    ShipMotion(ShipPose before, ShipPose now) {
        this.before = before;
        this.now = now;
        Quaterniond turn = before.rotation().conjugate(new Quaterniond()).mul(now.rotation()).normalize();
        Vector3d along = new Vector3d(turn.x, turn.y, turn.z);
        double sine = along.length();
        angle = 2.0 * Math.atan2(sine, Math.abs(turn.w));
        axis = sine < 1.0e-12 ? Vec3.ZERO : new Vec3(along.x / sine, along.y / sine, along.z / sine);
        spin = before.directionToWorld(axis.scale(turn.w < 0.0 ? -angle : angle));
        rests = before == STILL && now == STILL;
    }

    /** The ground, or a ship as it moves in this tick; null if that is not loaded. */
    static @Nullable ShipMotion of(ServerLevel level, long ship) {
        if (ship == Ships.GROUND) {
            return REST;
        }
        Ships.Ship found = Ships.get().byId(level, ship);
        return found == null ? null : new ShipMotion(found.before(), found.now());
    }

    private ShipPose at(double time) {
        return time <= 0.0 ? before : time >= 1.0 ? now : ShipPose.lerp(before, now, time);
    }

    Vec3 worldAt(Vec3 onShip, double time) {
        return rests ? onShip : at(time).toWorld(onShip);
    }

    Vec3 onShipAt(Vec3 world, double time) {
        return rests ? world : at(time).toHost(world);
    }

    /** A direction of the ship as it is in the world. */
    Vec3 worldWay(Vec3 onShip, double time) {
        return rests ? onShip : at(time).directionToWorld(onShip);
    }

    /**
     * Which way something that flies straight through the world goes at this moment, as the ship sees it, by a whole tick. From a ship that
     * turns this is another one all the time, and not the way between the ends of the tick.
     */
    Vec3 wayAt(Vec3 start, Vec3 end, double time) {
        if (rests) {
            return end.subtract(start);
        }
        double from = Math.max(0.0, time - MOMENT);
        double to = Math.min(1.0, time + MOMENT);
        Vec3 way = onShipAt(start.lerp(end, to), to).subtract(onShipAt(start.lerp(end, from), from)).scale(1.0 / (to - from));
        // Something that goes along with her has none; then what counts is where it is going.
        return way.lengthSqr() > 1.0e-6 ? way : onShipAt(end, time).subtract(onShipAt(start, time));
    }

    /** The place in the world that it turns around, when the tick begins. */
    Vec3 middle() {
        return before.position();
    }

    /** In blocks for a second. */
    Vec3 speed() {
        return now.position().subtract(before.position()).scale(20.0);
    }

    /** In radians for a second, along the axes of the world. */
    Vec3 spin() {
        return spin.scale(20.0);
    }

    /** Into how many straight pieces the way of this point has to be cut. A chord over the angle a at the distance r is off its arc by r a² / 8. */
    int pieces(Vec3 onShip) {
        if (angle == 0.0) {
            return 1;
        }
        double fromAxis = onShip.subtract(now.pivot()).cross(axis).length();
        return Math.clamp((long) Math.ceil(angle * Math.sqrt(fromAxis / (8.0 * OFF_ARC))), 1, MOST_PIECES);
    }

    /** The same for a straight way through the world as the ship sees it, see {@link #bulge}: a piece of half the length bends a quarter as much. */
    int pieces(Vec3 start, Vec3 end) {
        return Math.clamp((long) Math.ceil(Math.sqrt(bulge(start, end) / OFF_ARC)), 1, MOST_PIECES);
    }

    /**
     * What flies straight through the world bends as seen from the ship. At most so far is it off the straight line between
     * the points where the ship sees it at both ends of the tick.
     *
     * <p>Seen from the turning point it goes straight as well, by u. In the ship's eyes that is turned back at an even pace, so it
     * bends by no more than angle² |u| + 2 angle |u'|, and an eighth of that is the most a curve can be off its chord.
     */
    double bulge(Vec3 start, Vec3 end) {
        if (angle == 0.0) {
            return 0.0;
        }
        Vec3 first = start.subtract(before.position());
        Vec3 last = end.subtract(now.position());
        return (angle * angle * Math.max(first.length(), last.length()) + 2.0 * angle * last.subtract(first).length()) / 8.0;
    }
}
