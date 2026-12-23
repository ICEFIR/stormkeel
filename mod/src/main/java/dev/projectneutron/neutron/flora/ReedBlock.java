package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.jetbrains.annotations.Nullable;

/** Reed two blocks high on earth, sand or our pearl stone, dry or with its foot in water one block deep, where it grows a little taller. */
class ReedBlock extends TallFaeFlowerBlock implements SimpleWaterloggedBlock {
    private static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    /** Tells the head that its foot stands in water. */
    public static final BooleanProperty WET = BooleanProperty.create("wet");

    ReedBlock(FaeFlora.Row row, Properties properties) {
        super(row, properties);
        registerDefaultState(defaultBlockState().setValue(WATERLOGGED, false).setValue(WET, false));
    }

    @Override
    public MapCodec<? extends ReedBlock> codec() {
        return simpleCodec(p -> new ReedBlock(row, p));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(WATERLOGGED, WET);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        BlockState state = super.getStateForPlacement(context);
        return state == null || !level.getFluidState(pos.above()).isEmpty() ? null : state.setValue(WATERLOGGED, level.getFluidState(pos).is(Fluids.WATER));
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity by, ItemStack stack) {
        super.setPlacedBy(level, pos, state, by, stack);
        BlockPos head = pos.above();
        level.setBlock(head, told(level.getBlockState(head), state), UPDATE_ALL);
    }

    private BlockState told(BlockState head, BlockState foot) {
        return head.is(this) && foot.is(this) ? head.setValue(WET, foot.getValue(WATERLOGGED)) : head;
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (state.getValue(WATERLOGGED)) {
            level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        BlockState now = super.updateShape(state, direction, neighbor, level, pos, neighborPos);
        return direction == Direction.DOWN && state.getValue(HALF) == DoubleBlockHalf.UPPER ? told(now, neighbor) : now;
    }

    /** Its head stays above the water, and a foot that already stands in it takes no second bucket. */
    @Override
    public boolean canPlaceLiquid(net.minecraft.world.entity.player.Player player, BlockGetter level, BlockPos pos, BlockState state, Fluid fluid) {
        return state.getValue(HALF) == DoubleBlockHalf.LOWER && !state.getValue(WATERLOGGED) && SimpleWaterloggedBlock.super.canPlaceLiquid(player, level, pos, state, fluid);
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }
}
