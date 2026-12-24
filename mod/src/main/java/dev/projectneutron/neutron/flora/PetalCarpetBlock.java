package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Fallen petals, flat on whatever carries a carpet: a few, many or a closed carpet. More of them in the same place make it denser. */
public class PetalCarpetBlock extends Block {
    private static final MapCodec<PetalCarpetBlock> CODEC = simpleCodec(PetalCarpetBlock::new);
    private static final int MOST = 3;
    public static final IntegerProperty DENSE = IntegerProperty.create("dense", 1, MOST);
    private static final VoxelShape SHAPE = box(0, 0, 0, 16, 1, 16);

    PetalCarpetBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(DENSE, 1));
    }

    @Override
    protected MapCodec<PetalCarpetBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(DENSE);
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        return !context.isSecondaryUseActive() && context.getItemInHand().is(asItem()) ? state.getValue(DENSE) < MOST : super.canBeReplaced(state, context);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState here = SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos);
        return here.is(this) ? here.setValue(DENSE, Math.min(MOST, here.getValue(DENSE) + 1)) : defaultBlockState();
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return !SubLevelAdapter.getNeighborState(level, pos, pos.below()).isAir();
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction way, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return way == Direction.DOWN && !state.canSurvive(level, pos) ? Blocks.AIR.defaultBlockState() : state;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }
}
