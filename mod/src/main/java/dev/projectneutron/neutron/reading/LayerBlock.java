package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** A layer as thin as a carpet, on a floor or under a ceiling whose own blocks must stay. */
public final class LayerBlock extends Block {
    public static final EnumProperty<Half> HALF = BlockStateProperties.HALF;
    private static final VoxelShape LOW = box(0, 0, 0, 16, 1, 16), HIGH = box(0, 15, 0, 16, 16, 16);

    LayerBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(HALF, Half.BOTTOM));
    }

    @Override
    protected MapCodec<LayerBlock> codec() {
        return simpleCodec(LayerBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HALF);
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState low = defaultBlockState(), high = low.setValue(HALF, Half.TOP);
        return (context.getClickedFace() == Direction.DOWN ? Stream.of(high, low) : Stream.of(low, high)).filter(state -> state.canSurvive(context.getLevel(), context.getClickedPos())).findFirst().orElse(null);
    }

    private static Direction held(BlockState state) {
        return state.getValue(HALF) == Half.TOP ? Direction.UP : Direction.DOWN;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        Direction way = held(state);
        BlockPos holder = pos.relative(way);
        return SubLevelAdapter.getNeighborState(level, pos, holder).isFaceSturdy(level, holder, way.getOpposite(), SupportType.CENTER);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return direction != held(state) || state.canSurvive(level, pos) ? state : Blocks.AIR.defaultBlockState();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(HALF) == Half.TOP ? HIGH : LOW;
    }
}
