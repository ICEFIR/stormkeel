package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Window of clear glass with thin bars, standing in the middle of its space. `FACING` is the way one looks out.
 *
 * Windows that look the same way side by side become one, with one frame and one sill. The client works that out when it
 * draws them, so nothing about it is stored and nothing can go wrong when a ship turns. A sneaking player with an empty
 * hand hangs other curtains.
 */
public class SashWindowBlock extends HorizontalDirectionalBlock implements SimpleWaterloggedBlock {
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    public static final EnumProperty<Curtain> CURTAIN = EnumProperty.create("curtain", Curtain.class);
    /** Bits of the sides and corners across which a window goes on, as seen from outside. */
    public static final int LEFT = 1, RIGHT = 2, UP = 4, DOWN = 8, UP_LEFT = 16, UP_RIGHT = 32, DOWN_LEFT = 64, DOWN_RIGHT = 128;
    private static final MapCodec<SashWindowBlock> CODEC = simpleCodec(SashWindowBlock::new);
    private static final Map<Direction, VoxelShape> SHAPES = Map.of(
        Direction.SOUTH, box(0, 0, 8, 16, 16, 10), Direction.NORTH, box(0, 0, 6, 16, 16, 8), Direction.EAST, box(8, 0, 0, 10, 16, 16), Direction.WEST, box(6, 0, 0, 8, 16, 16));

    public enum Curtain implements StringRepresentable {
        NONE("none"), WHITE("white"), RED("red"), BLUE("blue");

        private final String id;

        Curtain(String id) {
            this.id = id;
        }

        @Override
        public String getSerializedName() {
            return id;
        }
    }

    SashWindowBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(CURTAIN, Curtain.NONE).setValue(WATERLOGGED, false));
    }

    @Override
    protected MapCodec<SashWindowBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, CURTAIN, WATERLOGGED);
    }

    /** Whether two windows, one beside or above the other, are parts of one. */
    public static boolean joins(BlockState one, BlockState other) {
        return other.is(one.getBlock()) && other.getValue(FACING) == one.getValue(FACING);
    }

    /** Where a window goes on, and where its curtain does too. */
    public record Joins(int frame, int curtain) {}

    /** What the client draws: only windows of the same ship, or of the terrain, become one. */
    public static Joins joins(BlockGetter level, BlockPos pos, BlockState state) {
        Direction right = right(state.getValue(FACING)), left = right.getOpposite();
        BlockPos above = pos.above(), below = pos.below();
        BlockPos[] around = {pos.relative(left), pos.relative(right), above, below, above.relative(left), above.relative(right), below.relative(left), below.relative(right)};
        int frame = 0, curtain = 0;
        for (int i = 0; i < around.length; i++) {
            BlockState other = SubLevelAdapter.getNeighborState(level, pos, around[i]);
            if (joins(state, other)) {
                frame |= 1 << i;
                curtain |= other.getValue(CURTAIN) == state.getValue(CURTAIN) ? 1 << i : 0;
            }
        }
        return new Joins(frame, curtain);
    }

    /** The right hand of whoever looks at the window from outside. */
    public static Direction right(Direction facing) {
        return facing.getCounterClockWise();
    }

    /** Looks out towards the player, or the same way as the window it is put against, with the same curtains. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState on = SubLevelAdapter.getNeighborState(context.getLevel(), context.getClickedPos(), context.getClickedPos().relative(context.getClickedFace().getOpposite()));
        Direction face = context.getClickedFace();
        BlockState state = on.is(this) && face.getAxis() != on.getValue(FACING).getAxis() ? on : defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        return state.setValue(WATERLOGGED, context.getLevel().getFluidState(context.getClickedPos()).is(Fluids.WATER));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return ByHand.cycle(state, CURTAIN, level, pos, player, SoundEvents.WOOL_PLACE, 0.6f, 1.2f);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return !state.getValue(WATERLOGGED);
    }

    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return false;
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (state.getValue(WATERLOGGED)) {
            level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        return super.updateShape(state, direction, neighbor, level, pos, neighborPos);
    }
}
