package dev.projectneutron.neutron.client.line;

import dev.projectneutron.neutron.block.line.Joints.Arm;
import dev.projectneutron.neutron.block.line.Joints.Piece;
import dev.projectneutron.neutron.block.line.Surface;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import org.jetbrains.annotations.Nullable;

/** The boxes that make up one layer of a line, in sixteenths on its surface. `lines.py` builds the same ones for the ship previews. */
final class LineBoxes {
    /**
     * From `a0` to `a1` along `u`, `b0` to `b1` along `v`, both counted from the middle of the face, and `h0` to `h1` above
     * the surface. `level` is the depth of a box that stands upright on an edge, where the slope of the surface does not
     * matter; `open` are the sides to draw besides the top.
     */
    record Box(Direction u, Direction v, double a0, double a1, double b0, double b1, double h0, double h1, @Nullable Double level, Set<Direction> open) {
        /** Where `a` lies on the texture, in pixels. A piece beyond the edge repeats the last ones: right on the edge the next texture would show through. */
        double column(double a) {
            return Math.clamp(a + 8 - (a0 >= 8 ? a1 - 8 : 0), 0, 16);
        }
    }

    private static final double STAGGER = 0.05;

    private LineBoxes() {}

    /** Whether the end of a line on this edge can be seen, because no other line and no `foot` goes on from there. */
    private static boolean open(@Nullable Arm arm) {
        return arm == null || arm.wrap() || arm.gap() != null && arm.gap() == 0;
    }

    /** How far a layer runs over the edge, not counting what `foot` adds. */
    private static double past(Arm arm, int height) {
        return arm.wrap() ? height : arm.gap() != null && arm.gap() == 0 ? -behind(height) : 0;
    }

    /** At a crystal the layers would all end in one plane; each ends a little behind the one below it, and the lowest touches. */
    private static double behind(int height) {
        return STAGGER * (height - 1);
    }

    static double depth(Surface surface, Direction u, Direction v, double a, double b) {
        return surface.depth() + (surface.at(u) - surface.depth()) * a / 8 + (surface.at(v) - surface.depth()) * b / 8;
    }

    static List<Box> of(Piece piece, int width, int height) {
        List<Box> out = new ArrayList<>();
        Direction side = piece.strand().side();
        Map<Direction, Arm> arms = piece.arms();
        double half = width / 2.0;
        for (Direction.Axis axis : Direction.Axis.values()) {
            if (axis == piece.strand().face().getAxis() || side != null && axis == side.getAxis()) {
                continue;
            }
            Direction u = Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE);
            Direction v = side != null ? side : across(piece.strand().face(), axis);
            Arm ahead = arms.get(u), behind = arms.get(u.getOpposite());
            boolean crossed = side == null && (arms.containsKey(v) || arms.containsKey(v.getOpposite()));
            boolean first = side != null || out.isEmpty();
            if (ahead == null && behind == null && (crossed || !first)) {
                continue;   // the other direction draws the middle
            }
            if (side == null && crossed && axis != runs(piece)) {   // arms that end on the sides of the run through the middle
                for (Direction toward : new Direction[] {u, u.getOpposite()}) {
                    if (arms.get(toward) != null) {
                        out.add(arm(toward, v, half, -half, half, height, arms.get(toward)));
                    }
                }
                continue;
            }
            Set<Direction> open = EnumSet.of(v, v.getOpposite());
            if (open(ahead)) {
                open.add(u);
            }
            if (open(behind)) {
                open.add(u.getOpposite());
            }
            out.add(new Box(u, v, behind == null ? -half : -8 - past(behind, height), ahead == null ? half : 8 + past(ahead, height),
                side == null ? -half : 8 - half, side == null ? half : 8, 0, height, null, open));
        }
        if (side != null && arms.get(side.getOpposite()) != null) {   // across to the whole line beside it
            Direction u = side.getOpposite();
            Direction v = across(piece.strand().face(), u.getAxis());
            out.add(arm(u, v, half - 8, -half, half, height, arms.get(u)));
        }
        arms.forEach((toward, arm) -> {
            Direction v = side != null && toward.getAxis() != side.getAxis() ? side : across(piece.strand().face(), toward.getAxis());
            boolean flush = v == side;
            if (arm.gap() != null && arm.gap() > 0) {   // over the ground beside a slope as well, so level from the edge on
                Surface surface = piece.strand().surface();
                boolean runsLevel = surface.deeper() != null && surface.deeper().getAxis() == toward.getAxis();
                out.add(new Box(toward, v, 8, 8 + arm.gap() - behind(height), flush ? 8 - half : -half, flush ? 8 : half, 0, height, runsLevel ? (double) surface.at(toward) : null, EnumSet.of(toward, v, v.getOpposite())));
            }
            if (arm.climb() > 0) {
                Set<Direction> open = EnumSet.of(toward.getOpposite(), v, v.getOpposite());
                out.add(new Box(toward, v, 8 - height, 8, flush ? 8 - half : -half, flush ? 8 : half, 0, arm.climb() + height, (double) piece.strand().surface().at(toward), open));
            }
        });
        return out;
    }

    private static Box arm(Direction toward, Direction v, double from, double b0, double b1, int height, Arm arm) {
        Set<Direction> open = EnumSet.of(v, v.getOpposite());
        if (open(arm)) {
            open.add(toward);
        }
        return new Box(toward, v, from, 8 + past(arm, height), b0, b1, 0, height, null, open);
    }

    /** The direction that lies in the face and at a right angle to `axis`. */
    private static Direction across(Direction face, Direction.Axis axis) {
        for (Direction.Axis other : Direction.Axis.values()) {
            if (other != axis && other != face.getAxis()) {
                return Direction.fromAxisAndDirection(other, Direction.AxisDirection.POSITIVE);
            }
        }
        throw new IllegalArgumentException(face + " " + axis);
    }

    /** The axis whose line goes through the middle when both have arms: the one with two, else the first. */
    private static Direction.Axis runs(Piece piece) {
        Direction.Axis first = null;
        for (Direction.Axis axis : Direction.Axis.values()) {
            if (axis == piece.strand().face().getAxis()) {
                continue;
            }
            boolean both = piece.arms().containsKey(Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE)) && piece.arms().containsKey(Direction.fromAxisAndDirection(axis, Direction.AxisDirection.NEGATIVE));
            if (both) {
                return axis;
            }
            first = first == null ? axis : first;
        }
        return first;
    }
}
