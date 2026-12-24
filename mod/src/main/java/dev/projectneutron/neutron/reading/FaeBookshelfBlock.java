package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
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

/**
 * Minecraft's shelf for six books in ivory and gold. Two beside each other become one piece, with a pillar at each end and a round arch over the uppermost
 * row; a third begins the next piece, so that a long wall is a row of arches. A row above keeps to the pairs of the one below.
 */
public final class FaeBookshelfBlock extends ChiseledBookShelfBlock {
    /** Nothing of the same piece stands on it. */
    public static final BooleanProperty TOP = BooleanProperty.create("top");
    /** Under a full block the wall is filled up to it, else one would look over the arch at whatever lies above. Only the uppermost shows it. */
    public static final BooleanProperty CLOSED = BooleanProperty.create("closed");
    /** How far its frame stands back, in sixteenths; `FRONT` in `scripts/fae_reading.py`. */
    static final double FRONT = 4.5;

    FaeBookshelfBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(Ends.LEFT, true).setValue(Ends.RIGHT, true).setValue(TOP, true).setValue(CLOSED, false));
    }

    @Override
    public MapCodec<ChiseledBookShelfBlock> codec() {
        return simpleCodec(FaeBookshelfBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(Ends.LEFT, Ends.RIGHT, TOP, CLOSED);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context);
        BlockGetter level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        BlockState below = SubLevelAdapter.getNeighborState(level, pos, pos.below());
        boolean led = Ends.goesOn(state, below) && below.getValue(Ends.LEFT) != below.getValue(Ends.RIGHT);
        return Ends.paired(state, level, pos, !led || below.getValue(Ends.RIGHT), !led || below.getValue(Ends.LEFT)).setValue(TOP, Ends.endsAt(state, level, pos, Direction.UP))
            .setValue(CLOSED, closes(level, pos.above(), SubLevelAdapter.getNeighborState(level, pos, pos.above())));
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return direction == Direction.UP ? state.setValue(TOP, !Ends.goesOn(state, neighbor)).setValue(CLOSED, closes(level, neighborPos, neighbor)) : Ends.kept(state, direction, neighbor);
    }

    private static boolean closes(BlockGetter level, BlockPos pos, BlockState above) {
        return above.isFaceSturdy(level, pos, Direction.DOWN);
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
