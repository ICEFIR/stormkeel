package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Minecraft's shelf for six books in ivory and gold. Several of them become one piece: pillars at its ends, and a round arch over the uppermost row. */
public final class FaeBookshelfBlock extends ChiseledBookShelfBlock {
    /** Nothing of the same piece stands on it. */
    public static final BooleanProperty TOP = BooleanProperty.create("top");
    /** How far its frame stands back, in sixteenths; `FRONT` in `scripts/fae_reading.py`. */
    private static final double FRONT = 4.5;

    FaeBookshelfBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(Ends.LEFT, true).setValue(Ends.RIGHT, true).setValue(TOP, true));
    }

    @Override
    public MapCodec<ChiseledBookShelfBlock> codec() {
        return simpleCodec(FaeBookshelfBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(Ends.LEFT, Ends.RIGHT, TOP);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = Ends.placed(super.getStateForPlacement(context), context.getLevel(), context.getClickedPos());
        return state.setValue(TOP, Ends.endsAt(state, context.getLevel(), context.getClickedPos(), Direction.UP));
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return direction == Direction.UP ? state.setValue(TOP, !Ends.goesOn(state, neighbor)) : Ends.updated(state, direction, neighbor);
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return Ends.mirrored(state, super.mirror(state, mirror), mirror);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(HorizontalDirectionalBlock.FACING)) {
            case SOUTH -> box(0, 0, 0, 16, 16, 16 - FRONT);
            case WEST -> box(FRONT, 0, 0, 16, 16, 16);
            case EAST -> box(0, 0, 0, 16 - FRONT, 16, 16);
            default -> box(0, 0, FRONT, 16, 16, 16);
        };
    }
}
