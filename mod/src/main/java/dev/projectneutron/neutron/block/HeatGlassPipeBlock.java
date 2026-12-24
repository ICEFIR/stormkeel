package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * An upright pipe of heat glass through which {@link DeepLava} falls, one block of lava in each block of pipe. It fills when lava stands right above it and
 * empties when that is gone. A ring lies at each free end; a click with an empty hand puts one more at the foot of a block or takes it away.
 */
public class HeatGlassPipeBlock extends Block implements LiquidBlockContainer {
    public static final BooleanProperty UP = BlockStateProperties.UP, DOWN = BlockStateProperties.DOWN, RING = BooleanProperty.create("ring"), FILLED = BooleanProperty.create("filled");
    /** Four thin walls: nothing runs out at the sides, and it is open above and below. */
    private static final VoxelShape BORE = box(1, 0, 1, 15, 16, 15), WALLS = Shapes.join(Shapes.block(), BORE, BooleanOp.ONLY_FIRST);

    HeatGlassPipeBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(UP, false).setValue(DOWN, false).setValue(RING, false).setValue(FILLED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(UP, DOWN, RING, FILLED);
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return WALLS;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        return defaultBlockState().setValue(UP, SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.above()).is(this)).setValue(DOWN, SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.below()).is(this));
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction side, BlockState other, LevelAccessor level, BlockPos pos, BlockPos otherPos) {
        if (side == Direction.UP) {
            flow(level, pos);
        }
        return side == Direction.UP ? state.setValue(UP, other.is(this)) : side == Direction.DOWN ? state.setValue(DOWN, other.is(this)) : state;
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos from, boolean moved) {
        flow(level, pos);
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moved) {
        flow(level, pos);
    }

    private static void flow(LevelAccessor level, BlockPos pos) {
        Fluid lava = NeutronBlocks.RUNNING_DEEP_LAVA_FLUID.get();
        if (level.getBlockState(pos).getFluidState().is(lava)) {
            level.scheduleTick(pos, lava, lava.getTickDelay(level));
        }
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(FILLED) ? NeutronBlocks.RUNNING_DEEP_LAVA_FLUID.get().getFlowing(8, true) : Fluids.EMPTY.defaultFluidState();
    }

    @Override
    public boolean canPlaceLiquid(@Nullable Player player, BlockGetter level, BlockPos pos, BlockState state, Fluid fluid) {
        return player == null && !state.getValue(FILLED) && fluid == NeutronBlocks.RUNNING_DEEP_LAVA_FLUID.get();   // lava that falls into it, not a bucket
    }

    @Override
    public boolean placeLiquid(LevelAccessor level, BlockPos pos, BlockState state, FluidState fluid) {
        return level.setBlock(pos, state.setValue(FILLED, true), UPDATE_ALL);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            level.setBlock(pos, state.cycle(RING), UPDATE_CLIENTS);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** An open end is wide enough to fall into; who only leans against the glass is unharmed. */
    @Override
    protected void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
        DeepLava.burn(level, pos, entity, BORE.bounds());
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }
}
