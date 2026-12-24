package dev.projectneutron.neutron.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.block.WindowJoins.Kind;
import dev.projectneutron.neutron.block.WindowJoins.Piece;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class WindowJoinsTest {
    private static final BlockPos MIDDLE = new BlockPos(8, 8, 8);
    private static final List<Piece> ANYTHING = Stream.concat(Stream.of(Piece.AIR, Piece.OPAQUE, Piece.WHOLE), slants().stream()).toList();

    private static Piece steep(Direction in, boolean upper) {
        return upper ? Piece.slant(in, 1, 0, 2, 2) : Piece.slant(in, 0, 0, 1, 2);
    }

    private static Piece shallow(Direction in, boolean upper) {
        return upper ? Piece.slant(in, 0, 1, 2, 2) : Piece.slant(in, 0, 0, 2, 1);
    }

    private static Piece diagonal(Direction in) {
        return Piece.slant(in, 0, 0, 2, 2);
    }

    private static List<Piece> slants() {
        List<Piece> out = new ArrayList<>();
        for (Direction in : Direction.Plane.HORIZONTAL) {
            out.addAll(List.of(steep(in, false), steep(in, true), shallow(in, false), shallow(in, true), diagonal(in)));
        }
        return out;
    }

    /** Blocks in the air; it remembers which places further than one block from one of them somebody looked at. */
    private static final class Scene {
        final Map<BlockPos, Piece> blocks = new HashMap<>();
        final Set<BlockPos> far = new HashSet<>();
        BlockPos from = MIDDLE;

        Piece at(BlockPos pos) {
            if (Math.max(Math.abs(pos.getX() - from.getX()), Math.max(Math.abs(pos.getY() - from.getY()), Math.abs(pos.getZ() - from.getZ()))) > 1) {
                far.add(pos.immutable());
            }
            return blocks.getOrDefault(pos, Piece.AIR);
        }

        boolean whole(BlockPos pos) {
            return at(pos).kind() == Kind.WHOLE;
        }

        boolean runs(BlockPos pos, Direction face, Direction to) {
            return new WindowJoins(this::at, pos).runs(face, to);
        }
    }

    // --- The plain, slow reference: every sheet of glass by its corners in space, counted in halves of a block ---

    /** The line between two points; the lower one comes first. */
    private record Line(BlockPos a, BlockPos b) {
        static Line of(BlockPos a, BlockPos b) {
            return a.compareTo(b) < 0 ? new Line(a, b) : new Line(b, a);
        }

        boolean holds(BlockPos p) {
            return a.equals(p) || b.equals(p);
        }
    }

    /** One drawn face of a piece. For a slant `face` says nothing. */
    private record Sheet(BlockPos cell, Direction face) {}

    private static final class Reference {
        private final Scene scene;

        Reference(Scene scene) {
            this.scene = scene;
        }

        private static BlockPos low(BlockPos cell) {
            return new BlockPos(2 * cell.getX(), 2 * cell.getY(), 2 * cell.getZ());
        }

        /** The edge of a whole block between two of its sides. */
        private static Line edge(BlockPos cell, Direction one, Direction two) {
            BlockPos a = low(cell).offset(1, 1, 1).relative(one).relative(two);
            Direction along = Direction.get(Direction.AxisDirection.POSITIVE, other(one.getAxis(), two.getAxis()));
            return Line.of(a.relative(along), a.relative(along.getOpposite()));
        }

        private static Direction.Axis other(Direction.Axis one, Direction.Axis two) {
            return List.of(Direction.Axis.values()).stream().filter(a -> a != one && a != two).findFirst().orElseThrow();
        }

        /** Foot or head of a slant. */
        private static Line end(BlockPos cell, Piece slant, boolean head) {
            BlockPos outer = low(cell).offset(1, 0, 1).relative(slant.in().getOpposite()).relative(slant.in(), head ? slant.headIn() : slant.footIn()).above(head ? slant.headUp() : slant.footUp());
            return Line.of(outer.relative(slant.in().getClockWise()), outer.relative(slant.in().getCounterClockWise()));
        }

        private static Line flank(BlockPos cell, Piece slant, Direction side) {
            BlockPos foot = end(cell, slant, false).a().relative(side, 0), head = end(cell, slant, true).a();
            int at = 2 * cell.get(side.getAxis()) + (side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 2 : 0);
            return Line.of(moved(foot, side.getAxis(), at), moved(head, side.getAxis(), at));
        }

        private static BlockPos moved(BlockPos p, Direction.Axis axis, int at) {
            return new BlockPos(axis == Direction.Axis.X ? at : p.getX(), axis == Direction.Axis.Y ? at : p.getY(), axis == Direction.Axis.Z ? at : p.getZ());
        }

        /** The axis nearest to where the glass of a slant looks; up and down if two are as near. So the model's sides are sorted. */
        static Direction.Axis seen(Piece slant) {
            return slant.headUp() - slant.footUp() > slant.headIn() - slant.footIn() ? slant.in().getAxis() : Direction.Axis.Y;
        }

        private static int plane(BlockPos cell, Direction side) {
            return 2 * cell.get(side.getAxis()) + (side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 2 : 0);
        }

        private static List<BlockPos> around(BlockPos cell) {
            return BlockPos.betweenClosedStream(cell.offset(-1, -1, -1), cell.offset(1, 1, 1)).map(BlockPos::immutable).filter(p -> !p.equals(cell)).toList();
        }

        /** Whether a slant, one of whose ends is an edge of a whole block, leads away out of that block's box through a side: its other end lies beyond the plane of that side. */
        private static boolean out(BlockPos block, Direction side, BlockPos cell, Piece slant, boolean head) {
            int plane = plane(block, side), here = end(cell, slant, head).a().get(side.getAxis()), there = end(cell, slant, !head).a().get(side.getAxis()), way = side.getAxisDirection().getStep();
            return side.getAxis() != slant.in().getClockWise().getAxis() && here == plane && (there - plane) * way > 0;
        }

        private static boolean onEdge(BlockPos block, Line line) {
            for (Direction one : Direction.values()) {
                for (Direction two : Direction.values()) {
                    if (one.getAxis() != two.getAxis() && edge(block, one, two).equals(line)) {
                        return true;
                    }
                }
            }
            return false;
        }

        /** The slant right beside a block that takes the place of one of its sides. */
        boolean closed(BlockPos block, Direction side) {
            BlockPos cell = block.relative(side);
            Piece slant = scene.at(cell);
            for (boolean head : new boolean[] {true, false}) {
                if (slant.slanted() && onEdge(block, end(cell, slant, head)) && out(block, side, cell, slant, head)) {
                    return true;
                }
            }
            return false;
        }

        boolean drawn(BlockPos block, Direction side) {
            return !scene.whole(block.relative(side)) && !closed(block, side);
        }

        /** The slants that go on from the edge between two sides of a block. */
        Set<BlockPos> slantsAt(BlockPos block, Direction face, Direction to) {
            Set<BlockPos> out = new HashSet<>();
            Line line = edge(block, face, to);
            for (BlockPos cell : around(block)) {
                Piece slant = scene.at(cell);
                for (boolean head : new boolean[] {true, false}) {
                    if (!slant.slanted()) {
                        continue;
                    }
                    for (Direction side : List.of(face, to)) {
                        boolean over = end(cell, slant, head).equals(line) && scene.at(block.relative(side)).kind() != Kind.OPAQUE;
                        boolean beside = cell.equals(block.relative(side)) && onEdge(block, end(cell, slant, head)) && other(face.getAxis(), to.getAxis()) == slant.in().getClockWise().getAxis();   // the side is not there, nor are its edges
                        if ((over || beside) && out(block, side, cell, slant, head)) {
                            out.add(cell);
                        }
                    }
                }
            }
            return out;
        }

        /** Two thin walls that meet at an edge, or three at a corner. */
        boolean thinCorner(BlockPos p, Direction face, Direction to) {
            if (scene.at(p.relative(to)).kind() == Kind.OPAQUE || !scene.whole(p.relative(face.getOpposite())) || !scene.whole(p.relative(to.getOpposite()))) {
                return false;
            }
            if (!scene.whole(p.relative(face.getOpposite()).relative(to.getOpposite()))) {
                return true;
            }
            Direction along = Direction.get(Direction.AxisDirection.POSITIVE, other(face.getAxis(), to.getAxis()));
            for (Direction third : List.of(along, along.getOpposite())) {
                int walls = 0;
                for (BlockPos q : List.of(p, p.relative(face.getOpposite()), p.relative(to.getOpposite()))) {
                    walls += scene.whole(q.relative(third)) ? 1 : 0;
                }
                if (walls == 3 && !scene.whole(p.relative(face.getOpposite()).relative(to.getOpposite()).relative(third))) {
                    return true;
                }
            }
            return false;
        }

        boolean open(Sheet s, Direction to) {
            Piece own = scene.at(s.cell());
            if (!own.slanted()) {
                return scene.whole(s.cell().relative(to)) || !slantsAt(s.cell(), s.face(), to).isEmpty() || thinCorner(s.cell(), s.face(), to);
            }
            if (to.getAxis() == own.in().getClockWise().getAxis()) {
                Piece next = scene.at(s.cell().relative(to));
                return next.slanted() && next.in().getAxis() == own.in().getAxis() && flank(s.cell().relative(to), next, to.getOpposite()).equals(flank(s.cell(), own, to));
            }
            return !partners(s.cell(), to == Direction.UP || to == own.in()).isEmpty();
        }

        Set<BlockPos> partners(BlockPos cell, boolean head) {
            Set<BlockPos> out = new HashSet<>();
            Piece own = scene.at(cell);
            Line line = end(cell, own, head);
            for (BlockPos q : around(cell)) {
                Piece there = scene.at(q);
                if (there.slanted() && (end(q, there, true).equals(line) || end(q, there, false).equals(line))) {
                    out.add(q);
                }
                if (there.kind() == Kind.WHOLE && onEdge(q, line)) {
                    for (Direction side : Direction.values()) {
                        if (out(q, side, cell, own, head) && scene.at(q.relative(side)).kind() != Kind.OPAQUE) {
                            out.add(q);
                        }
                    }
                }
            }
            return out;
        }

        /** Whether the glass goes on all round the end point that two sides of a sheet share. */
        boolean corner(Sheet s, Direction one, Direction two) {
            return open(s, one) && open(s, two) && beyond(s, one, two) && beyond(s, two, one);
        }

        private boolean beyond(Sheet s, Direction one, Direction two) {
            Piece own = scene.at(s.cell());
            if (own.slanted()) {
                if (one.getAxis() == own.in().getClockWise().getAxis()) {
                    return open(new Sheet(s.cell().relative(one), s.face()), two);
                }
                return partners(s.cell(), one == Direction.UP || one == own.in()).stream().allMatch(q -> scene.at(q).slanted() ? open(new Sheet(q, s.face()), two) : scene.whole(q.relative(two)));
            }
            BlockPos next = s.cell().relative(one), stands = next.relative(s.face());
            if (scene.whole(next)) {
                return scene.whole(stands) ? open(new Sheet(stands, one.getOpposite()), two) : open(new Sheet(next, s.face()), two);
            }
            Set<BlockPos> slants = slantsAt(s.cell(), s.face(), one);
            return slants.isEmpty() ? open(new Sheet(s.cell(), one), two) : slants.stream().allMatch(slant -> open(new Sheet(slant, s.face()), two));
        }
    }

    /** Whether a block out of sight decides a corner: with something else in one of the places that were looked at, the window would end there. */
    private static boolean unknown(Scene scene, Sheet sheet, Direction one, Direction two) {
        Reference reference = new Reference(scene);
        scene.far.clear();
        reference.corner(sheet, one, two);
        for (BlockPos pos : List.copyOf(scene.far)) {
            Piece before = scene.blocks.get(pos);
            for (Piece other : ANYTHING) {
                scene.blocks.put(pos, other);
                boolean ends = !reference.corner(sheet, one, two);
                if (before == null) {
                    scene.blocks.remove(pos);
                } else {
                    scene.blocks.put(pos, before);
                }
                if (ends) {
                    return true;
                }
            }
        }
        return false;
    }

    // --- The search ---

    /** What a search saw: corners of the window that go on along a slant or over one, and those that are drawn because a block out of sight decides them. */
    private record Found(long groups, long sides, long corners, long slanted, long guarded) {
        Found plus(Found more) {
            return new Found(groups + more.groups, sides + more.sides, corners + more.corners, slanted + more.slanted, guarded + more.guarded);
        }
    }

    /** Random groups in a space of 3 by 3 by 2, laid any way, some of them in rows as windows are built: each drawn face, each side and each corner of it, asked of the rule and of the reference. */
    private static Found search(long seed, int groups, int least, int most, int share) {
        Random random = new Random(seed);
        List<Piece> slants = slants();
        List<BlockPos> space = BlockPos.betweenClosedStream(MIDDLE, MIDDLE.offset(2, 1, 2)).map(BlockPos::immutable).toList(), upright = BlockPos.betweenClosedStream(MIDDLE, MIDDLE.offset(2, 2, 1)).map(BlockPos::immutable).toList(),
            across = BlockPos.betweenClosedStream(MIDDLE, MIDDLE.offset(1, 2, 2)).map(BlockPos::immutable).toList();
        long sides = 0, corners = 0, slanted = 0, guarded = 0;
        for (int i = 0; i < groups; i++) {
            Scene scene = new Scene();
            List<BlockPos> cells = List.of(space, upright, across).get(random.nextInt(3));
            Direction in = Direction.from2DDataValue(random.nextInt(4));
            boolean oneWay = random.nextBoolean(), rows = oneWay && random.nextBoolean();   // half of the groups have slants along one axis only, so that they meet more often; half of those have rows of the same piece across it
            for (int k = least + random.nextInt(most - least + 1); k > 0; k--) {
                int pick = random.nextInt(100);
                Piece slant = slants.get(random.nextInt(slants.size()));
                while (oneWay && slant.in().getAxis() != in.getAxis()) {
                    slant = slants.get(random.nextInt(slants.size()));
                }
                Piece piece = pick < share ? Piece.WHOLE : pick < share + 4 ? Piece.OPAQUE : slant;
                BlockPos at = cells.get(random.nextInt(cells.size()));
                scene.blocks.put(at, piece);
                for (BlockPos beside : rows ? cells : List.<BlockPos>of()) {
                    if (beside.getY() == at.getY() && beside.get(in.getAxis()) == at.get(in.getAxis()) && random.nextInt(10) > 0) {
                        scene.blocks.put(beside, piece);
                    }
                }
            }
            Reference reference = new Reference(scene);
            for (Map.Entry<BlockPos, Piece> each : Map.copyOf(scene.blocks).entrySet()) {
                BlockPos pos = each.getKey();
                Piece own = each.getValue();
                if (own.kind() == Kind.OPAQUE) {
                    continue;
                }
                WindowJoins rule = new WindowJoins(scene::at, pos);
                for (Direction face : Direction.values()) {
                    if (own.slanted() && face.getAxis() != Reference.seen(own)) {   // the client asks about this one too
                        for (Direction to : Direction.values()) {
                            assertFalse(rule.runs(face, to) || Stream.of(Direction.values()).anyMatch(two -> rule.runs(face, to, two)), own + " has no side " + face + ", in " + scene.blocks);
                        }
                        continue;
                    }
                    if (!own.slanted()) {
                        assertEquals(!reference.drawn(pos, face), WindowJoins.hides(face, scene.at(pos.relative(face))), "whether side " + face + " of " + pos + " is hidden in " + scene.blocks);
                        if (!reference.drawn(pos, face)) {
                            continue;
                        }
                    }
                    Sheet sheet = new Sheet(pos, face);
                    for (Direction to : Direction.values()) {
                        if (to.getAxis() == face.getAxis()) {
                            continue;
                        }
                        scene.from = pos;
                        scene.far.clear();
                        boolean got = rule.runs(face, to);
                        assertTrue(scene.far.isEmpty(), "looked too far away, at " + scene.far);
                        assertEquals(reference.open(sheet, to), got, own + " at " + pos + ", face " + face + ", towards " + to + ", in " + scene.blocks);
                        sides++;
                        for (Direction two : Direction.values()) {
                            if (two.getAxis() == to.getAxis() || two.getAxis() == face.getAxis()) {
                                continue;
                            }
                            scene.far.clear();
                            boolean corner = rule.runs(face, to, two);
                            assertTrue(scene.far.isEmpty(), "looked too far away for a corner, at " + scene.far);
                            boolean wanted = reference.corner(sheet, to, two);
                            assertTrue(wanted || !corner, own + " at " + pos + ", face " + face + ", corner " + to + " " + two + ", in " + scene.blocks);
                            if (wanted && !corner) {   // only where a block two away decides it
                                assertTrue(unknown(scene, sheet, to, two), own + " at " + pos + ", face " + face + ", corner " + to + " " + two + " is drawn for nothing, in " + scene.blocks);
                                guarded++;
                            }
                            slanted += corner && (own.slanted() || !reference.slantsAt(pos, face, to).isEmpty() || !reference.slantsAt(pos, face, two).isEmpty()) ? 1 : 0;
                            corners++;
                        }
                    }
                }
            }
        }
        return new Found(groups, sides, corners, slanted, guarded);
    }

    /** The Fae Queen's windows: a stepped row of whole blocks one course high, and a steep roof of two courses, both between opaque blocks. */
    @Test
    void theFaeQueensWindowsEndOnlyAtTheirBorders() {
        Scene brow = new Scene();
        for (BlockPos at : List.of(MIDDLE.west(), MIDDLE, MIDDLE.north(), MIDDLE.north().east(), MIDDLE.north().east(2))) {   // seen from above: along, a step in, along again
            brow.blocks.put(at, Piece.WHOLE);
            brow.blocks.put(at.above(), Piece.OPAQUE);
            brow.blocks.put(at.below(), Piece.OPAQUE);
        }
        for (Direction[] side : new Direction[][] {{Direction.SOUTH, Direction.WEST}, {Direction.SOUTH, Direction.EAST}, {Direction.EAST, Direction.NORTH}, {Direction.EAST, Direction.SOUTH}}) {
            assertTrue(brow.runs(MIDDLE, side[0], side[1]), "the brow has a line on its " + side[0] + " side to the " + side[1]);
        }
        assertFalse(brow.runs(MIDDLE, Direction.SOUTH, Direction.UP) || brow.runs(MIDDLE, Direction.SOUTH, Direction.DOWN), "the brow has no edge at the hull");
        for (Direction in : Direction.Plane.HORIZONTAL) {
            Scene roof = new Scene();
            Direction along = in.getClockWise();
            for (int i = -1; i <= 5; i++) {
                for (int n = 0; n < 4; n++) {
                    roof.blocks.put(MIDDLE.relative(along, i).relative(in, n / 2).above(n), i >= 0 && i < 5 ? steep(in, n % 2 == 1) : Piece.OPAQUE);
                }
            }
            for (int i = 0; i < 5; i++) {
                for (int n = 0; n < 4; n++) {
                    BlockPos at = MIDDLE.relative(along, i).relative(in, n / 2).above(n);
                    for (Direction face : List.of(in, in.getOpposite())) {
                        String where = "a pane of the steep roof at " + i + ", " + n + ", facing " + in;
                        assertEquals(List.of(n < 3, n > 0, i < 4, i > 0), Stream.of(Direction.UP, Direction.DOWN, along, along.getOpposite()).map(to -> roof.runs(at, face, to)).toList(), where);
                        assertEquals(n < 3 && i < 4, new WindowJoins(roof::at, at).runs(face, Direction.UP, along), where);
                    }
                }
            }
        }
    }

    /** On one line meet a wall, the block beside it and the slants below, so that a corner has several neighbours at once: whichever way it stands, the answer is the same. */
    @Test
    void whereMoreThanTwoMeetTheirOrderDoesNotMatter() {
        Set<List<Boolean>> answers = new HashSet<>();
        for (Direction out : Direction.Plane.HORIZONTAL) {
            Direction in = out.getOpposite(), along = out.getClockWise();
            Scene scene = new Scene();
            for (int i = 0; i < 3; i++) {
                scene.blocks.put(MIDDLE.relative(along, i), steep(out, false));
                scene.blocks.put(MIDDLE.relative(along, i).below(), steep(in, true));
                scene.blocks.put(MIDDLE.relative(along, i).relative(in), i == 0 ? shallow(in, false) : Piece.WHOLE);
            }
            BlockPos at = MIDDLE.relative(along);
            WindowJoins rule = new WindowJoins(scene::at, at);
            answers.add(List.of(rule.runs(in, Direction.DOWN), rule.runs(in, along.getOpposite()), rule.runs(in, Direction.DOWN, along.getOpposite()), rule.runs(in, Direction.DOWN, along)));
        }
        assertEquals(Set.of(List.of(true, true, false, true)), answers);
    }

    /** The rule against the reference. `-PwindowGroups` and `-PwindowThreads` search longer. */
    @Test
    void theRuleSaysWhatTheGeometrySays() {
        int groups = Integer.getInteger("neutron.window.groups", 1000), threads = Integer.getInteger("neutron.window.threads", 1);
        for (int[] kind : new int[][] {{2, 5, 40}, {3, 6, 75}, {8, 18, 85}}) {   // few pieces of all kinds, few and mostly whole, full of whole blocks
            Found all = IntStream.range(0, threads).parallel().mapToObj(n -> search(31 * n + kind[1], groups / threads, kind[0], kind[1], kind[2])).reduce(new Found(0, 0, 0, 0, 0), Found::plus);
            System.out.println("window groups of " + kind[0] + " to " + kind[1] + " pieces, " + kind[2] + " % whole: " + all);
            assertTrue(all.slanted() > 100, "too few corners at slants: " + all);
            assertTrue(all.guarded() * 20 < all.corners(), "too many corners drawn for want of sight: " + all);
        }
    }
}
