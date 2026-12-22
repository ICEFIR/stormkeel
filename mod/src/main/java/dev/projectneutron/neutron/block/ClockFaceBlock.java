package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Eight-sided clock on a wall. It shows the time it was set to: an empty hand moves it on by a quarter of an hour, sneaking by an hour.
 *
 * The great clock is the same block; its picture reaches one block further on every side, so the eight blocks round it must stay free.
 */
public class ClockFaceBlock extends HorizontalDirectionalBlock {
    public static final IntegerProperty HOUR = IntegerProperty.create("hour", 0, 11);
    /** Quarters past the hour. */
    public static final IntegerProperty QUARTER = IntegerProperty.create("quarter", 0, 3);
    private static final MapCodec<ClockFaceBlock> CODEC = simpleCodec(ClockFaceBlock::new);

    ClockFaceBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(HOUR, 0).setValue(QUARTER, 0));
    }

    @Override
    protected MapCodec<ClockFaceBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, HOUR, QUARTER);
    }

    /** Looks away from the wall it is put on, elsewhere at the player. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        return defaultBlockState().setValue(FACING, face.getAxis().isHorizontal() ? face : context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            boolean hour = player.isSecondaryUseActive() || state.getValue(QUARTER) == 3;
            BlockState next = player.isSecondaryUseActive() ? state : state.cycle(QUARTER);
            level.setBlock(pos, hour ? next.cycle(HOUR) : next, Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.COMPARATOR_CLICK, SoundSource.BLOCKS, 0.4f, 0.8f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FACING)) {
            case SOUTH -> box(1, 1, 0, 15, 15, 4);
            case WEST -> box(12, 1, 1, 16, 15, 15);
            case EAST -> box(0, 1, 1, 4, 15, 15);
            default -> box(1, 1, 12, 15, 15, 16);
        };
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    /** Moves it to the other side; a clock is never drawn mirrored. */
    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
    }
}
