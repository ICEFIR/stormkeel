package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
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
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Something flat on a wall, for show: marks in chalk, or a board with tools. */
public class WallSignBlock extends OrnamentBlock {
    /** The way it looks, away from its wall. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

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

    /** Looks away from the wall it is put on, elsewhere at the player. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        return defaultBlockState()
            .setValue(FACING, face.getAxis().isHorizontal() ? face : context.getHorizontalDirection().getOpposite())
            .setValue(WATERLOGGED, inWater(context.getLevel(), context.getClickedPos()));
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
