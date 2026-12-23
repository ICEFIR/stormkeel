package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Arrays;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Something flat on a wall, for show: marks in chalk, or a board with tools. Anything that cannot be replaced holds it, also stairs, glass
 * or a fence. Once that is gone it falls off, as in vanilla.
 */
public class WallSignBlock extends OrnamentBlock {
    /** The way it looks, away from its wall. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    /** So many ticks its wall may be away, while something moves both or fills a space anew. */
    private static final int PATIENCE = 2;

    private final double depth;

    WallSignBlock(double depth, Properties properties) {
        super(properties);
        this.depth = depth;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends WallSignBlock> codec() {
        return simpleCodec(p -> new WallSignBlock(depth, p));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING);
    }

    private static boolean hangs(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos behind = pos.relative(state.getValue(FACING).getOpposite());
        BlockState wall = SubLevelAdapter.getNeighborState(level, pos, behind);
        return !wall.isAir() && !wall.canBeReplaced();
    }

    /** On the wall that is clicked, else on the one the player looks at most; nowhere without a wall. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = defaultBlockState().setValue(WATERLOGGED, inWater(context.getLevel(), context.getClickedPos()));
        return Stream.concat(Stream.of(context.getClickedFace().getOpposite()), Arrays.stream(context.getNearestLookingDirections()))
            .filter(way -> way.getAxis().isHorizontal()).map(way -> state.setValue(FACING, way.getOpposite()))
            .filter(hung -> hangs(hung, context.getLevel(), context.getClickedPos())).findFirst().orElse(null);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return hangs(state, level, pos);
    }

    /** It looks again a little later: a wall that is only being moved or replaced is back by then. */
    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (direction == state.getValue(FACING).getOpposite() && !hangs(state, level, pos)) {
            level.scheduleTick(pos, this, PATIENCE);
            level.getChunk(pos).setUnsaved(true);   // where its wall lies in the next chunk nothing here has changed yet, and the look would be lost with the game saved now
        }
        return super.updateShape(state, direction, neighbor, level, pos, neighborPos);
    }

    /** A contraption sets it down without asking, and may have left its wall behind. */
    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moved) {
        if (moved && !level.isClientSide) {
            level.scheduleTick(pos, this, PATIENCE);
        }
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (level.isLoaded(pos.relative(state.getValue(FACING).getOpposite())) && !hangs(state, level, pos)) {
            level.destroyBlock(pos, true);
        }
    }

    @Override
    boolean belongsTo(Level level, BlockPos pos, BlockState state, Direction way) {
        return way == state.getValue(FACING).getOpposite();
    }

    @Override
    BlockState turned(BlockState state, UnaryOperator<Direction> turn) {
        return state.setValue(FACING, turn.apply(state.getValue(FACING)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FACING)) {
            case NORTH -> box(0, 0, 16 - depth, 16, 16, 16);
            case SOUTH -> box(0, 0, 0, 16, 16, depth);
            case WEST -> box(16 - depth, 0, 0, 16, 16, 16);
            case EAST -> box(0, 0, 0, depth, 16, 16);
            case UP -> box(0, 0, 0, 16, depth, 16);
            case DOWN -> box(0, 16 - depth, 0, 16, 16, 16);
        };
    }
}
