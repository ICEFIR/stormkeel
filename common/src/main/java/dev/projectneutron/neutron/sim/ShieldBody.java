package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The shape of a shield: a plain oval, or sheets of light round a dwarven ship. A ball is one with three equal lengths. The same numbers as in {@code shield_oval.rs}, which
 * decides who is hit; here they say what is near, what is sheltered, and what is drawn. Places are along the axes of the ship or the world.
 *
 * @param middle from the middle of the block that makes the shield
 * @param half   half its length along each axis
 * @param isBall a ball round its block, which does not turn with a ship. The oval round a whole ship is none, even if all its lengths are equal.
 * @param sheets stand there instead of the oval, which then only says what is aimed at the ship; null for all but dwarven ships
 */
public record ShieldBody(Vec3 middle, Vec3 half, boolean isBall, @Nullable ShieldSheets sheets) {
    /** What rounds to the surface is outside, as in Rust. */
    private static final double ROUNDED = 1.0e-6;

    /** The oval round a whole ship. */
    public ShieldBody(Vec3 middle, Vec3 half) {
        this(middle, half, false, null);
    }

    /** Sheets of light on the faces of a body of this size. */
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
        double size = inHalves(from).length();
        return size < 1.0e-9 ? -Math.min(half.x, Math.min(half.y, half.z)) : from.length() * (1.0 - 1.0 / size);
    }

    /** Whether a place is sheltered by it. */
    public boolean holds(Vec3 place) {
        return sheets != null ? sheets.holds(place.subtract(middle)) : inHalves(place.subtract(middle)).lengthSqr() <= 1.0;
    }

    /**
     * Whether it keeps a blow away from a place. Sheets do if one of them lies between the two, as for a shot; so a blow reaches
     * through a gap. An oval shelters all that is in it, unless the blow had come through it already.
     *
     * @param pushes   how far each sheet is from its place now
     * @param cameThrough whether it stood round the blow when that came
     */
    boolean covers(Vec3 blow, Vec3 place, Vec2[] pushes, boolean cameThrough) {
        return sheets != null ? sheets.entry(blow.subtract(middle), place.subtract(middle), pushes) <= 1.0 : !cameThrough && holds(place);
    }

    /** Straight out from it at a place on it, or from the sheet with this number if it has any. */
    Vec3 outward(Vec3 place, int sheet) {
        if (sheets != null) {
            return sheets.all().get(sheet).out();
        }
        return inHalves(inHalves(place.subtract(middle))).normalize();
    }

    /** The place on it that lies in this direction from its middle, seen from there. */
    public Vec3 towards(Vec3 way) {
        return way.scale(1.0 / inHalves(way).length());
    }

    /** This much longer to every side. For sheets it is a ball round all of them. */
    ShieldBody grown(double by) {
        if (sheets != null) {
            double all = reach() + by;
            return new ShieldBody(middle, new Vec3(all, all, all));
        }
        return new ShieldBody(middle, half.add(by, by, by), isBall, null);
    }

    /** After which share of a straight way something comes in, or infinity; also if it starts inside. Seen in half lengths it is a ball of size 1. */
    double entry(Vec3 from, Vec3 to) {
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
