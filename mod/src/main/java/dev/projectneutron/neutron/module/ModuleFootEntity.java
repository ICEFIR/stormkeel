package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.MovesOnItsOwn;
import dev.projectneutron.neutron.module.Wing.Refusal;
import dev.projectneutron.neutron.module.WingShape.Pose;
import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sim.ShieldCharge;
import dev.projectneutron.neutron.sim.ShieldSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;

import java.util.function.Consumer;

/**
 * The foot of a {@link Wing} in the world: hands on what happens to it, and saves and sends it. While the wing wards, a shield stands
 * around the foot. As it opens the shield goes, and comes back just as strong.
 */
public final class ModuleFootEntity extends BlockEntity implements BodyOwner, Wing.Keeper, ShieldSource, MovesOnItsOwn {
    private static final int SHIELD_TYPE = 0;   // balanced

    private final Wing wing;
    private final ShieldCharge charge = new ShieldCharge();
    private boolean stands;   // in the world, from when it is loaded until it goes

    public ModuleFootEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.MODULE_FOOT_ENTITY.get(), pos, state);
        wing = new Wing(pos.immutable(), state.getValue(ModuleFootBlock.FACING), Lie.of(state), this);
    }

    public Wing wing() {
        return wing;
    }

    @Override
    public void setLevel(Level level) {
        super.setLevel(level);
        wing.enter(new LevelSite(level));
    }

    @Override
    @SuppressWarnings("deprecation")
    public void setBlockState(BlockState state) {
        boolean same = state.equals(getBlockState());
        super.setBlockState(state);
        if (!same) {
            wing.face(state.getValue(ModuleFootBlock.FACING), Lie.of(state));
        }
    }

    // --- What the wing asks of it ---------------------------------------------------------------------

    @Override
    public void changed() {
        setChanged();
    }

    @Override
    public void tell() {
        setChanged();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        shield();
    }

    // --- The shield -----------------------------------------------------------------------------------

    private void shield() {
        if (wing.wards()) {
            NeutronSimManager.getInstance().updateShield(this);
        } else {
            NeutronSimManager.getInstance().removeShield(this);
        }
    }

    @Override
    public void atRest(Consumer<AABB> visit) {
        wing.shut(visit);
    }

    @Override
    public Maker maker() {
        return Maker.FIORWING;
    }

    /** The Fiorwing is a wing of the fae. */
    @Override
    public ShieldPeople people() {
        return ShieldPeople.FAE;
    }

    @Override
    public boolean isActive() {
        return wing.wards();
    }

    @Override
    public int shieldType() {
        return SHIELD_TYPE;
    }

    /** A wing needs no drive. */
    @Override
    public float power() {
        return 1;
    }

    @Override
    public ShieldCharge charge() {
        return charge;
    }

    @Override
    public void onLoad() {
        super.onLoad();
        stands = true;
        shield();
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        stands = false;
        NeutronSimManager.getInstance().removeShield(this);
    }

    @Override
    public void drop(BlockState part) {
        Block.popResource(level, worldPosition, new ItemStack(part.getBlock()));
    }

    // --- What happens to the body ---------------------------------------------------------------------

    @Override
    public boolean owns(BlockPos space, int part) {
        return wing.owns(space, part);
    }

    @Override
    public void bodyLost(BlockPos space) {
        wing.bodyLost();
    }

    @Override
    public void signalChanged() {
        wing.signalChanged();
    }

    @Override
    public void bodyBroken(BlockPos space, boolean drops) {
        if (wing.broken(space, drops)) {
            if (!drops) {
                wing.takeDown(false);
            }
            level.destroyBlock(worldPosition, drops);
        }
    }

    @Override
    public ItemInteractionResult bodyUsed(ItemStack stack, Player player, BlockHitResult hit) {
        if (!(stack.getItem() instanceof BlockItem item) || !(item.getBlock() instanceof ModulePartBlock part)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide) {
            Refusal refusal = wing.grow(part.defaultBlockState(), wing.lower(hit.getLocation()));
            if (refusal == null) {
                stack.consume(1, player);
                var sound = part.defaultBlockState().getSoundType(level, worldPosition, player);
                level.playSound(null, worldPosition, sound.getPlaceSound(), SoundSource.BLOCKS, 1, sound.getPitch());
            } else {
                player.displayClientMessage(refusal.why(), true);
            }
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public InteractionResult bodyWrenched(UseOnContext context, boolean back) {
        if (!level.isClientSide) {
            Pose then = wing.turned(context.getClickedFace(), back);
            Refusal refusal = wing.turnBy(context.getClickedFace(), back);
            if (context.getPlayer() != null) {
                context.getPlayer().displayClientMessage(refusal == null ? Wing.say("turned", Math.floorMod(then.roll(), 360), then.shut(), then.open()) : refusal.why(), true);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public ItemStack bodyPicked(BlockPos space) {
        BlockState part = wing.partAt(space);
        return new ItemStack(part == null ? getBlockState().getBlock() : part.getBlock());
    }

    // --- Saving ---------------------------------------------------------------------------------------

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        wing.save(tag);
        chargeNow().save(tag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        if (stands) {   // as a command does to a foot that is there: the old shield must not write its strength over the new one
            NeutronSimManager.getInstance().removeShield(this);
        }
        wing.load(tag);
        charge.load(tag);
        if (stands) {
            shield();
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        wing.saveForClients(tag);
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
