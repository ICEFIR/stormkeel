package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Arrays;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** A pot, basket, vase or box that is made empty. A click with a flower puts it in, a click with an empty hand takes the last one out. */
public class HolderBlock extends Block implements EntityBlock {
    public final FaeDecor.Row row;

    HolderBlock(FaeDecor.Row row, Properties properties) {
        super(properties);
        this.row = row;
    }

    @Override
    protected MapCodec<? extends HolderBlock> codec() {
        return simpleCodec(p -> new HolderBlock(row, p));
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new HolderEntity(pos, state);
    }

    @Override
    public boolean hasDynamicLightEmission(BlockState state) {
        return true;
    }

    @Override
    public int getLightEmission(BlockState state, BlockGetter level, BlockPos pos) {
        var lights = level.getAuxLightManager(pos);
        return lights == null ? 0 : lights.getLightAt(pos);
    }

    private boolean fits(ItemStack stack) {
        return stack.getItem() instanceof BlockItem item && item.getBlock().defaultBlockState().is(row.takes());
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (!fits(stack) || !player.mayBuild() || !(level.getBlockEntity(pos) instanceof HolderEntity holder)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level.isClientSide) {
            return ItemInteractionResult.SUCCESS;
        }
        if (!holder.put(stack)) {
            return ItemInteractionResult.CONSUME;   // full: nothing happens, above all the flower is not planted beside it
        }
        stack.consume(1, player);
        level.playSound(null, pos, SoundEvents.AZALEA_LEAVES_PLACE, SoundSource.BLOCKS, 0.7f, 1.2f);
        level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
        return ItemInteractionResult.SUCCESS;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty() || !player.mayBuild() || !(level.getBlockEntity(pos) instanceof HolderEntity holder) || holder.flowers().isEmpty()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            ItemStack flower = holder.take();
            if (!player.addItem(flower)) {
                player.drop(flower, false);
            }
            level.playSound(null, pos, SoundEvents.AZALEA_LEAVES_BREAK, SoundSource.BLOCKS, 0.7f, 1.2f);
            level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState now, boolean moved) {
        if (!moved && !state.is(now.getBlock()) && level.getBlockEntity(pos) instanceof HolderEntity holder) {
            holder.flowers().forEach(flower -> popResource(level, pos, flower));
        }
        super.onRemove(state, level, pos, now, moved);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos ceiling = pos.above();
        return !row.hangs().equals("ceiling") || SubLevelAdapter.getNeighborState(level, pos, ceiling).isFaceSturdy(level, ceiling, Direction.DOWN, SupportType.CENTER);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return state.canSurvive(level, pos) ? state : Blocks.AIR.defaultBlockState();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return row.shape();
    }

    /** One that hangs on a wall. */
    static final class OnWall extends HolderBlock {
        private static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;

        OnWall(FaeDecor.Row row, Properties properties) {
            super(row, properties);
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
        }

        @Override
        protected MapCodec<OnWall> codec() {
            return simpleCodec(p -> new OnWall(row, p));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING);
        }

        @Override
        public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
            return Stream.concat(Stream.of(context.getClickedFace().getOpposite()), Arrays.stream(context.getNearestLookingDirections())).filter(way -> way.getAxis().isHorizontal())
                .map(way -> defaultBlockState().setValue(FACING, way.getOpposite())).filter(state -> state.canSurvive(context.getLevel(), context.getClickedPos())).findFirst().orElse(null);
        }

        @Override
        protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
            Direction out = state.getValue(FACING);
            BlockPos wall = pos.relative(out.getOpposite());
            return SubLevelAdapter.getNeighborState(level, pos, wall).isFaceSturdy(level, wall, out, SupportType.CENTER);
        }

        @Override
        protected BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        protected BlockState mirror(BlockState state, Mirror mirror) {
            return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            var b = row.shape().bounds();
            return switch (state.getValue(FACING)) {
                case EAST -> Shapes.box(1 - b.maxZ, b.minY, b.minX, 1 - b.minZ, b.maxY, b.maxX);
                case SOUTH -> Shapes.box(1 - b.maxX, b.minY, 1 - b.maxZ, 1 - b.minX, b.maxY, 1 - b.minZ);
                case WEST -> Shapes.box(b.minZ, b.minY, 1 - b.maxX, b.maxZ, b.maxY, 1 - b.minX);
                default -> row.shape();
            };
        }
    }
}
