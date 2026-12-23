package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.SlopeBlock;
import dev.projectneutron.neutron.block.WindowGlass;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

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

    /** Blocks, panes and both in one wall: no edge between any two, one all round, and one round a hole; corners count only between sides that go on. */
    @GameTest(template = "empty", batch = "window_flat")
    public static void aFlatWindowHasOneEdge(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos low = helper.absolutePos(new BlockPos(1, 30, 2));
        for (String of : List.of("blocks", "panes", "both")) {
            Map<BlockPos, BlockState> window = new LinkedHashMap<>(), scene = new LinkedHashMap<>();
            for (int x = -1; x <= 7; x++) {
                for (int y = -1; y <= 5; y++) {
                    boolean glass = x >= 0 && x < 7 && y >= 0 && y < 5 && !(x == 3 && y == 2);
                    BlockPos at = low.offset(x, y, 0);
                    scene.put(at, glass ? of.equals("blocks") || of.equals("both") && (x + y) % 2 == 0 ? GLASS : pane(Direction.EAST, Direction.WEST) : Blocks.STONE.defaultBlockState());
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
            side(helper, head, in.getOpposite(), Direction.DOWN, true, "from a standing pane down the slant");
            side(helper, low, Direction.UP, in.getOpposite(), true, "down into a pane before its foot");
            clear(level, scene);
            clear(level, Map.of(head, GLASS, foot, GLASS));
        }
        helper.succeed();
    }

    private static boolean holds(VoxelShape shape, Vec3 at) {
        return shape.toAabbs().stream().anyMatch(box -> box.contains(at));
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
        helper.assertTrue(joined.getBlock() instanceof IronBarsBlock && GLASS.skipRendering(joined, Direction.EAST) && !joined.skipRendering(GLASS, Direction.WEST) && GLASS.skipRendering(GLASS, Direction.UP), "one window");
        helper.assertTrue(!GLASS.skipRendering(apart, Direction.EAST) && !GLASS.skipRendering(Blocks.GLASS.defaultBlockState(), Direction.EAST) && !GLASS.skipRendering(BuildingBlocks.CLEARGLASS.get().defaultBlockState(), Direction.EAST), "not one window");
        for (BlockState state : List.of(GLASS, joined, slope("steep", Direction.NORTH, DoubleBlockHalf.LOWER), slope("shallow", Direction.NORTH, DoubleBlockHalf.UPPER), BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "faeglass_diagonal")).defaultBlockState())) {
            helper.assertTrue(state.propagatesSkylightDown(level, at) && state.getLightBlock(level, at) == 0 && !state.canOcclude() && state.getShadeBrightness(level, at) == 1, state + " takes light away");
        }
        helper.succeed();
    }
}
