package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Arrays;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** Grows up a wall or a pillar, each piece on a solid side of its own; the topmost ends in a flower. */
public class ClimbingFlowerBlock extends HorizontalDirectionalBlock implements GrowsMore {
    private static final MapCodec<ClimbingFlowerBlock> CODEC = simpleCodec(ClimbingFlowerBlock::new);
    public static final BooleanProperty TOP = BooleanProperty.create("top");

    ClimbingFlowerBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(TOP, true));
    }

    @Override
    protected MapCodec<ClimbingFlowerBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, TOP);
    }

    /** Every colour goes with every other. */
    private static BlockState ended(BlockState state, BlockState above) {
        return state.setValue(TOP, !(above.getBlock() instanceof ClimbingFlowerBlock && above.getValue(FACING) == state.getValue(FACING)));
    }

    /** On the wall that is clicked, else on the one the player looks at most. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        return Stream.concat(Stream.of(context.getClickedFace().getOpposite()), Arrays.stream(context.getNearestLookingDirections())).filter(way -> way.getAxis().isHorizontal())
            .map(way -> defaultBlockState().setValue(FACING, way.getOpposite())).filter(state -> state.canSurvive(context.getLevel(), pos)).findFirst()
            .map(state -> ended(state, SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.above()))).orElse(null);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        Direction out = state.getValue(FACING);
        BlockPos wall = pos.relative(out.getOpposite());
        return SubLevelAdapter.getNeighborState(level, pos, wall).isFaceSturdy(level, wall, out);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (direction == state.getValue(FACING).getOpposite() && !state.canSurvive(level, pos)) {
            return Blocks.AIR.defaultBlockState();
        }
        return direction == Direction.UP ? ended(state, neighbor) : state;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FACING)) {
            case SOUTH -> box(1, 0, 0, 15, 16, 3);
            case WEST -> box(13, 0, 1, 16, 16, 15);
            case EAST -> box(0, 0, 1, 3, 16, 15);
            default -> box(1, 0, 13, 15, 16, 16);
        };
    }
}
