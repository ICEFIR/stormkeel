package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.simibubi.create.foundation.block.connected.CTModel;
import com.simibubi.create.foundation.block.connected.ConnectedTextureBehaviour.CTContext;
import com.simibubi.create.foundation.block.connected.ConnectedTextureBehaviour.ContextRequirement;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.WindowGlass;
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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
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
            .flatMap(name -> BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, name)).getStateDefinition().getPossibleStates().stream()).toList();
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
}
