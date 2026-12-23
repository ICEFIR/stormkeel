package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.compat.SubLevelAdapter.Motion;
import net.minecraft.world.phys.Vec3;

/**
 * The way a shot takes in one tick as seen from the middle of a shield. A ball looks the same however it is turned, so only
 * the shield's place counts. Off the axis of a turning ship that place moves on an arc, which is cut into straight pieces.
 */
final class ShieldWay {
    private ShieldWay() {}

    /** Where the shot is, seen from there, at the beginning of the tick, between the pieces, and at the end. */
    static Vec3[] seen(Motion motion, Vec3 center, Vec3 start, Vec3 end) {
        int pieces = motion.pieces(center);
        Vec3[] seen = new Vec3[pieces + 1];
        for (int i = 0; i <= pieces; i++) {
            double time = (double) i / pieces;
            seen[i] = start.lerp(end, time).subtract(motion.worldAt(center, time));
        }
        return seen;
    }

    /**
     * After which share of the way it comes in, or infinity. Rust decides who is hit; this only says how far a shot may fly
     * that something else is going to stop first, or not.
     */
    static double entry(Vec3[] seen, double radius) {
        int pieces = seen.length - 1;
        for (int i = 0; i < pieces; i++) {
            Vec3 from = seen[i];
            Vec3 way = seen[i + 1].subtract(from);
            double length = way.lengthSqr();
            double inward = -from.dot(way);
            if (inward <= 0.0 || from.length() < radius * (1.0 - 1.0e-6)) {
                continue;
            }
            double half = (radius * radius - from.cross(way).lengthSqr() / length) / length;
            double t = half > 0.0 ? Math.max(0.0, inward / length - Math.sqrt(half)) : Double.POSITIVE_INFINITY;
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
