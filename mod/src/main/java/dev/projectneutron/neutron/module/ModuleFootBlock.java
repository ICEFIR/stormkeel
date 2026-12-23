package dev.projectneutron.neutron.module;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import dev.projectneutron.neutron.block.NeutronBlocks;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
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
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** The root of a module that moves: it stands on the hull and turns what grows on it. Each people has its own look of it; all work alike. */
public final class ModuleFootBlock extends BaseEntityBlock implements IWrenchable {
    /** Away from the hull. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;
    private static final Map<Direction, VoxelShape> SHAPES = Map.of(
        Direction.UP, box(0, 0, 0, 16, 15, 16), Direction.DOWN, box(0, 1, 0, 16, 16, 16),
        Direction.NORTH, box(0, 0, 1, 16, 16, 16), Direction.SOUTH, box(0, 0, 0, 16, 16, 15),
        Direction.WEST, box(1, 0, 0, 16, 16, 16), Direction.EAST, box(0, 0, 0, 15, 16, 16));

    public ModuleFootBlock(Properties properties) {
        super(properties);
        registerDefaultState(Lie.asPlaced(defaultBlockState().setValue(FACING, Direction.UP)));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(ModuleFootBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, Lie.AHEAD, Lie.MIRRORED);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return Lie.rotate(state.setValue(FACING, rotation.rotate(state.getValue(FACING))), rotation);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return Lie.mirror(state.setValue(FACING, mirror.mirror(state.getValue(FACING))), mirror);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;   // the whole drum is drawn at once
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    /** On the side of a hull the blades lie above and below; on a deck they lie before and behind the player. */
    public static int roll(Direction out, LivingEntity player) {
        return out.getAxis() == Direction.Axis.Y ? WingShape.rollToward(out, player.getDirection()) : 0;
    }

    /** Whether a click cannot place a drum. The game asks it on the server, a ghost before the click. */
    public Wing.@Nullable Refusal refuses(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos at = context.getClickedPos();
        if (!context.canPlace()) {
            return new Wing.Refusal(Wing.say("in_the_way", level.getBlockState(at).getBlock().getName()), BlockPos.ZERO);
        }
        Player player = context.getPlayer();
        BlockState state = defaultBlockState().setValue(FACING, context.getClickedFace());
        if (!level.isUnobstructed(state, at, player == null ? CollisionContext.empty() : CollisionContext.of(player))) {
            return new Wing.Refusal(Wing.say("someone_in_the_way"), BlockPos.ZERO);
        }
        return Wing.refusesFoot(new LevelSite(level), at, context.getClickedFace(), player == null ? 0 : roll(context.getClickedFace(), player));
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        Wing.Refusal refusal = refuses(context);
        if (refusal == null && context.getLevel() instanceof ServerLevel level && BodyWork.of(level).busy()) {
            refusal = Wing.BUSY;
            if (context.getPlayer() instanceof ServerPlayer player) {
                player.inventoryMenu.sendAllDataToRemote();   // the client expected it to work and has counted the item off
            }
        }
        if (refusal != null && context.getPlayer() != null) {
            context.getPlayer().displayClientMessage(refusal.why(), true);
        }
        return refusal == null ? defaultBlockState().setValue(FACING, context.getClickedFace()) : null;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof ModuleFootEntity foot) {
            foot.wing().placed(placer == null ? 0 : roll(state.getValue(FACING), placer));
        }
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos from, boolean moved) {
        if (level.getBlockEntity(pos) instanceof ModuleFootEntity foot) {
            foot.signalChanged();
        }
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        return level.getBlockEntity(pos) instanceof ModuleFootEntity foot ? foot.bodyUsed(stack, player, hit) : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        return context.getLevel().getBlockEntity(context.getClickedPos()) instanceof ModuleFootEntity foot ? foot.bodyWrenched(context, false) : InteractionResult.PASS;
    }

    @Override
    public InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
        return context.getLevel().getBlockEntity(context.getClickedPos()) instanceof ModuleFootEntity foot ? foot.bodyWrenched(context, true) : InteractionResult.PASS;
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && player.isCreative() && level.getBlockEntity(pos) instanceof ModuleFootEntity foot) {
            foot.wing().takeDown(false);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** When a ship takes the foot up, the module goes along and nothing drops; but what lay around it may not all have come. */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState now, boolean moved) {
        if (!now.is(this) && !level.isClientSide && level.getBlockEntity(pos) instanceof ModuleFootEntity foot) {
            if (moved) {
                foot.wing().leave();
            } else {
                foot.wing().takeDown(true);
            }
        }
        super.onRemove(state, level, pos, now, moved);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ModuleFootEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return createTickerHelper(type, NeutronBlocks.MODULE_FOOT_ENTITY.get(), level.isClientSide ? (l, p, s, foot) -> foot.wing().clientTick() : (l, p, s, foot) -> foot.wing().serverTick());
    }
}
