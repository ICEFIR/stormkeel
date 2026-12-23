package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.SlopeBlock;
import dev.projectneutron.neutron.block.WindowGlass;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** One window out of many pieces has an edge only where it ends. */
@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WindowGlassGameTests {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final BlockState GLASS = BuildingBlocks.FAEGLASS.get().defaultBlockState();

    private WindowGlassGameTests() {}

    private static BlockState slope(String pitch, Direction facing, DoubleBlockHalf half) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "faeglass_" + pitch + "_slope")).defaultBlockState().setValue(SlopeBlock.FACING, facing).setValue(SlopeBlock.HALF, half);
    }

    private static BlockState pane(Direction... joined) {
        BlockState state = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "faeglass_pane")).defaultBlockState();
        for (Direction way : joined) {
            state = state.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(way), true);
        }
        return state;
    }

    private static void put(ServerLevel level, Map<BlockPos, BlockState> scene) {
        scene.forEach((at, state) -> level.setBlock(at, state, QUIET));
    }

    private static void clear(ServerLevel level, Map<BlockPos, BlockState> scene) {
        scene.keySet().forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), QUIET));
    }

    private static void side(GameTestHelper helper, BlockPos at, Direction face, Direction to, boolean runs, String what) {
        helper.assertTrue(WindowGlass.runs(helper.getLevel(), at, face, to) == runs, what + ": " + helper.getLevel().getBlockState(at) + " seen from the " + face + (runs ? " has an edge" : " has no edge") + " to the " + to);
    }

    /** A wall of blocks or of panes: no edge between any two, one all round, and one round a hole; corners count only between sides that go on. */
    @GameTest(template = "empty", batch = "window_flat")
    public static void aFlatWindowHasOneEdge(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos low = helper.absolutePos(new BlockPos(1, 30, 2));
        for (String of : List.of("blocks", "panes")) {
            Map<BlockPos, BlockState> window = new LinkedHashMap<>(), scene = new LinkedHashMap<>();
            for (int x = -1; x <= 7; x++) {
                for (int y = -1; y <= 5; y++) {
                    boolean glass = x >= 0 && x < 7 && y >= 0 && y < 5 && !(x == 3 && y == 2);
                    BlockPos at = low.offset(x, y, 0);
                    scene.put(at, glass ? of.equals("blocks") ? GLASS : pane(Direction.EAST, Direction.WEST) : Blocks.STONE.defaultBlockState());
                    if (glass) {
                        window.put(at, scene.get(at));
                    }
                }
            }
            put(level, scene);
            for (BlockPos at : window.keySet()) {
                for (Direction face : List.of(Direction.NORTH, Direction.SOUTH)) {
                    for (Direction to : List.of(Direction.UP, Direction.DOWN, Direction.EAST, Direction.WEST)) {
                        side(helper, at, face, to, window.containsKey(at.relative(to)), "a window of " + of);
                    }
                    for (Direction up : List.of(Direction.UP, Direction.DOWN)) {
                        for (Direction right : List.of(Direction.EAST, Direction.WEST)) {
                            boolean wanted = window.containsKey(at.relative(up)) && window.containsKey(at.relative(right)) && window.containsKey(at.relative(up).relative(right));
                            helper.assertTrue(WindowGlass.runs(level, at, face, up, right) == wanted, "a window of " + of + ": the corner " + up + " " + right + " of " + at.subtract(low) + ", wanted " + wanted);
                        }
                    }
                }
            }
            clear(level, scene);
        }
        helper.succeed();
    }

    /** A house with a roof has no edge on any side, also not where three walls meet; a solid lump of glass has one along each. And a pane hides nothing sideways, so that the client joins the inner sides of a corner too. */
    @GameTest(template = "empty", batch = "window_house")
    public static void aHouseHasNoEdgeWhereItsWallsMeet(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos low = helper.absolutePos(new BlockPos(1, 30, 1));
        for (boolean solid : new boolean[] {false, true}) {
            Map<BlockPos, BlockState> scene = new LinkedHashMap<>();
            for (BlockPos at : BlockPos.betweenClosed(BlockPos.ZERO, new BlockPos(4, 4, 4))) {
                if (solid || Stream.of(at.getX(), at.getY(), at.getZ()).anyMatch(c -> c == 0 || c == 4)) {
                    scene.put(low.offset(at), GLASS);
                }
            }
            put(level, scene);
            for (BlockPos at : scene.keySet()) {
                for (Direction face : Direction.values()) {
                    if (!scene.containsKey(at.relative(face)) && (solid || !at.relative(face).closerThan(low.offset(2, 2, 2), 1.8))) {   // from outside
                        for (Direction to : Direction.values()) {
                            if (to.getAxis() != face.getAxis()) {
                                side(helper, at, face, to, !solid || scene.containsKey(at.relative(to)), solid ? "a lump of glass" : "a house of glass");
                            }
                        }
                    }
                }
            }
            clear(level, scene);
        }
        BlockState corner = pane(Direction.EAST, Direction.SOUTH), wall = pane(Direction.NORTH, Direction.SOUTH);
        helper.assertTrue(!corner.skipRendering(wall, Direction.SOUTH) && corner.skipRendering(corner, Direction.UP), "a pane must hide its faces above and below another, and none sideways");
        helper.succeed();
    }

    /** Standing panes, leaning ones, a flatter roof and the ridge where both sides meet, as in the Fae Queen's hall, whichever way it lies: edges only at both ends of the bay and at its foot. */
    @GameTest(template = "empty", batch = "window_bay")
    public static void aBayRunsOverItsSlopesAndTheRidge(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = helper.absolutePos(new BlockPos(3, 30, 3));
        for (Direction in : Direction.Plane.HORIZONTAL) {
            Map<BlockPos, BlockState> scene = new LinkedHashMap<>();
            List<BlockPos> outside = new ArrayList<>();
            Direction along = in.getClockWise();
            for (Direction inward : List.of(in, in.getOpposite())) {   // the two sides of the hall, whose backs meet in the middle
                BlockPos ridge = inward == in ? middle : middle.relative(in);
                for (int i = 0; i < 4; i++) {
                    BlockPos foot = ridge.relative(along, i).relative(inward.getOpposite(), 5);
                    scene.put(foot, GLASS);
                    for (int n = 0; n < 2; n++) {
                        scene.put(foot.relative(inward, n).above(1 + 2 * n), slope("steep", inward, DoubleBlockHalf.LOWER));
                        scene.put(foot.relative(inward, n).above(2 + 2 * n), slope("steep", inward, DoubleBlockHalf.UPPER));
                        scene.put(foot.relative(inward, 2 + 2 * n).above(5 + n), slope("shallow", inward, DoubleBlockHalf.LOWER));
                        scene.put(foot.relative(inward, 3 + 2 * n).above(5 + n), slope("shallow", inward, DoubleBlockHalf.UPPER));
                    }
                    outside.add(foot);
                }
            }
            put(level, scene);
            scene.forEach((at, state) -> {
                boolean slanted = state.getBlock() instanceof WindowGlass.Slope;
                Direction inward = slanted ? state.getValue(SlopeBlock.FACING) : outside.indexOf(at) < 4 ? in : in.getOpposite();
                boolean flat = slanted && ((SlopeBlock) state.getBlock()).pitch() == SlopeBlock.Pitch.SHALLOW;
                for (Direction face : flat ? List.of(Direction.UP, Direction.DOWN) : List.of(inward, inward.getOpposite())) {
                    side(helper, at, face, flat ? inward : Direction.UP, true, "up a bay that leans " + in);
                    side(helper, at, face, flat ? inward.getOpposite() : Direction.DOWN, slanted, "down a bay that leans " + in);
                    for (Direction to : List.of(along, along.getOpposite())) {
                        side(helper, at, face, to, scene.containsKey(at.relative(to)), "along a bay that leans " + in);
                    }
                }
            });
            clear(level, scene);
        }
        helper.succeed();
    }

    /** Panes at 45 degrees, three wide, from a deck up to a bridge: one field with one edge; and nobody walks through it, but under it there is room. */
    @GameTest(template = "empty", batch = "window_diagonal")
    public static void aDiagonalFieldIsOneWindow(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos low = helper.absolutePos(new BlockPos(3, 30, 3));
        Block diagonal = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "faeglass_diagonal"));
        for (Direction in : Direction.Plane.HORIZONTAL) {
            Direction along = in.getClockWise();
            Map<BlockPos, BlockState> scene = new LinkedHashMap<>();
            for (int i = 0; i < 3; i++) {
                for (int n = 0; n < 5; n++) {
                    scene.put(low.relative(along, i).relative(in, n).above(n), diagonal.defaultBlockState().setValue(SlopeBlock.FACING, in));
                }
            }
            put(level, scene);
            scene.forEach((at, state) -> {
                for (Direction face : List.of(Direction.UP, Direction.DOWN)) {
                    side(helper, at, face, in, scene.containsKey(at.above().relative(in)), "up a field that leans " + in);
                    side(helper, at, face, in.getOpposite(), scene.containsKey(at.below().relative(in.getOpposite())), "down a field that leans " + in);
                    for (Direction to : List.of(along, along.getOpposite())) {
                        side(helper, at, face, to, scene.containsKey(at.relative(to)), "along a field that leans " + in);
                    }
                }
                VoxelShape shape = state.getCollisionShape(level, at);
                Vec3 out = Vec3.atLowerCornerOf(in.getOpposite().getNormal()).scale(0.4), centre = new Vec3(0.5, 0.5, 0.5);
                helper.assertTrue(holds(shape, centre.add(out).subtract(0, 0.4, 0)) && holds(shape, centre.subtract(out).add(0, 0.4, 0)) && !holds(shape, centre.add(out).add(0, 0.4, 0)) && !holds(shape, centre.subtract(out).subtract(0, 0.4, 0)), state + " must be solid along its slant only: " + shape);
            });
            BlockPos head = low.relative(in, 5).above(5), foot = low.relative(in.getOpposite()).below();
            put(level, Map.of(head, GLASS, foot, GLASS));
            side(helper, low.relative(in, 4).above(4), Direction.UP, in, true, "into a standing pane over it");
            side(helper, head, in.getOpposite(), Direction.DOWN, true, "from a standing block down the slant");
            side(helper, foot, in, Direction.UP, true, "from the block before its foot up the slant");
            side(helper, low, Direction.UP, in.getOpposite(), true, "down into a pane before its foot");
            clear(level, scene);
            clear(level, Map.of(head, GLASS, foot, GLASS));
        }
        helper.succeed();
    }

    private static boolean holds(VoxelShape shape, Vec3 at) {
        return shape.toAabbs().stream().anyMatch(box -> box.contains(at));
    }

    private static final BlockPos MIDDLE = new BlockPos(8, 8, 8);

    /** Blocks that stand nowhere, so that thousands of pairs can be asked; it also remembers how far away somebody looked. */
    private static final class Scene implements BlockGetter {
        private final Map<BlockPos, BlockState> blocks = new HashMap<>();
        private int far;

        @Override
        public BlockState getBlockState(BlockPos pos) {
            for (Direction.Axis axis : Direction.Axis.values()) {
                far = Math.max(far, Math.abs(pos.get(axis) - MIDDLE.get(axis)));
            }
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override
        public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return 256;
        }

        @Override
        public int getMinBuildHeight() {
            return 0;
        }
    }

    private static List<BlockState> shapes() {
        List<BlockState> out = new ArrayList<>(List.of(GLASS, pane(Direction.NORTH, Direction.SOUTH), pane(Direction.EAST, Direction.WEST)));
        for (Direction in : Direction.Plane.HORIZONTAL) {
            for (DoubleBlockHalf half : DoubleBlockHalf.values()) {
                out.add(slope("steep", in, half));
                out.add(slope("shallow", in, half));
            }
            out.add(BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "faeglass_diagonal")).defaultBlockState().setValue(SlopeBlock.FACING, in));
        }
        return out;
    }

    /** The faces of a piece that carry the picture, and for each the ways it can go on. */
    private static List<Direction[]> sides(BlockState state) {
        List<Direction[]> out = new ArrayList<>();
        for (Direction face : Direction.values()) {
            for (Direction to : Direction.values()) {
                boolean drawn = to.getAxis() != face.getAxis();
                if (state.getBlock() instanceof WindowGlass.Leaning) {
                    boolean steep = state.getBlock() instanceof SlopeBlock slope && slope.pitch() == SlopeBlock.Pitch.STEEP;
                    drawn &= steep ? face.getAxis() == state.getValue(SlopeBlock.FACING).getAxis() : face.getAxis().isVertical();
                } else if (state.getBlock() instanceof IronBarsBlock) {
                    drawn &= face.getAxis().isHorizontal() && !state.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(face));
                }
                if (drawn) {
                    out.add(new Direction[] {face, to});
                }
            }
        }
        return out;
    }

    /** The lines, each by its two ends in halves of a block, over which a piece goes on. Sides that are not drawn are left out, and so are their far edges. */
    private static Set<Set<List<Integer>>> goingOn(Scene scene, BlockPos pos, BlockState other, BlockPos by) {
        BlockState own = scene.blocks.get(pos);
        Predicate<Direction> open = side -> !BlockPos.ZERO.relative(side).equals(by) || !own.skipRendering(other, side);
        Set<Set<List<Integer>>> out = new HashSet<>();
        for (Direction[] side : sides(own)) {
            if (WindowGlass.runs(scene, pos, side[0], side[1]) && (own.getBlock() != GLASS.getBlock() || open.test(side[0]) && (open.test(side[1]) || other.getBlock() == own.getBlock()))) {
                out.add(line(own, pos, side[0], side[1]));
            }
        }
        if (own.getBlock() == GLASS.getBlock() && other.getBlock() instanceof WindowGlass.Leaning) {   // of a side that a slant closes, the edge on which it stands
            for (Direction[] side : sides(own)) {
                Set<List<Integer>> line = line(own, pos, side[0], side[1]);
                if (!open.test(side[1]) && WindowGlass.runs(scene, pos, side[0], side[1]) && Stream.of(true, false).anyMatch(up -> line.equals(end(other, pos.offset(by), up)))) {
                    out.add(line);
                }
            }
        }
        return out;
    }

    private static Set<List<Integer>> line(BlockState piece, BlockPos pos, Direction face, Direction to) {
        if (piece.getBlock() instanceof WindowGlass.Leaning) {
            Direction in = piece.getValue(SlopeBlock.FACING);
            if (to.getAxis() == in.getAxis() || to.getAxis().isVertical()) {
                return end(piece, pos, to == in || to == Direction.UP);
            }
            return Stream.of(true, false).map(up -> end(piece, pos, up).stream().filter(p -> p.get(to.getAxis().ordinal()) == 2 * pos.get(to.getAxis()) + (to.getAxisDirection().getStep() + 1)).findFirst().orElseThrow()).collect(Collectors.toSet());
        }
        Direction.Axis along = Stream.of(Direction.Axis.values()).filter(a -> a != face.getAxis() && a != to.getAxis()).findFirst().orElseThrow();
        Set<List<Integer>> out = new HashSet<>();
        for (int end : new int[] {0, 2}) {
            Integer[] at = new Integer[3];
            at[face.getAxis().ordinal()] = 2 * pos.get(face.getAxis()) + (piece.getBlock() instanceof IronBarsBlock ? 1 : face.getAxisDirection().getStep() + 1);
            at[to.getAxis().ordinal()] = 2 * pos.get(to.getAxis()) + to.getAxisDirection().getStep() + 1;
            at[along.ordinal()] = 2 * pos.get(along) + end;
            out.add(List.of(at));
        }
        return out;
    }

    /** Foot or head of a slant. */
    private static Set<List<Integer>> end(BlockState slant, BlockPos pos, boolean head) {
        Direction in = slant.getValue(SlopeBlock.FACING);
        int[] end = ((WindowGlass.Leaning) slant.getBlock()).ends(slant)[head ? 1 : 0];
        Set<List<Integer>> out = new HashSet<>();
        for (int side : new int[] {0, 2}) {
            Integer[] at = new Integer[3];
            at[in.getAxis().ordinal()] = 2 * pos.get(in.getAxis()) + (in.getAxisDirection() == Direction.AxisDirection.POSITIVE ? end[0] : 2 - end[0]);
            at[1] = 2 * pos.getY() + end[1];
            at[in.getClockWise().getAxis().ordinal()] = 2 * pos.get(in.getClockWise().getAxis()) + side;
            out.add(List.of(at));
        }
        return out;
    }

    /** A diagonal that stands with its foot on one edge of a whole block, and one that hangs with its head under one: only that edge goes on. */
    @GameTest(template = "empty", batch = "window_pairs")
    public static void aDiagonalOpensOneEdgeOfABlock(GameTestHelper helper) {
        for (BlockState diagonal : shapes().stream().filter(s -> s.getBlock() instanceof WindowGlass.Diagonal).toList()) {
            Direction in = diagonal.getValue(SlopeBlock.FACING);
            for (boolean foot : new boolean[] {true, false}) {
                Scene scene = new Scene();
                Direction way = foot ? in : in.getOpposite(), high = foot ? Direction.UP : Direction.DOWN;
                scene.blocks.put(MIDDLE, GLASS);
                scene.blocks.put(MIDDLE.relative(high).relative(way), diagonal);
                for (Direction[] side : sides(GLASS)) {
                    boolean wanted = Set.of(side).equals(Set.of(way, high));
                    helper.assertTrue(WindowGlass.runs(scene, MIDDLE, side[0], side[1]) == wanted, "a block at the " + (foot ? "foot" : "head") + " of a diagonal that leans " + in + " has " + (wanted ? "an" : "no") + " edge between " + side[0] + " and " + side[1]);
                }
            }
        }
        helper.succeed();
    }

    /** Every shape beside, above and across from every other one: each goes on over just the lines in space over which the other does. */
    @GameTest(template = "empty", batch = "window_pairs")
    public static void bothSidesAgreeWhereAWindowEnds(GameTestHelper helper) {
        int joined = 0, mixed = 0;
        for (BlockState one : shapes()) {
            for (BlockState two : shapes()) {
                for (BlockPos by : BlockPos.betweenClosed(-1, -1, -1, 1, 1, 1)) {
                    if (by.equals(BlockPos.ZERO)) {
                        continue;
                    }
                    BlockPos other = MIDDLE.offset(by);
                    Scene scene = new Scene();
                    scene.blocks.put(MIDDLE, one);
                    scene.blocks.put(other, two);
                    Set<Set<List<Integer>>> here = goingOn(scene, MIDDLE, two, by), there = goingOn(scene, other, one, BlockPos.ZERO.subtract(by));
                    helper.assertTrue(here.equals(there), one + " beside " + two + " at " + by.toShortString() + ": the one goes on over " + here + ", the other over " + there);
                    joined += here.isEmpty() ? 0 : 1;
                    mixed += !here.isEmpty() && one.getBlock() != two.getBlock() ? 1 : 0;
                    helper.assertTrue(here.isEmpty() || one.getBlock() instanceof IronBarsBlock == two.getBlock() instanceof IronBarsBlock, "a pane goes on into " + one + " or " + two);
                }
            }
        }
        helper.assertTrue(joined > 150 && mixed > 60, "only " + joined + " pairs go on into each other, " + mixed + " of them of two shapes");
        helper.succeed();
    }

    /** Where two steep slants meet over a ridge there is no edge, and none in a trough; a slant beside another shape ends. */
    @GameTest(template = "empty", batch = "window_pairs")
    public static void slantsMeetWhereTheirGlassMeets(GameTestHelper helper) {
        for (Direction in : Direction.Plane.HORIZONTAL) {
            Direction back = in.getOpposite(), along = in.getClockWise();
            for (DoubleBlockHalf half : DoubleBlockHalf.values()) {
                Scene ridge = new Scene();
                boolean upper = half == DoubleBlockHalf.UPPER;   // heads meet over the one, feet under the other
                BlockPos other = MIDDLE.relative(upper ? in : back);
                ridge.blocks.put(MIDDLE, slope("steep", in, half));
                ridge.blocks.put(other, slope("steep", back, half));
                for (Direction face : List.of(in, back)) {
                    helper.assertTrue(WindowGlass.runs(ridge, MIDDLE, face, upper ? Direction.UP : Direction.DOWN) && WindowGlass.runs(ridge, other, face, upper ? Direction.UP : Direction.DOWN), "a steep ridge or trough has an edge, " + in + ", " + half);
                }
            }
            Scene row = new Scene();
            row.blocks.put(MIDDLE, slope("shallow", in, DoubleBlockHalf.LOWER));
            row.blocks.put(MIDDLE.relative(along), shapes().stream().filter(s -> s.getBlock() instanceof WindowGlass.Diagonal && s.getValue(SlopeBlock.FACING) == in).findFirst().orElseThrow());
            helper.assertTrue(!WindowGlass.runs(row, MIDDLE, Direction.UP, along) && !WindowGlass.runs(row, MIDDLE.relative(along), Direction.UP, along.getOpposite()), "two slants of different pitch go on into each other");
        }
        helper.succeed();
    }

    /** The game draws anew only the blocks around a change, so what a block shows may hang on no block further away. */
    @GameTest(template = "empty", batch = "window_pairs")
    public static void aPieceLooksOnlyAtTheBlocksAroundIt(GameTestHelper helper) {
        RandomSource random = RandomSource.create(5);
        List<BlockState> shapes = shapes();
        for (int i = 0; i < 6000; i++) {
            Scene scene = new Scene();
            boolean whole = i % 2 == 0;
            for (BlockPos at : BlockPos.betweenClosed(MIDDLE.offset(-2, -2, -2), MIDDLE.offset(2, 2, 2))) {
                if (random.nextInt(4) != 0) {
                    scene.blocks.put(at.immutable(), whole ? GLASS : shapes.get(random.nextInt(shapes.size())));
                }
            }
            scene.blocks.putIfAbsent(MIDDLE, GLASS);
            for (Direction[] side : sides(scene.blocks.get(MIDDLE))) {
                WindowGlass.runs(scene, MIDDLE, side[0], side[1]);
                for (Direction two : Direction.values()) {
                    if (two.getAxis() != side[0].getAxis() && two.getAxis() != side[1].getAxis()) {
                        boolean corner = WindowGlass.runs(scene, MIDDLE, side[0], side[1], two);
                        helper.assertTrue(corner == WindowGlass.runs(scene, MIDDLE, side[0], two, side[1]), "a corner hangs on which side is asked first");
                    }
                }
            }
            helper.assertTrue(scene.far <= 1, scene.blocks.get(MIDDLE) + " looked " + scene.far + " blocks away");
        }
        helper.succeed();
    }

    /** The Fae Queen's windows: a stepped row of whole blocks, a steep roof of two courses, both between opaque blocks. */
    @GameTest(template = "empty", batch = "window_ship")
    public static void theFaeQueensWindowsEndOnlyAtTheirBorders(GameTestHelper helper) {
        Scene brow = new Scene();
        List<BlockPos> row = List.of(MIDDLE.west(), MIDDLE, MIDDLE.north(), MIDDLE.north().east(), MIDDLE.north().east(2));   // seen from above: along, a step in, along again
        for (BlockPos at : row) {
            brow.blocks.put(at, GLASS);
            brow.blocks.put(at.above(), Blocks.STONE.defaultBlockState());
            brow.blocks.put(at.below(), Blocks.STONE.defaultBlockState());
        }
        for (Direction[] side : List.of(new Direction[] {Direction.SOUTH, Direction.WEST}, new Direction[] {Direction.SOUTH, Direction.EAST}, new Direction[] {Direction.EAST, Direction.NORTH}, new Direction[] {Direction.EAST, Direction.SOUTH})) {
            helper.assertTrue(WindowGlass.runs(brow, MIDDLE, side[0], side[1]), "the brow has a line on its " + side[0] + " side to the " + side[1]);
        }
        helper.assertTrue(!WindowGlass.runs(brow, MIDDLE, Direction.SOUTH, Direction.UP) && !WindowGlass.runs(brow, MIDDLE, Direction.SOUTH, Direction.DOWN), "the brow has no edge at the hull");
        for (Direction in : Direction.Plane.HORIZONTAL) {
            Scene roof = new Scene();
            Direction along = in.getClockWise();
            for (int i = -1; i <= 5; i++) {
                for (int n = 0; n < 4; n++) {
                    BlockPos at = MIDDLE.relative(along, i).relative(in, n / 2).above(n);
                    BlockState piece = slope("steep", in, n % 2 == 0 ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER);
                    roof.blocks.put(at, i >= 0 && i < 5 ? piece : BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "white_ceramic_steep_slope")).withPropertiesOf(piece));
                }
            }
            for (int i = 0; i < 5; i++) {
                for (int n = 0; n < 4; n++) {
                    BlockPos at = MIDDLE.relative(along, i).relative(in, n / 2).above(n);
                    for (Direction face : List.of(in, in.getOpposite())) {
                        helper.assertTrue(WindowGlass.runs(roof, at, face, Direction.UP) == n < 3 && WindowGlass.runs(roof, at, face, Direction.DOWN) == n > 0
                            && WindowGlass.runs(roof, at, face, along) == i < 4 && WindowGlass.runs(roof, at, face, along.getOpposite()) == i > 0, "a pane of the steep roof has a wrong edge at " + i + ", " + n + ", " + in);
                        helper.assertTrue(WindowGlass.runs(roof, at, face, Direction.UP, along) == (n < 3 && i < 4), "a pane of the steep roof has a wrong corner at " + i + ", " + n + ", " + in);
                    }
                }
            }
        }
        helper.succeed();
    }

    /** Round a corner a thin window goes on; a lone block, the end of a wall and a thick lump of glass have their edges. */
    @GameTest(template = "empty", batch = "window_corners")
    public static void aWindowTurnsACorner(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(3, 30, 3));
        Map<BlockPos, BlockState> scene = new LinkedHashMap<>();
        for (int i = 0; i < 3; i++) {
            scene.put(at.north(i), GLASS);
            scene.put(at.west(i), GLASS);
        }
        put(level, scene);
        side(helper, at, Direction.SOUTH, Direction.EAST, true, "outside round a corner");
        side(helper, at, Direction.EAST, Direction.SOUTH, true, "outside round a corner");
        side(helper, at.north(), Direction.WEST, Direction.SOUTH, true, "inside round a corner");
        side(helper, at.west(2), Direction.SOUTH, Direction.WEST, false, "at the end of a wall");
        side(helper, at, Direction.SOUTH, Direction.UP, false, "along the top of a wall");
        clear(level, scene);
        for (int y = 0; y < 3; y++) {   // the same three high: still an edge above and below, and none between
            for (int i = 0; i < 3; i++) {
                scene.put(at.north(i).above(y), GLASS);
                scene.put(at.west(i).above(y), GLASS);
            }
        }
        put(level, scene);
        for (BlockPos of : List.of(at, at.north(), at.west())) {
            for (int y = 0; y < 3; y++) {
                for (Direction face : of.equals(at) ? List.of(Direction.SOUTH, Direction.EAST) : of.equals(at.north()) ? List.of(Direction.EAST, Direction.WEST) : List.of(Direction.SOUTH, Direction.NORTH)) {
                    side(helper, of.above(y), face, Direction.UP, y < 2, "up two walls that meet");
                    side(helper, of.above(y), face, Direction.DOWN, y > 0, "down two walls that meet");
                }
            }
        }
        for (int y = 0; y < 3; y++) {
            side(helper, at.above(y), Direction.SOUTH, Direction.EAST, true, "outside round a high corner");
            side(helper, at.above(y), Direction.EAST, Direction.SOUTH, true, "outside round a high corner");
        }
        clear(level, scene);
        put(level, Map.of(at, GLASS));
        for (Direction face : Direction.values()) {
            for (Direction to : Direction.values()) {
                if (to.getAxis() != face.getAxis()) {
                    side(helper, at, face, to, false, "a block alone");
                }
            }
        }
        Map<BlockPos, BlockState> lump = new LinkedHashMap<>();
        BlockPos.betweenClosed(at, at.offset(1, 1, 1)).forEach(p -> lump.put(p.immutable(), GLASS));
        put(level, lump);
        side(helper, at, Direction.NORTH, Direction.WEST, false, "a thick lump");
        side(helper, at, Direction.NORTH, Direction.EAST, true, "a thick lump");
        clear(level, lump);
        helper.succeed();
    }

    /** Between two pieces of one window nothing is drawn, towards anything else it is; and all of them let daylight through. */
    @GameTest(template = "empty", batch = "window_light")
    public static void glassHidesOnlyItsOwnSides(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(3, 30, 3));
        BlockState joined = pane(Direction.WEST), apart = pane();
        helper.assertTrue(joined.getBlock() instanceof IronBarsBlock && !GLASS.skipRendering(joined, Direction.EAST) && !joined.skipRendering(GLASS, Direction.UP) && GLASS.skipRendering(GLASS, Direction.UP), "a pane beside a whole block leaves its side open");
        BlockState low = slope("steep", Direction.NORTH, DoubleBlockHalf.LOWER), high = slope("steep", Direction.NORTH, DoubleBlockHalf.UPPER);
        helper.assertTrue(GLASS.skipRendering(low, Direction.UP) && GLASS.skipRendering(low, Direction.NORTH) && !GLASS.skipRendering(high, Direction.UP) && !GLASS.skipRendering(low, Direction.EAST) && !GLASS.skipRendering(low, Direction.SOUTH), "only the side from which a slant leads on lies within the window");
        helper.assertTrue(!GLASS.skipRendering(apart, Direction.EAST) && !GLASS.skipRendering(Blocks.GLASS.defaultBlockState(), Direction.EAST) && !GLASS.skipRendering(BuildingBlocks.CLEARGLASS.get().defaultBlockState(), Direction.EAST), "not one window");
        for (BlockState state : List.of(GLASS, joined, slope("steep", Direction.NORTH, DoubleBlockHalf.LOWER), slope("shallow", Direction.NORTH, DoubleBlockHalf.UPPER), BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "faeglass_diagonal")).defaultBlockState())) {
            helper.assertTrue(state.propagatesSkylightDown(level, at) && state.getLightBlock(level, at) == 0 && !state.canOcclude() && state.getShadeBrightness(level, at) == 1, state + " takes light away");
        }
        helper.succeed();
    }
}
