package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Wants as much of the drive as the redstone at it is strong, and gets there softly: three seconds from nothing to all. */
public final class DriveControlEntity extends BlockEntity {
    /** All of it, in the steps of one tick. */
    static final int FULL = 60;
    private static final int STRONGEST = 15;

    private int eased;

    public DriveControlEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.DRIVE_CONTROL_ENTITY.get(), pos, state);
    }

    int eased() {
        return eased;
    }

    void tick() {
        int next = next(eased, SubLevelAdapter.signalAt(level, worldPosition, worldPosition));
        if (next != eased) {
            eased = next;
            level.blockEntityChanged(worldPosition);
        }
    }

    static int next(int eased, int signal) {
        return eased + Integer.signum(signal * FULL / STRONGEST - eased);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("eased", eased);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        eased = Mth.clamp(tag.getInt("eased"), 0, FULL);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel) {
            Drives.add(this);
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        Drives.remove(this);
    }
}
