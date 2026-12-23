package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A small thing that stands on what is below it, also on a slab or a pipe that does not fill its space. For show: a kettle, or mugs. */
public class StandingBlock extends OrnamentBlock {
    /** The side towards the player who put it down. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    /** Quarters of a block that it stands lower, down to a slab. */
    public static final IntegerProperty SUNK = IntegerProperty.create("sunk", 0, 2);

    private final VoxelShape shape;

    StandingBlock(VoxelShape shape, Properties properties) {
        super(properties);
        this.shape = shape;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(SUNK, 0));
    }

    @Override
    protected MapCodec<? extends StandingBlock> codec() {
        return simpleCodec(p -> new StandingBlock(shape, p));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING, SUNK);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos(), below = pos.below();
        VoxelShape under = SubLevelAdapter.getNeighborState(level, pos, below).getCollisionShape(level, below);
        int sunk = under.isEmpty() ? 0 : Math.clamp(Math.round(4 * (1 - under.max(Direction.Axis.Y))), 0, 2);
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite()).setValue(SUNK, sunk).setValue(WATERLOGGED, inWater(level, pos));
    }

    @Override
    boolean belongsTo(Level level, BlockPos pos, BlockState state, Direction way) {
        return way == Direction.DOWN;
    }

    /** Tipped over by a bearing it stays upright in the picture, for it has no other. */
    @Override
    BlockState turned(BlockState state, UnaryOperator<Direction> turn) {
        Direction to = turn.apply(state.getValue(FACING));
        return to.getAxis().isHorizontal() ? state.setValue(FACING, to) : state;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shape.move(0, -state.getValue(SUNK) / 4.0, 0);
    }
}
