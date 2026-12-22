package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Tuning of one shield projector. It lives in the block entity so it follows the block through ship assembly,
 * unloading and saves; {@link NeutronSimManager} only knows the projectors that are loaded.
 */
public final class ShieldProjectorBlockEntity extends BlockEntity {
    public static final int SHIELD_TYPES = 5;
    private static final int UNTUNED = -1;
    private static final String TAG_SHIELD_TYPE = "shield_type";

    private int shieldType = UNTUNED;

    public ShieldProjectorBlockEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.SHIELD_PROJECTOR_ENTITY.get(), pos, state);
    }

    /** A projector raises its shield once it has been tuned. */
    public boolean isActive() {
        return shieldType != UNTUNED;
    }

    public int shieldType() {
        return shieldType;
    }

    public void setShieldType(int type) {
        shieldType = type;
        setChanged();
        NeutronSimManager.getInstance().trackShield(this);
    }

    /** The first use of an untuned projector selects type 1. */
    public int cycleShieldType() {
        setShieldType((Math.max(shieldType, 0) + 1) % SHIELD_TYPES);
        return shieldType;
    }

    @Override
    public void onLoad() {
        super.onLoad();
        NeutronSimManager.getInstance().trackShield(this);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        NeutronSimManager.getInstance().untrackShield(this);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (isActive()) {
            tag.putInt(TAG_SHIELD_TYPE, shieldType);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        shieldType = tag.contains(TAG_SHIELD_TYPE) ? Math.floorMod(tag.getInt(TAG_SHIELD_TYPE), SHIELD_TYPES) : UNTUNED;
    }
}
