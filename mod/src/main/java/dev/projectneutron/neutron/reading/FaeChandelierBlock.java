package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** A slender gold ring with crystal drops under a ceiling. Two beside each other hang as one large chandelier of two rings, its middle between them. Nobody bumps into it. */
public final class FaeChandelierBlock extends RowBlock {
    private static final VoxelShape SHAPE = box(1, 0, 1, 15, 16, 15);

    FaeChandelierBlock(Properties properties) {
        super(properties.noCollission());
    }

    @Override
    protected MapCodec<FaeChandelierBlock> codec() {
        return simpleCodec(FaeChandelierBlock::new);
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        return state.canSurvive(context.getLevel(), context.getClickedPos()) ? Ends.paired(state, context.getLevel(), context.getClickedPos(), true, true) : null;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos ceiling = pos.above();
        return SubLevelAdapter.getNeighborState(level, pos, ceiling).isFaceSturdy(level, ceiling, Direction.DOWN, SupportType.CENTER);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return direction == Direction.UP && !state.canSurvive(level, pos) ? Blocks.AIR.defaultBlockState() : Ends.kept(state, direction, neighbor);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }
}
