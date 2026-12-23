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

/** A garland on the side of anything that stands there: a wall, a lintel, a fence. On a thin railing it reaches back to it. One beside the other they hang as one. */
public class GarlandBlock extends HorizontalDirectionalBlock {
    public static final BooleanProperty CLOSE = BooleanProperty.create("close");
    /** How far the close one reaches into the space of its holder; `garland` in `scripts/fae_flora.py` draws it. */
    private static final double REACH = 4.9 / 16;

    /** How high its lowest flower hangs. */
    private final double low;

    GarlandBlock(Properties properties, double low) {
        super(properties);
        this.low = low;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(CLOSE, false));
    }

    @Override
    protected MapCodec<GarlandBlock> codec() {
        return simpleCodec(p -> new GarlandBlock(p, low));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, CLOSE);
    }

    /** Close only where the holder leaves room for it, as a fence does; a slab, a chest or the post of a wall would swallow the flowers. */
    private static BlockState hung(BlockState state, LevelReader level, BlockPos pos) {
        Direction out = state.getValue(FACING);
        BlockPos behind = pos.relative(out.getOpposite());
        VoxelShape holder = SubLevelAdapter.getNeighborState(level, pos, behind).getShape(level, behind);
        double free = out.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 - holder.max(out.getAxis()) : holder.min(out.getAxis());
        return state.setValue(CLOSE, free >= REACH);
    }

    /** On the side that is clicked, else on the one the player looks at most. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        return Stream.concat(Stream.of(context.getClickedFace().getOpposite()), Arrays.stream(context.getNearestLookingDirections())).filter(way -> way.getAxis().isHorizontal())
            .map(way -> defaultBlockState().setValue(FACING, way.getOpposite())).filter(state -> state.canSurvive(context.getLevel(), pos)).findFirst()
            .map(state -> hung(state, context.getLevel(), pos)).orElse(null);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockState behind = SubLevelAdapter.getNeighborState(level, pos, pos.relative(state.getValue(FACING).getOpposite()));
        return !behind.isAir() && !behind.canBeReplaced() && !(behind.getBlock() instanceof GarlandBlock);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (direction != state.getValue(FACING).getOpposite()) {
            return state;
        }
        return state.canSurvive(level, pos) ? hung(state, level, pos) : Blocks.AIR.defaultBlockState();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FACING)) {
            case SOUTH -> box(0, low, 0, 16, 16, 2);
            case WEST -> box(14, low, 0, 16, 16, 16);
            case EAST -> box(0, low, 0, 2, 16, 16);
            default -> box(0, low, 14, 16, 16, 16);
        };
    }
}
