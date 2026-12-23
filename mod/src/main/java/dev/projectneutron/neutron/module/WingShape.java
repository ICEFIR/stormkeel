package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.module.WingBody.Space;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Where the parts of a Fiorwing lie. The drum's own space counts from the middle of the foot: x across, y up, z out from the hull. A
 * blade's counts from its hinge: x along the hinge, y along the rows, z out of the lit side. Lying flat, a blade points back over the hull.
 */
public final class WingShape {
    static final int DRUM = 0, UPPER = 1, LOWER = 2;   // which part a body belongs to
    /** The drum, five blocks wide with its corners stepped, and the two necks. */
    private static final List<AABB> DRUM_BOXES = List.of(new AABB(-2.5, -1.5, -0.5, 2.5, 1.5, 3.5), new AABB(-2, -2, -0.5, 2, 2, 3.5), new AABB(-1.5, -2.5, -0.5, 1.5, 2.5, 3.5),
        new AABB(-0.5, 2.5, 1.5, 0.5, 3.5, 2.5), new AABB(-0.5, -3.5, 1.5, 0.5, -2.5, 2.5));
    private static final double HINGE_UP = 3.25, HINGE_OUT = 2, THICK = 1.5;
    /** From the foot to where a blade begins, for looking around. */
    static final int REACH = 4;

    /** How the wrench has set the wing, in degrees: how far its blades stand up from lying flat, shut and open, and how far the drum is turned. */
    public record Pose(int shut, int open, int roll) {
        public static final int STEP = 15, MOST_OPEN = 165;
        static final Pose NEW = new Pose(15, 75, 0);

        boolean legal() {
            return shut >= 0 && shut <= MOST_OPEN && open >= shut + STEP && open <= MOST_OPEN && roll >= -180 && roll <= 180;
        }
    }

    private WingShape() {}

    /** Half the width of a blade at a row: it narrows in steps of half a block on each side. */
    public static double half(int row) {
        return row <= 3 ? 2.5 : row <= 6 ? 2 : 1.5;
    }

    /** Which way is up for an unturned drum that stands out this way. */
    private static Direction up(Direction out) {
        return out == Direction.UP ? Direction.NORTH : out == Direction.DOWN ? Direction.SOUTH : Direction.UP;
    }

    /** The roll that turns the upper edge of a drum this way. */
    static int rollToward(Direction out, Direction way) {
        Vector3d up = Turned.step(up(out)), to = Turned.step(way);
        return way.getAxis() == out.getAxis() ? 0 : (int) Math.round(Math.toDegrees(Math.atan2(new Vector3d(up).cross(to).dot(Turned.step(out)), up.dot(to))));
    }

    /** The same pose after everything was turned or mirrored; the drum stands out this way now. */
    static Pose turned(Pose pose, Direction out, Lie before, Lie now) {
        if (before.equals(now)) {
            return pose;
        }
        Vector3d outBefore = before.from(now, Turned.step(out));
        Vector3d up = now.from(before, frame(Direction.getNearest(outBefore.x, outBefore.y, outBefore.z), pose.roll()).transform(new Vector3d(0, 1, 0)));
        frame(out, 0).conjugate().transform(up);
        return new Pose(pose.shut(), pose.open(), (int) Math.round(Math.toDegrees(Math.atan2(-up.x, up.y))));
    }

    /** From the drum's own space to directions in the level. */
    public static Quaterniond frame(Direction out, int roll) {
        Direction up = up(out);
        var right = up.getNormal().cross(out.getNormal());
        return new Quaterniond().setFromNormalized(new Matrix3d(new Vector3d(right.getX(), right.getY(), right.getZ()), Turned.step(up), Turned.step(out))).rotateZ(Math.toRadians(roll));
    }

    /** From a blade's own space to directions in the level: 0 shut, 1 open. */
    public static Quaterniond turn(Direction out, Pose pose, boolean lower, double opened) {
        return frame(out, pose.roll() + (lower ? 180 : 0)).rotateX(Math.toRadians(pose.shut() + (pose.open() - pose.shut()) * opened - 90));
    }

    /** The middle of a blade's hinge, from the middle of the foot. */
    public static Vector3d hinge(Direction out, Pose pose, boolean lower) {
        return frame(out, pose.roll() + (lower ? 180 : 0)).transform(new Vector3d(0, HINGE_UP, HINGE_OUT));
    }

    static Vector3d middle(BlockPos at) {
        return new Vector3d(at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5);
    }

    /** The part at a place, rows counted down for the lower blade. */
    public static Turned part(BlockPos foot, Direction out, Pose pose, BlockPos place, double opened) {
        boolean lower = place.getY() < 0;
        int row = Math.abs(place.getY());
        double half = half(row);
        return Turned.of(new AABB(-half, row - 0.5, -THICK / 2, half, row + 0.5, THICK / 2), turn(out, pose, lower, opened), new Vector3d(), hinge(out, pose, lower).add(middle(foot)));
    }

    public static List<Turned> drum(BlockPos foot, Direction out, int roll) {
        return DRUM_BOXES.stream().map(box -> Turned.of(box, frame(out, roll), new Vector3d(), middle(foot))).toList();
    }

    /** What the drum and the parts at some places fill, without the foot's own space. */
    static Map<Space, Fill> fills(BlockPos foot, Direction out, Pose pose, Iterable<BlockPos> places, double opened) {
        Map<Space, Fill> into = new HashMap<>();
        drum(foot, out, pose.roll()).forEach(box -> fill(foot, box, DRUM, into));
        places.forEach(place -> fill(foot, part(foot, out, pose, place, opened), place.getY() < 0 ? LOWER : UPPER, into));
        return into;
    }

    static Map<Space, Fill> fill(BlockPos foot, Turned box, int part, Map<Space, Fill> into) {
        AABB around = box.around();
        for (BlockPos at : BlockPos.betweenClosed(BlockPos.containing(around.getMinPosition()), BlockPos.containing(around.getMaxPosition()))) {
            long cells = 0;
            for (int i = 0; i < 64; i++) {
                if (box.holds(at.getX() + (i % 4 + 0.5) / 4, at.getY() + (i / 4 % 4 + 0.5) / 4, at.getZ() + (i / 16 + 0.5) / 4)) {
                    cells |= 1L << i;
                }
            }
            if (cells != 0 && !at.equals(foot)) {
                into.merge(new Space(at.immutable(), part), Fill.of(cells), (a, b) -> Fill.of(a.solid() | b.solid()));
            }
        }
        return into;
    }
}
