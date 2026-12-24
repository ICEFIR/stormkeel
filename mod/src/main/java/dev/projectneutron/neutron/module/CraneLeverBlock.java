package dev.projectneutron.neutron.module;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.crane.CraneWork.Order;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** The one lever of a crane: left the deck is made ready, right it is cleared, in the middle the crane stands. One clicks where it shall go. */
public final class CraneLeverBlock extends BaseEntityBlock {
    /** Where whoever stands before it looks. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<Place> PLACE = EnumProperty.create("place", Place.class);
    private static final VoxelShape BASE = box(0, 0, 0, 16, 5, 16), WHOLE = Shapes.or(BASE, box(1, 5, 5, 15, 14, 11));

    /** The places of the lever, in the order of {@link Order}. */
    public enum Place implements StringRepresentable {
        READY, CLEAR, STOP;

        static Place of(Order order) {
            return values()[order.ordinal()];
        }

        /** @param at where it was clicked, counted from the corner of the block */
        static Order clicked(Direction ahead, Vec3 at) {
            double right = at.subtract(.5, .5, .5).dot(Vec3.atLowerCornerOf(ahead.getClockWise().getNormal()));
            return right < -1 / 6.0 ? Order.READY : right > 1 / 6.0 ? Order.CLEAR : Order.STOP;
        }

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public CraneLeverBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(PLACE, Place.STOP));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(CraneLeverBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PLACE);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection());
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
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return WHOLE;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return BASE;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof CraneLeverEntity lever) {
            Order order = Place.clicked(state.getValue(FACING), hit.getLocation().subtract(Vec3.atLowerCornerOf(pos)));
            boolean heard = lever.order(order);
            player.displayClientMessage(Component.translatable("neutron.crane_lever." + (heard ? Place.of(order).getSerializedName() : "alone")), true);
            if (heard) {
                level.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, .5f, order == Order.STOP ? .5f : .65f);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CraneLeverEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null : createTickerHelper(type, NeutronBlocks.CRANE_LEVER_ENTITY.get(), (l, pos, s, lever) -> lever.tick());
    }
}
