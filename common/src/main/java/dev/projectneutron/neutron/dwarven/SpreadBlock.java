package dev.projectneutron.neutron.dwarven;

import dev.projectneutron.neutron.compat.Surroundings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

/** Goes on in its neighbours of the same kind on all four sides; each side says whether it does. */
public abstract class SpreadBlock extends Block {
    protected SpreadBlock(Properties properties) {
        super(properties);
        BlockState alone = defaultBlockState();
        for (Direction way : Direction.Plane.HORIZONTAL) {
            alone = alone.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(way), false);
        }
        registerDefaultState(alone);
    }

    /** Whether the two go on in each other. */
    boolean goesOn(BlockState state, BlockState neighbor) {
        return neighbor.is(this);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(PipeBlock.NORTH, PipeBlock.EAST, PipeBlock.SOUTH, PipeBlock.WEST);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return joined(defaultBlockState(), context.getLevel(), context.getClickedPos());
    }

    BlockState joined(BlockState state, BlockGetter level, BlockPos pos) {
        for (Direction way : Direction.Plane.HORIZONTAL) {
            state = joined(state, way, Surroundings.state(level, pos, pos.relative(way)));
        }
        return state;
    }

    private BlockState joined(BlockState state, Direction way, BlockState neighbor) {
        return state.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(way), goesOn(state, neighbor));
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction way, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return way.getAxis().isHorizontal() ? joined(state, way, neighbor) : state;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        BlockState turned = state;
        for (Direction way : Direction.Plane.HORIZONTAL) {
            turned = turned.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(rotation.rotate(way)), state.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(way)));
        }
        return turned;
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        BlockState turned = state;
        for (Direction way : Direction.Plane.HORIZONTAL) {
            turned = turned.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(mirror.mirror(way)), state.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(way)));
        }
        return turned;
    }
}
