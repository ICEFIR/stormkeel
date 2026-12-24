package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The shape of a shield: a plain oval, or round a dwarven ship a body with flat faces. A ball is an oval with three equal lengths. Each is closed. The same numbers as in {@code shield_oval.rs}
 * and {@code shield_gem.rs}, which decide who is hit; here they say what is near, what is sheltered, and what is drawn. Places are along the axes of the ship or the world.
 *
 * @param middle from the middle of the block that makes the shield
 * @param half   half its length along each axis
 * @param isBall a ball round its block, which does not turn with a ship. The oval round a whole ship is none, even if all its lengths are equal.
 * @param sheets the body with flat faces and the sheets of light on them; null for all but dwarven ships
 */
public record ShieldBody(Vec3 middle, Vec3 half, boolean isBall, @Nullable ShieldSheets sheets) {
    /** What rounds to the surface is outside, as in Rust. */
    private static final double ROUNDED = 1.0e-6;

    /** The oval round a whole ship. */
    public ShieldBody(Vec3 middle, Vec3 half) {
        this(middle, half, false, null);
    }

    /** A body with flat faces of this size, on which sheets of light lie. */
    public static ShieldBody ofSheets(Vec3 middle, Vec3 half) {
        return new ShieldBody(middle, half, false, new ShieldSheets(half));
    }

    /** The same with another middle. */
    public ShieldBody at(Vec3 newMiddle) {
        return new ShieldBody(newMiddle, half, isBall, sheets);
    }

    public static ShieldBody ball(double radius) {
        return new ShieldBody(Vec3.ZERO, new Vec3(radius, radius, radius), true, null);
    }

    /** No part of it is farther from its middle. */
    public double reach() {
        double oval = Math.max(half.x, Math.max(half.y, half.z));
        return sheets == null ? oval : Math.max(oval, sheets.reach());
    }

    /** 1 for a place on it, less inside: how many times farther from the middle it is than the surface in that direction. */
    private double size(Vec3 from) {
        return sheets != null ? sheets.size(from) : inHalves(from).length();
    }

    private Vec3 inHalves(Vec3 way) {
        return new Vec3(way.x / half.x, way.y / half.y, way.z / half.z);
    }

    /**
     * How far a place is outside or, below 0, inside, along the straight line to its middle. That is never less than the shortest way to it.
     *
     * @param place from the middle of the block, as in all that follows
     */
    public double gap(Vec3 place) {
        Vec3 from = place.subtract(middle);
        double size = size(from);
        return size < 1.0e-9 ? -Math.min(half.x, Math.min(half.y, half.z)) : from.length() * (1.0 - 1.0 / size);
    }

    /** Whether a place is sheltered by it. */
    public boolean holds(Vec3 place) {
        return size(place.subtract(middle)) <= 1.0;
    }

    /**
     * Whether it keeps a blow away from a place. It shelters all that is in it, unless the blow had come through it already.
     *
     * @param cameThrough whether it stood round the blow when that came
     */
    boolean covers(Vec3 place, boolean cameThrough) {
        return !cameThrough && holds(place);
    }

    /**
     * Straight out from it at a place on it.
     *
     * @param face the one that was hit, if it has flat ones. Beside an edge the place alone does not say it, as it is rounded.
     */
    Vec3 outward(Vec3 place, int face) {
        if (sheets != null) {
            return sheets.outward(face);
        }
        return inHalves(inHalves(place.subtract(middle))).normalize();
    }

    /** The place on it that lies in this direction from its middle, seen from there. */
    public Vec3 towards(Vec3 way) {
        return way.scale(1.0 / size(way));
    }

    /** This much longer to every side. */
    ShieldBody grown(double by) {
        Vec3 more = half.add(by, by, by);
        return new ShieldBody(middle, more, isBall, sheets == null ? null : new ShieldSheets(more));
    }

    /** After which share of a straight way something comes in, or infinity; also if it starts inside. Seen in half lengths an oval is a ball of size 1. */
    double entry(Vec3 from, Vec3 to) {
        if (sheets != null) {
            return sheets.entry(from.subtract(middle), to.subtract(middle));
        }
        Vec3 start = inHalves(from.subtract(middle));
        Vec3 way = inHalves(to.subtract(from));
        double length = way.lengthSqr();
        double inward = -start.dot(way);
        if (inward <= 0.0 || start.length() < 1.0 - ROUNDED) {
            return Double.POSITIVE_INFINITY;
        }
        double miss = start.cross(way).lengthSqr() / length;
        double share = miss < 1.0 ? Math.max(0.0, inward / length - Math.sqrt((1.0 - miss) / length)) : Double.POSITIVE_INFINITY;
        return share <= 1.0 ? share : Double.POSITIVE_INFINITY;
    }
}
