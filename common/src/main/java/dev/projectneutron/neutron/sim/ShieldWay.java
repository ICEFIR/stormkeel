package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;

/**
 * The way a shot takes in one tick as seen from a shield. A ball looks the same however it is turned, so only its place counts,
 * and the way is seen along the axes of the world. Every other body turns with its ship, so there it is seen along hers. What
 * bends in those eyes is cut into straight pieces.
 */
final class ShieldWay {
    private ShieldWay() {}

    /** Where the shot is, seen from the shield's block, at the beginning of the tick, between the pieces, and at the end. */
    static Vec3[] seen(ShipMotion motion, ShieldBody body, Vec3 center, Vec3 start, Vec3 end) {
        boolean ball = body.isBall();
        int pieces = ball ? motion.pieces(center) : motion.pieces(start, end);
        Vec3[] seen = new Vec3[pieces + 1];
        for (int i = 0; i <= pieces; i++) {
            double time = (double) i / pieces;
            Vec3 shot = start.lerp(end, time);
            seen[i] = ball ? shot.subtract(motion.worldAt(center, time)) : motion.onShipAt(shot, time).subtract(center);
        }
        return seen;
    }

    /** Whether a place of the world is inside at this time of the tick. */
    static boolean holds(ShipMotion motion, ShieldBody body, Vec3 center, Vec3 place, double time) {
        return body.holds(motion.onShipAt(place, time).subtract(center));
    }

    /** Where in the world a place is that was seen like this at that time. */
    static Vec3 inWorld(ShipMotion motion, ShieldBody body, Vec3 center, Vec3 seen, double time) {
        return body.isBall() ? motion.worldAt(center, time).add(seen) : motion.worldAt(center.add(seen), time);
    }

    /** The same place on the ship. */
    static Vec3 onShip(ShipMotion motion, ShieldBody body, Vec3 center, Vec3 seen, double time) {
        return body.isBall() ? motion.onShipAt(inWorld(motion, body, center, seen, time), time) : center.add(seen);
    }

    /**
     * After which share of the way it comes in, or infinity. Rust decides who is hit; this only says how far a shot may fly
     * that something else is going to stop first, or not.
     */
    static double entry(Vec3[] seen, ShieldBody body) {
        int pieces = seen.length - 1;
        for (int i = 0; i < pieces; i++) {
            double t = body.entry(seen[i], seen[i + 1]);
            if (t <= 1.0) {
                return (i + t) / pieces;
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    /** So far back from there on the line it came along. Moved outwards instead, a shot that only grazes the shield would then miss it. */
    static Vec3 before(Vec3[] seen, double share, double distance) {
        int i = piece(seen, share);
        return at(seen, share).subtract(seen[i + 1].subtract(seen[i]).normalize().scale(distance));
    }

    static Vec3 at(Vec3[] seen, double share) {
        int pieces = seen.length - 1;
        int i = piece(seen, share);
        return seen[i].lerp(seen[i + 1], share * pieces - i);
    }

    private static int piece(Vec3[] seen, double share) {
        return Math.min((int) (share * (seen.length - 1)), seen.length - 2);
    }
}
