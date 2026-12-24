package dev.projectneutron.neutron.module;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import dev.projectneutron.neutron.sim.Armour;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** The part of modules that lies in one space of the grid: felt and hit, not seen. What happens to it, its owners decide. */
public final class ModuleBodyBlock extends BaseEntityBlock implements IWrenchable, Armour.Varied {
    /** Quarters of the space that are filled, for engines that take weight and hits from a block's state. 0: only a thin corner lies here. */
    public static final IntegerProperty FILLED = IntegerProperty.create("filled", 0, 4);

    public ModuleBodyBlock(Properties properties) {
        super(properties);
        registerDefaultState(Lie.asPlaced(defaultBlockState().setValue(FILLED, 0)));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(ModuleBodyBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FILLED, Lie.AHEAD, Lie.MIRRORED);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return level.getBlockEntity(pos) instanceof ModuleBodyEntity body ? body.shape() : Shapes.empty();
    }

    @Override
    public @Nullable Armour armourAt(BlockGetter level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof ModuleBodyEntity body ? body.armour(level) : null;
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }

    @Override
    protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return 1;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ModuleBodyEntity(pos, state);
    }

    /** Nothing can be built where a part is or will be; a claim that nobody holds any more does not count. */
    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        return context.getLevel().getBlockEntity(context.getClickedPos()) instanceof ModuleBodyEntity body && body.abandoned();
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return Lie.rotate(state, rotation);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return Lie.mirror(state, mirror);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState now, boolean moved) {
        List<BodyOwner> owners = now.is(this) || level.isClientSide ? List.of() : owners(level, pos, false);
        List<BlockPos> orphans = now.is(this) || level.isClientSide || !(level.getBlockEntity(pos) instanceof ModuleBodyEntity body) ? List.of() : body.plates().spaces(pos);
        super.onRemove(state, level, pos, now, moved);
        if (level instanceof ServerLevel server) {
            orphans.forEach(BodyWork.of(server)::lookSoon);   // the plates that were kept here
        }
        owners.forEach(owner -> owner.bodyLost(pos));
    }

    /** Looks at the plates that this space keeps. */
    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (level.getBlockEntity(pos) instanceof ModuleBodyEntity body) {
            Plates.look(new LevelSite(level), pos, body.plates(), level);
        }
    }

    private static List<BodyOwner> owners(BlockGetter level, BlockPos pos, boolean solid) {
        return level.getBlockEntity(pos) instanceof ModuleBodyEntity body ? body.owners(solid) : List.of();
    }

    /** Nobody without a player: a machine does not aim. */
    private static @Nullable BodyOwner struck(BlockGetter level, BlockPos pos, @Nullable Player player, BlockHitResult click) {
        return player != null && level.getBlockEntity(pos) instanceof ModuleBodyEntity body ? body.struck(player, click) : null;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        return struck(level, pos, player, hit) instanceof BodyOwner owner ? owner.bodyUsed(stack, player, hit) : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        return wrench(context, false);
    }

    @Override
    public InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
        return wrench(context, true);
    }

    private static InteractionResult wrench(UseOnContext context, boolean back) {
        BlockHitResult click = new BlockHitResult(context.getClickLocation(), context.getClickedFace(), context.getClickedPos(), context.isInside());
        return struck(context.getLevel(), context.getClickedPos(), context.getPlayer(), click) instanceof BodyOwner owner ? owner.bodyWrenched(context, back) : InteractionResult.PASS;
    }

    /** The owner takes away what was hit, and with it this space. */
    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, boolean willHarvest, FluidState fluid) {
        List<BodyOwner> owners = owners(level, pos, true);
        if (owners.isEmpty()) {
            return super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
        }
        if (level.isClientSide) {
            return false;
        }
        LevelSite site = new LevelSite(level);
        Part part = Plates.hit(player, pos);   // of several in one space only the one that is looked at; if that is not clear, none
        if (part != null && part.number() < 0) {
            Plates.breakOne(player, part);
        } else if (part != null && site.owner(pos, part) instanceof BodyOwner owner) {
            owner.bodyBroken(pos, !player.isCreative());
        }
        return false;
    }

    @Override
    public void onBlockExploded(BlockState state, Level level, BlockPos pos, Explosion explosion) {
        List<BodyOwner> owners = owners(level, pos, true);
        if (owners.isEmpty() && !owners(level, pos, false).isEmpty()) {
            return;   // only kept free: nothing to break
        }
        if (owners.isEmpty()) {
            super.onBlockExploded(state, level, pos, explosion);
        } else if (!level.isClientSide) {
            owners.forEach(owner -> owner.bodyBroken(pos, true));
        }
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos from, boolean moved) {
        owners(level, pos, false).forEach(BodyOwner::signalChanged);
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        return target instanceof BlockHitResult hit && struck(level, pos, player, hit) instanceof BodyOwner owner ? owner.bodyPicked(pos) : ItemStack.EMPTY;
    }
}
