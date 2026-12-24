package dev.projectneutron.neutron.block;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;

/**
 * What is drawn of a piece of veilglass. A flat outer side is a blue face that one sees from outside only. Where a window goes in steps, the
 * side of one step would still be seen from within, across the notch before the next. So the sides at a notch are left out, and one straight
 * slant goes over it from corner to corner: whoever is within a window that bulges outward stands behind all of them.
 *
 * <pre>
 *   outside  . . /X      X: the glass at whose side `g` the notch ends, `.`: the notch
 *            / A B       A, B: the tread, glass that looks out towards `f`; each draws its own part of the slant
 *   from A to X: towards `f`; from X to A: towards `g`
 * </pre>
 *
 * A notch is one block deep and up to {@value #LONGEST} long, either way round. Longer ones, and those deeper both ways, are the inner corner of
 * two walls: they stay square, and across such a corner one sees the outside of the other wall.
 */
public record VeilSteps(Function<BlockPos, Piece> blocks, BlockPos middle) {
    /**
     * So far from a block its look may depend on others. No farther: the world is drawn in cubes of sixteen blocks, and with a shader pack a block
     * at the edge of one sees only two beyond it. The game itself draws anew only what lies one block from a change: `redraw` names the rest.
     */
    static final int LONGEST = 2;

    /** What one space holds: the outer sides of a piece of this glass, none for anything else; `shut`: no slant can go through it; `closed`: which of its sides hide all that lies behind them. */
    public record Piece(Set<Direction> outer, boolean shut, Set<Direction> closed) {
        public static final Piece AIR = new Piece(Set.of(), false, Set.of()), HULL = new Piece(Set.of(), true, Set.of(Direction.values()));

        public static Piece glass(Set<Direction> outer) {
            return new Piece(outer, false, Set.of());
        }

        boolean isGlass() {
            return !outer.isEmpty();
        }

        private boolean looks(Direction one, Direction two) {
            return outer.contains(one) && outer.contains(two);
        }
    }

    /**
     * The part of a slant that lies before the side `f` of one block of a tread: the `part`th from the notch's end, of `run`. The slant falls towards
     * `g`; `above` and `below`: whether the notch is open there and gets a lid.
     */
    public record Slant(Direction f, Direction g, int part, int run, boolean above, boolean below) {}

    public record Look(List<Direction> sides, List<Slant> slants) {}

    /** All glass that may look different after a change, in sections that the game does not draw anew by itself. `glass`: where such a piece stands now. */
    public static void redraw(Predicate<BlockPos> glass, BlockPos changed, Consumer<BlockPos> again) {
        for (Direction way : Direction.Plane.HORIZONTAL) {
            BlockPos far = changed.relative(way, LONGEST);
            if (SectionPos.asLong(far) == SectionPos.asLong(changed.relative(way))) {
                continue;
            }
            Direction side = way.getClockWise();
            for (BlockPos at : BlockPos.betweenClosed(far.relative(side).below(), far.relative(side.getOpposite()).above())) {
                if (glass.test(at)) {
                    again.accept(at);
                }
            }
        }
    }

    /** How long the notch is that ends at the side `g` of the piece at `x`, with a tread that looks towards `f`; 0 if there is none to go over. */
    private int run(BlockPos x, Direction f, Direction g) {
        if (!blocks.apply(x).looks(f, g)) {
            return 0;
        }
        for (int part = 1; part <= LONGEST; part++) {
            BlockPos open = x.relative(g, part);
            Piece notch = blocks.apply(open), tread = blocks.apply(open.relative(f.getOpposite()));
            if (notch.isGlass() || notch.shut || !tread.outer.contains(f)) {
                return 0;
            }
            if (tread.outer.contains(g)) {
                return part;
            }
        }
        return 0;
    }

    /** The part of a slant before the side `f` of the piece at `tread`, if it falls towards `g`; `run` 0: none. */
    private Slant part(BlockPos tread, Direction f, Direction g) {
        for (int part = 1; part <= LONGEST; part++) {
            BlockPos x = tread.relative(g, -part).relative(f);
            if (blocks.apply(x).isGlass()) {
                int run = run(x, f, g);
                return new Slant(f, g, part, run >= part ? run : 0, false, false);
            }
        }
        return new Slant(f, g, 1, 0, false, false);
    }

    /** Whether one can see into the notch before the side `f` from above or below. */
    private boolean opens(Slant slant, Direction upright) {
        Piece cover = blocks.apply(middle.relative(slant.f).relative(upright));
        return !cover.closed.contains(upright.getOpposite()) && !part(middle.relative(upright), slant.f, slant.g).equals(slant);
    }

    public Look look() {
        List<Direction> sides = new ArrayList<>();
        List<Slant> slants = new ArrayList<>();
        for (Direction side : Direction.Plane.HORIZONTAL) {
            if (!blocks.apply(middle).outer.contains(side)) {
                continue;
            }
            boolean flat = true;
            for (Direction other : new Direction[] {side.getClockWise(), side.getCounterClockWise()}) {
                Slant slant = part(middle, side, other);
                flat &= slant.run == 0 && run(middle, other, side) == 0;
                if (slant.run > 1 || slant.run == 1 && side == other.getClockWise()) {   // over a single block it is the same from both ends, and one of them draws it
                    slants.add(new Slant(side, other, slant.part, slant.run, opens(slant, Direction.UP), opens(slant, Direction.DOWN)));
                }
            }
            if (flat) {
                sides.add(side);
            }
        }
        return new Look(List.copyOf(sides), List.copyOf(slants));
    }
}
