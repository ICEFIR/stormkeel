package dev.projectneutron.neutron.block;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.jetbrains.annotations.Nullable;

/**
 * Where a window of `WindowGlass` goes on, and where it has an edge. One rule for all shapes, so that both sides always agree: it goes on where
 * the glass of two pieces ends on the same line in space.
 *
 * | Piece | Its lines | Goes on into |
 * |---|---|---|
 * | slant | its foot and its head | any slant with foot or head there, also over a ridge; a whole block with an edge there, if the slant leads away from it |
 * | slant | its two flanks | the same piece beside it |
 * | whole block | the edges of its sides | a whole block beside it; such a slant, on that very edge; round a corner of two or three walls one block thick |
 *
 * A side of a whole block from which a slant right beside it leads on is not drawn, and so none of its edges is.
 *
 * The game draws anew only the blocks around a change, so nothing here looks further than one block from the `middle`, the block that is drawn.
 * Where a corner hangs on a block two away, it is drawn: one pixel of the edge may then show in a window that goes on.
 */
public record WindowJoins(Function<BlockPos, Piece> blocks, BlockPos middle) {
    /** What one space holds, as far as a window cares. A slant lies between foot and head, in halves of a block: inward and up from the lower outer edge of its space. */
    public record Piece(Kind kind, @Nullable Direction in, int footIn, int footUp, int headIn, int headUp) {
        public static final Piece AIR = new Piece(Kind.AIR, null, 0, 0, 0, 0), OPAQUE = new Piece(Kind.OPAQUE, null, 0, 0, 0, 0), WHOLE = new Piece(Kind.WHOLE, null, 0, 0, 0, 0);

        public static Piece slant(Direction in, int footIn, int footUp, int headIn, int headUp) {
            return new Piece(Kind.SLANT, in, footIn, footUp, headIn, headUp);
        }

        boolean slanted() {
            return kind == Kind.SLANT;
        }

        /** The height of its foot or head, or how far that lies along the axis of its slant, counted in halves of a block from the world's middle. */
        private int end(BlockPos pos, boolean head, boolean height) {
            if (height) {
                return 2 * pos.getY() + (head ? headUp : footUp);
            }
            int inward = head ? headIn : footIn;
            return 2 * pos.get(in.getAxis()) + (in.getAxisDirection() == Direction.AxisDirection.POSITIVE ? inward : 2 - inward);
        }
    }

    public enum Kind { AIR, OPAQUE, WHOLE, SLANT }

    private boolean near(BlockPos pos) {
        return Math.abs(pos.getX() - middle.getX()) <= 1 && Math.abs(pos.getY() - middle.getY()) <= 1 && Math.abs(pos.getZ() - middle.getZ()) <= 1;
    }

    private boolean whole(BlockPos pos) {
        return near(pos) && blocks.apply(pos).kind() == Kind.WHOLE;
    }

    /** Whether something opaque stands there; also if that is too far away to know. */
    private boolean shut(BlockPos pos) {
        return !near(pos) || blocks.apply(pos).kind() == Kind.OPAQUE;
    }

    /** Whether the drawn block has glass that looks this way. The client asks about every face, also those that a slant does not have; and a slant is seen as the side of a block that it is nearer to. */
    private boolean has(Direction face) {
        Piece own = blocks.apply(middle);
        return own.kind() == Kind.WHOLE || own.slanted() && face.getAxis() == (own.headUp() - own.footUp() > own.headIn() - own.footIn() ? own.in().getAxis() : Direction.Axis.Y);
    }

    /** Whether the window goes on from a face of the drawn block to one side; never from a face that it does not have. */
    public boolean runs(Direction face, Direction to) {
        return has(face) && runs(middle, face, to);
    }

    /** The same for the corner between two sides: both go on, and what lies beyond each goes on beyond the other too. */
    public boolean runs(Direction face, Direction one, Direction two) {
        return runs(face, one) && runs(face, two) && beyond(face, one, two) && beyond(face, two, one);
    }

    private boolean runs(BlockPos pos, Direction face, Direction to) {
        Piece own = blocks.apply(pos);
        if (own.slanted()) {
            return to.getAxis().isVertical() || to.getAxis() == own.in().getAxis() ? !partners(pos, to == Direction.UP || to == own.in()).isEmpty() : carries(pos, to);
        }
        return whole(pos.relative(to)) || !slantsOver(pos, face, to).isEmpty() || turns(pos, face, to);
    }

    /** Round a corner go two walls one block thick, each on from this block, and perhaps a third that fills the place between them. Else it is the end of a wall or a thick lump, and those have edges. */
    private boolean turns(BlockPos pos, Direction face, Direction to) {
        BlockPos behind = pos.relative(face.getOpposite()), beside = pos.relative(to.getOpposite()), inside = behind.relative(to.getOpposite());
        if (shut(pos.relative(to)) || !whole(behind) || !whole(beside) || !near(inside)) {
            return false;
        }
        return !whole(inside) || Stream.of(Direction.values()).anyMatch(third -> third.getAxis() != face.getAxis() && third.getAxis() != to.getAxis()
            && whole(pos.relative(third)) && whole(behind.relative(third)) && whole(beside.relative(third)) && near(inside.relative(third)) && !whole(inside.relative(third)));
    }

    /** Whether the glass that lies beyond one side of the drawn face goes on to another side. */
    private boolean beyond(Direction face, Direction one, Direction two) {
        Piece own = blocks.apply(middle);
        BlockPos next = middle.relative(one);
        if (own.slanted()) {
            boolean along = two.getAxis().isVertical() || two.getAxis() == own.in().getAxis();
            return along ? !partners(next, two == Direction.UP || two == own.in()).isEmpty() : partners(middle, one == Direction.UP || one == own.in()).stream().allMatch(other -> carries(other, two));
        }
        if (whole(next)) {   // on in the same plane, or up the wall that stands on it
            return whole(next.relative(face)) ? runs(next.relative(face), one.getOpposite(), two) : runs(next, face, two);
        }
        List<BlockPos> slants = slantsOver(middle, face, one);
        return slants.isEmpty() ? runs(middle, one, two) : slants.stream().allMatch(slant -> carries(slant, two));   // else round the corner, on this block's other side
    }

    /** Whether the same piece stands beside this one. */
    private boolean carries(BlockPos pos, Direction to) {
        BlockPos next = pos.relative(to);
        return near(next) && blocks.apply(next).equals(blocks.apply(pos));
    }

    /** The pieces into which a slant goes on at its head or foot; where more than two meet on one line, all count, so that nothing hangs on which is found first. */
    private List<BlockPos> partners(BlockPos pos, boolean head) {
        Piece own = blocks.apply(pos);
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos other : around(pos, own.in().getAxis())) {
            Piece there = near(other) ? blocks.apply(other) : Piece.AIR;
            if (there.slanted() ? there.in().getAxis() == own.in().getAxis() && (meet(pos, own, head, other, there, true) || meet(pos, own, head, other, there, false))
                : there.kind() == Kind.WHOLE && Stream.of(Direction.UP, Direction.DOWN, own.in(), own.in().getOpposite()).anyMatch(side -> leaves(other, side, pos, own, head) && !shut(other.relative(side)))) {
                out.add(other);
            }
        }
        return out;
    }

    private static boolean meet(BlockPos pos, Piece one, boolean head, BlockPos other, Piece two, boolean its) {
        return one.end(pos, head, true) == two.end(other, its, true) && one.end(pos, head, false) == two.end(other, its, false);
    }

    /** The slants into which a whole block goes on over the edge between two of its sides. */
    private List<BlockPos> slantsOver(BlockPos pos, Direction one, Direction two) {
        List<BlockPos> out = new ArrayList<>();
        if (one.getAxis().isVertical() == two.getAxis().isVertical()) {
            return out;
        }
        Direction.Axis axis = one.getAxis().isVertical() ? two.getAxis() : one.getAxis();
        for (BlockPos other : around(pos, axis)) {
            Piece there = near(other) ? blocks.apply(other) : Piece.AIR;
            if (there.slanted() && there.in().getAxis() == axis) {
                for (boolean head : new boolean[] {true, false}) {
                    boolean here = touches(pos, one, other, there, head) && touches(pos, two, other, there, head);
                    for (Direction side : List.of(one, two)) {
                        if (leaves(pos, side, other, there, head) && (here && !shut(pos.relative(side)) || other.equals(pos.relative(side))) && !out.contains(other)) {
                            out.add(other);
                        }
                    }
                }
            }
        }
        return out;
    }

    private static List<BlockPos> around(BlockPos pos, Direction.Axis axis) {
        Direction way = Direction.get(Direction.AxisDirection.POSITIVE, axis);
        return IntStream.range(0, 9).filter(i -> i != 4).mapToObj(i -> pos.relative(way, i % 3 - 1).above(i / 3 - 1)).toList();
    }

    /** Whether a slant ends in the plane of one side of a whole block. */
    private static boolean touches(BlockPos block, Direction side, BlockPos pos, Piece slant, boolean head) {
        return slant.end(pos, head, side.getAxis().isVertical()) == 2 * block.get(side.getAxis()) + (side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 2 : 0);
    }

    /** Whether a slant ends on an edge of one side of a whole block and leads away beyond that side. */
    private static boolean leaves(BlockPos block, Direction side, BlockPos pos, Piece slant, boolean head) {
        boolean height = side.getAxis().isVertical();
        Direction across = height ? slant.in() : Direction.UP;
        int away = slant.end(pos, !head, height) - slant.end(pos, head, height);
        return touches(block, side, pos, slant, head) && (touches(block, across, pos, slant, head) || touches(block, across.getOpposite(), pos, slant, head))
            && (side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? away > 0 : away < 0);
    }

    /** Whether a side of a whole block lies within the window: against another one, or where a slant beside it leads on. */
    static boolean hides(Direction side, Piece neighbor) {
        BlockPos beside = BlockPos.ZERO.relative(side);
        return neighbor.kind() == Kind.WHOLE || neighbor.slanted() && (side.getAxis().isVertical() || side.getAxis() == neighbor.in().getAxis())
            && (leaves(BlockPos.ZERO, side, beside, neighbor, true) || leaves(BlockPos.ZERO, side, beside, neighbor, false));
    }
}
