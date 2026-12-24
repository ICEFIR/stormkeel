package dev.projectneutron.neutron.dwarven;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** An iron wheel with four lanterns under it, for a hall. `ACROSS` runs from west to east, `ALONG` from north to south. */
public final class WheelLampBlock extends NinePartBlock {
    private static final VoxelShape RIM = box(0, 9, 0, 16, 13, 16);
    private static final VoxelShape NORTH = Shapes.or(RIM, box(4.5, 0, 0.5, 11.5, 9, 7)), SOUTH = Shapes.or(RIM, box(4.5, 0, 9, 11.5, 9, 15.5)), WEST = Shapes.or(RIM, box(0.5, 0, 4.5, 7, 9, 11.5)), EAST = Shapes.or(RIM, box(9, 0, 4.5, 15.5, 9, 11.5));   // with the lantern under it

    WheelLampBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<WheelLampBlock> codec() {
        return simpleCodec(WheelLampBlock::new);
    }

    @Override
    Direction across(BlockState state) {
        return Direction.EAST;
    }

    @Override
    Direction along(BlockState state) {
        return Direction.SOUTH;
    }

    @Override
    BlockState middle(BlockPlaceContext context) {
        return defaultBlockState();
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        int a = state.getValue(ACROSS), b = state.getValue(ALONG);
        return switch (rotation) {
            case CLOCKWISE_90 -> state.setValue(ACROSS, 2 - b).setValue(ALONG, a);
            case CLOCKWISE_180 -> state.setValue(ACROSS, 2 - a).setValue(ALONG, 2 - b);
            case COUNTERCLOCKWISE_90 -> state.setValue(ACROSS, b).setValue(ALONG, 2 - a);
            case NONE -> state;
        };
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return switch (mirror) {
            case FRONT_BACK -> state.setValue(ACROSS, 2 - state.getValue(ACROSS));
            case LEFT_RIGHT -> state.setValue(ALONG, 2 - state.getValue(ALONG));
            case NONE -> state;
        };
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(ACROSS) + 3 * state.getValue(ALONG)) {
            case 1 -> NORTH;
            case 3 -> WEST;
            case 5 -> EAST;
            case 7 -> SOUTH;
            default -> RIM;
        };
    }
}
