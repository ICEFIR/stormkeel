package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.simibubi.create.foundation.block.connected.CTModel;
import com.simibubi.create.foundation.block.connected.ConnectedTextureBehaviour.CTContext;
import com.simibubi.create.foundation.block.connected.ConnectedTextureBehaviour.ContextRequirement;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.LanternGlassBlock;
import dev.projectneutron.neutron.block.WindowGlass;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class JoinedBlocksTest {
    private static final ContextRequirement ALL = ContextRequirement.builder().all().build();

    @BeforeAll
    static void start() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** A few blocks in empty space. */
    private static final class Space implements BlockAndTintGetter {
        final Set<BlockPos> glass = new HashSet<>();
        final Map<BlockPos, BlockState> others = new HashMap<>();

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return others.containsKey(pos) ? others.get(pos) : (glass.contains(pos) ? Blocks.GLASS : Blocks.AIR).defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public float getShade(Direction side, boolean shade) {
            return 1;
        }

        @Override
        public LevelLightEngine getLightEngine() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver colors) {
            return -1;
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinBuildHeight() {
            return -64;
        }
    }

    private static int tile(JoinedBlocks.Joined look, Space space, BlockPos pos, Direction face) {
        CTContext near = look.buildContext(space, pos, space.getBlockState(pos), face, ALL);
        return (near.up ? 1 : 0) | (near.right ? 2 : 0) | (near.down ? 4 : 0) | (near.left ? 8 : 0) | (near.topRight ? 16 : 0) | (near.bottomRight ? 32 : 0) | (near.bottomLeft ? 64 : 0) | (near.topLeft ? 128 : 0);
    }

    private static Map<BlockPos, Integer> drawn(JoinedBlocks.Joined look, Space space, Direction face) {
        Map<BlockPos, Integer> out = new HashMap<>();
        space.glass.forEach(pos -> out.put(pos, tile(look, space, pos, face)));
        return out;
    }

    /** How far from a changed block a wall looks different when it is drawn from scratch; 0 if nothing ever does. */
    private static int reach(JoinedBlocks.Joined look, Direction face) {
        Direction.Axis flat = face.getAxis();
        Space space = new Space();
        BlockPos.betweenClosed(-9, 55, -9, 9, 73, 9).forEach(p -> {
            if (p.get(flat) == (flat == Direction.Axis.Y ? 64 : 0)) {
                space.glass.add(p.immutable());
            }
        });
        Map<BlockPos, Integer> before = drawn(look, space, face);
        assertTrue(look.getClass() == JoinedBlocks.Joined.class || before.values().stream().anyMatch(t -> t == 16), "no glint on this wall");
        int far = 0;
        for (BlockPos gone : before.keySet()) {
            space.glass.remove(gone);
            for (BlockPos at : BlockPos.betweenClosed(gone.offset(-4, -4, -4), gone.offset(4, 4, 4))) {
                if (space.glass.contains(at) && tile(look, space, at, face) != before.get(at)) {
                    far = Math.max(far, Math.max(Math.abs(at.getX() - gone.getX()), Math.max(Math.abs(at.getY() - gone.getY()), Math.abs(at.getZ() - gone.getZ()))));
                }
            }
            space.glass.add(gone);
        }
        return far;
    }

    /** Halves run on into halves that lie alike, whole plates and two halves in one space into each other, and nothing else. Water changes nothing. */
    @Test
    void halfPlatesRunOnOnlyIntoTheirLike() {
        BlockState block = Blocks.SMOOTH_STONE.defaultBlockState(), bottom = Blocks.SMOOTH_STONE_SLAB.defaultBlockState(), top = bottom.setValue(SlabBlock.TYPE, SlabType.TOP), two = bottom.setValue(SlabBlock.TYPE, SlabType.DOUBLE);
        BlockState wet = bottom.setValue(SlabBlock.WATERLOGGED, true), stranger = Blocks.STONE_SLAB.defaultBlockState(), other = Blocks.STONE.defaultBlockState();
        JoinedBlocks.Plate look = new JoinedBlocks.Plate(List.of(() -> Blocks.SMOOTH_STONE, () -> Blocks.SMOOTH_STONE_SLAB));
        List<List<BlockState>> alike = List.of(List.of(block, two), List.of(bottom, wet), List.of(top));
        for (List<BlockState> group : alike) {
            for (BlockState here : group) {
                for (BlockState there : List.of(block, two, bottom, wet, top, stranger, other, Blocks.AIR.defaultBlockState())) {
                    Space space = new Space();
                    space.others.put(BlockPos.ZERO, here);
                    space.others.put(BlockPos.ZERO.east(), there);
                    space.others.put(BlockPos.ZERO.east().above(), here);   // over a half there is room before its upper side
                    boolean joined = tile(look, space, BlockPos.ZERO, Direction.UP) != 0, covered = group.contains(block);
                    assertEquals(group.contains(there) && !covered, joined, here + " beside " + there + " under another");
                    space.others.remove(BlockPos.ZERO.east().above());
                    assertEquals(group.contains(there), tile(look, space, BlockPos.ZERO, Direction.UP) != 0, here + " beside " + there);
                }
            }
        }
    }

    /**
     * After a change the game draws anew only what touches the changed block, also over the border of a chunk section. So nothing further
     * away may look different, or a piece of an old glint would stay there.
     */
    @Test
    void aChangedBlockAltersOnlyTheOnesThatTouchIt() {
        for (Direction face : Direction.values()) {
            for (JoinedBlocks.Joined look : List.of(new JoinedBlocks.Joined(), new JoinedBlocks.Pane(), new JoinedBlocks.Glass())) {
                assertEquals(1, reach(look, face), look.getClass().getSimpleName() + " on the side " + face);
            }
        }
        JoinedBlocks.Joined tooFar = new JoinedBlocks.Glass() {   // one that would leave old pieces is found out
            @Override
            public CTContext buildContext(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face, ContextRequirement requirement) {
                CTContext near = super.buildContext(level, pos, state, face, requirement);
                near.up &= level.getBlockState(pos.above(2)) == state;
                return near;
            }
        };
        assertEquals(2, reach(tooFar, Direction.NORTH));
    }

    /** A streak on clear glass is whole in its block; the crystal's long glint still has all three of its pieces. */
    @Test
    void clearGlassHasOnlyWholeStreaks() {
        Space space = new Space();
        BlockPos.betweenClosed(-20, 40, 0, 20, 80, 0).forEach(p -> space.glass.add(p.immutable()));
        Set<Integer> glass = new HashSet<>(drawn(new JoinedBlocks.Glass(), space, Direction.NORTH).values()), crystal = new HashSet<>(drawn(new JoinedBlocks.Pane(), space, Direction.NORTH).values());
        assertTrue(glass.contains(16) && !glass.contains(32) && !glass.contains(64), "glass: " + glass);
        assertEquals(true, crystal.containsAll(Set.of(16, 32, 64)), "crystal: " + crystal);
    }

    /**
     * Random groups of fae glass in every shape and state, asked just as the client asks: Create's own model first, which asks about sides that a
     * slant does not have, then each of the six sides for its tile. `-PwindowGroups` and `-PwindowThreads` search longer.
     */
    @Test
    void everySideOfFaeGlassHasATile() {
        int groups = Integer.getInteger("neutron.window.groups", 1000), threads = Integer.getInteger("neutron.window.threads", 1);
        List<BlockState> pieces = Stream.of("faeglass", "faeglass_steep_slope", "faeglass_shallow_slope", "faeglass_diagonal")
            .flatMap(name -> BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, name)).getStateDefinition().getPossibleStates().stream()).toList();
        assertTrue(pieces.size() > 40 && pieces.stream().allMatch(state -> state.getBlock() instanceof WindowGlass), "fae glass: " + pieces);
        long[] sides = IntStream.range(0, threads).parallel().mapToObj(n -> tiles(new Random(n), 4 * groups / threads, pieces)).reduce(new long[256], (a, b) -> IntStream.range(0, 256).mapToLong(k -> a[k] + b[k]).toArray());
        System.out.println("window tiles: " + 4 * groups + " groups, " + LongStream.of(sides).sum() + " sides, " + LongStream.of(sides).filter(n -> n > 0).count() + " tiles seen");
    }

    /** How often each tile was shown. */
    private static long[] tiles(Random random, int groups, List<BlockState> pieces) {
        JoinedBlocks.Window look = new JoinedBlocks.Window();
        var model = new CTModel(null, look) {
            @Override
            public ModelData.Builder gatherModelData(ModelData.Builder data, BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData old) {
                return super.gatherModelData(data, level, pos, state, old);
            }
        };
        long[] seen = new long[256];
        for (int i = 0; i < groups; i++) {
            Space space = new Space();
            BlockPos corner = new BlockPos(random.nextInt(-40, 40), random.nextInt(-40, 40), random.nextInt(-40, 40));   // the glints go by the place
            int whole = random.nextInt(90);
            boolean rows = random.nextBoolean(), eastward = random.nextBoolean();
            for (int k = random.nextInt(2, 14); k > 0; k--) {
                BlockState state = random.nextInt(100) < 5 ? Blocks.STONE.defaultBlockState() : random.nextInt(100) < whole ? pieces.getFirst() : pieces.get(random.nextInt(pieces.size()));
                int x = random.nextInt(3), y = random.nextInt(3), z = random.nextInt(3);
                for (int n = 0; n < 3; n++) {   // one block, or a row of them as in a window
                    if (rows || n == 0) {
                        space.others.put(corner.offset(rows && eastward ? n : x, y, rows && !eastward ? n : z), state);
                    }
                }
            }
            space.others.forEach((pos, state) -> {
                if (!(state.getBlock() instanceof WindowGlass)) {
                    return;
                }
                try {
                    model.gatherModelData(ModelData.builder(), space, pos, state, ModelData.EMPTY);
                    for (Direction face : Direction.values()) {
                        seen[tile(look, space, pos, face)]++;
                    }
                } catch (RuntimeException e) {
                    throw new AssertionError(state + " at " + pos + " in " + space.others, e);
                }
            });
        }
        return seen;
    }

    private static boolean shows(Space space, BlockPos pos, Direction face, boolean fire) {
        LanternGlassBlock.Joins joins = new LanternGlassBlock.Joins(space::getBlockState, pos);
        return fire ? joins.burns(face) : joins.clear(face);
    }

    /** Whether a narrow side ends a burning wall behind its block and also a clear one before it. It can be only one, so it burns, and nobody sees both walls. */
    private static boolean torn(Space space, BlockPos pos, Direction face) {
        BlockState state = space.getBlockState(pos);
        if (!state.is(BuildingBlocks.LANTERN_GLASS) || state.getValue(LanternGlassBlock.FACING).getAxis() == face.getAxis()) {
            return false;
        }
        Direction out = state.getValue(LanternGlassBlock.FACING);
        BlockState behind = space.getBlockState(pos.relative(out.getOpposite())), before = space.getBlockState(pos.relative(out));
        return behind.is(BuildingBlocks.LANTERN_GLASS) && behind.getValue(LanternGlassBlock.FACING) == face && before.is(BuildingBlocks.LANTERN_GLASS) && before.getValue(LanternGlassBlock.FACING) == face.getOpposite();
    }

    private static int[] fire(Space space, JoinedBlocks.Joined look, BlockPos pos) {
        return Stream.of(Direction.values()).mapToInt(face -> tile(look, space, pos, face)).toArray();
    }

    /** A burning wall that turns outward, steps back and turns inward: one band with an edge only above and below, no iron between; and the clear side has none either. */
    @Test
    void lanternGlassBurnsRoundCorners() {
        JoinedBlocks.Joined look = new JoinedBlocks.Burning();
        BlockState south = BuildingBlocks.LANTERN_GLASS.get().defaultBlockState().setValue(LanternGlassBlock.FACING, Direction.SOUTH), east = south.setValue(LanternGlassBlock.FACING, Direction.EAST);
        BlockPos corner = new BlockPos(5, 70, 5);
        Space space = new Space();
        for (int i = 1; i <= 3; i++) {
            space.others.put(corner.west(i), south);
            space.others.put(corner.offset(i, 0, -2), south);   // the wall steps back by two, then goes on
        }
        space.others.put(corner, south);
        space.others.put(corner.north(), east);
        space.others.put(corner.north(2), east);
        int along = 2 | 8, fire = JoinedBlocks.Window.SPARE[Arrays.binarySearch(JoinedBlocks.Window.JOINS, along)], iron = JoinedBlocks.Window.SPARE[JoinedBlocks.Window.JOINS.length];
        assertEquals(along, tile(look, space, corner, Direction.SOUTH), "the end of the wall");
        assertEquals(fire, tile(look, space, corner, Direction.EAST), "round the outer corner");
        assertEquals(along, tile(look, space, corner.north(2), Direction.NORTH), "within, round the corner that stands into the room");
        assertEquals(along, tile(look, space, corner.north(2), Direction.WEST), "and before it");
        assertEquals(along, tile(look, space, corner.offset(1, 0, -2), Direction.NORTH), "and behind it");
        assertEquals(along, tile(look, space, corner.north(), Direction.EAST), "into the inner corner");
        assertEquals(along, tile(look, space, corner.offset(1, 0, -2), Direction.SOUTH), "out of the inner corner");
        assertEquals(iron, tile(look, space, corner.offset(3, 0, -2), Direction.EAST), "the free end of a wall");
        assertEquals(iron, tile(look, space, corner, Direction.UP), "the upper side");
        assertEquals(along, tile(look, space, corner.west(), Direction.NORTH), "the clear side in the corner");
        assertEquals(along, tile(look, space, corner.north(), Direction.WEST), "the clear side of the other wall");
        assertTrue(south.skipRendering(east, Direction.NORTH) && !south.skipRendering(Blocks.STONE.defaultBlockState(), Direction.NORTH), "a pane is drawn inside the corner");
    }

    /** Random groups of lantern glass and hearth windows: whatever goes on over an edge also comes back over it, every side has a tile, and a change is seen only by the blocks that touch it. */
    @Test
    void theFireOfLanternGlassAgreesOnBothSides() {
        Random random = new Random(5);
        JoinedBlocks.Joined look = new JoinedBlocks.Burning();
        BlockState lantern = BuildingBlocks.LANTERN_GLASS.get().defaultBlockState();
        List<BlockState> pieces = Stream.concat(Direction.Plane.HORIZONTAL.stream().map(way -> lantern.setValue(LanternGlassBlock.FACING, way)), Stream.of(BuildingBlocks.HEARTH_WINDOW.get().defaultBlockState(), Blocks.STONE.defaultBlockState())).toList();
        BlockPos corner = new BlockPos(0, 64, 0);
        int turned = 0, torn = 0;
        int groups = 4 * Integer.getInteger("neutron.window.groups", 1000);
        for (int i = 0; i < groups; i++) {
            Space space = new Space();
            for (int k = random.nextInt(2, 12); k > 0; k--) {
                space.others.put(corner.offset(random.nextInt(3), random.nextInt(2), random.nextInt(3)), pieces.get(random.nextInt(pieces.size())));
            }
            Map<BlockPos, int[]> before = new HashMap<>();
            for (BlockPos pos : space.others.keySet()) {
                if (space.others.get(pos).is(Blocks.STONE)) {
                    continue;
                }
                before.put(pos, fire(space, look, pos));
                LanternGlassBlock.Joins joins = new LanternGlassBlock.Joins(at -> space.getBlockState(at), pos);
                for (Direction face : Direction.values()) {
                    for (Direction to : Direction.values()) {
                        if (to.getAxis() == face.getAxis() || !joins.burns(face) && !joins.clear(face) || !joins.runs(face, to)) {
                            continue;
                        }
                        BlockPos beside = pos.relative(to), front = beside.relative(face);
                        boolean fire = joins.burns(face), flat = shows(space, beside, face, fire) && new LanternGlassBlock.Joins(space::getBlockState, beside).runs(face, to.getOpposite());
                        boolean out = shows(space, pos, to, fire) && joins.runs(to, face), in = shows(space, front, to.getOpposite(), fire) && new LanternGlassBlock.Joins(space::getBlockState, front).runs(to.getOpposite(), face.getOpposite());
                        if (!flat && !out && !in && !fire && (torn(space, beside, face) || torn(space, front, to.getOpposite()))) {
                            torn++;
                            continue;
                        }
                        assertTrue(flat || out || in, "the " + (fire ? "fire" : "pane") + " of " + pos + " goes on from " + face + " to " + to + " and does not come back, in " + space.others);
                        turned += flat ? 0 : 1;
                    }
                }
            }
            BlockPos gone = List.copyOf(space.others.keySet()).get(random.nextInt(space.others.size()));
            space.others.remove(gone);
            before.forEach((pos, tiles) -> {
                if (!pos.equals(gone) && Math.max(Math.abs(pos.getX() - gone.getX()), Math.abs(pos.getZ() - gone.getZ())) > 1) {
                    assertArrayEquals(tiles, fire(space, look, pos), pos + " looks different without " + gone);
                }
            });
        }
        System.out.println("lantern joins: " + groups + " groups, " + turned + " corners, " + torn + " torn");
        assertTrue(turned > 100 && torn * 50 < turned, turned + " corners, " + torn + " torn");
    }

    /** The one place where a clear wall may lack a line of its edge, found by chance in many groups; and the same without the wall that burns there, where nothing is torn. */
    @Test
    void onlyAWallThatWouldBurnAndBeClearAtOnceIsTorn() {
        BlockState lantern = BuildingBlocks.LANTERN_GLASS.get().defaultBlockState();
        BlockPos a = new BlockPos(5, 70, 5), b = a.south(), c = b.west(), d = c.west();
        Space space = new Space();
        space.others.put(a, lantern.setValue(LanternGlassBlock.FACING, Direction.EAST));
        space.others.put(b, lantern.setValue(LanternGlassBlock.FACING, Direction.SOUTH));
        space.others.put(c, lantern.setValue(LanternGlassBlock.FACING, Direction.EAST));
        assertTrue(new LanternGlassBlock.Joins(space::getBlockState, a).runs(Direction.WEST, Direction.SOUTH));
        assertTrue(shows(space, c, Direction.NORTH, false) && new LanternGlassBlock.Joins(space::getBlockState, c).runs(Direction.NORTH, Direction.EAST) && !torn(space, c, Direction.NORTH), "the clear side goes round the corner and back");
        space.others.put(d, lantern.setValue(LanternGlassBlock.FACING, Direction.NORTH));
        assertTrue(shows(space, c, Direction.NORTH, true) && torn(space, c, Direction.NORTH), "now it burns there");
        assertTrue(!torn(space, b, Direction.WEST) && !torn(space, a, Direction.NORTH));
    }
}
