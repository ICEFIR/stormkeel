package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Isolation valve of one turbine and the drydock hologram it anchors. Kept with the block for the same reason as
 * {@link ShieldProjectorBlockEntity}.
 */
public final class ViscousTurbineBlockEntity extends BlockEntity {
    private static final String TAG_VALVE_CLOSED = "valve_closed";
    private static final String TAG_DRYDOCK = "drydock";
    private static final String TAG_PROGRESS = "progress";
    private static final String TAG_EMPIRE = "empire";

    public record DrydockHolo(float progressFrac, int empireStyle) {}

    private boolean valveClosed;
    private @Nullable DrydockHolo drydockHolo;

    public ViscousTurbineBlockEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.VISCOUS_TURBINE_ENTITY.get(), pos, state);
    }

    public boolean toggleValve() {
        valveClosed = !valveClosed;
        setChanged();
        return valveClosed;
    }

    public @Nullable DrydockHolo drydockHolo() {
        return drydockHolo;
    }

    public void setDrydockHolo(DrydockHolo holo) {
        drydockHolo = holo;
        setChanged();
        NeutronSimManager.getInstance().trackTurbine(this);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        NeutronSimManager.getInstance().trackTurbine(this);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        NeutronSimManager.getInstance().untrackTurbine(this);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putBoolean(TAG_VALVE_CLOSED, valveClosed);
        if (drydockHolo != null) {
            CompoundTag holo = new CompoundTag();
            holo.putFloat(TAG_PROGRESS, drydockHolo.progressFrac());
            holo.putInt(TAG_EMPIRE, drydockHolo.empireStyle());
            tag.put(TAG_DRYDOCK, holo);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        valveClosed = tag.getBoolean(TAG_VALVE_CLOSED);
        CompoundTag holo = tag.getCompound(TAG_DRYDOCK);
        drydockHolo = holo.isEmpty() ? null : new DrydockHolo(holo.getFloat(TAG_PROGRESS), holo.getInt(TAG_EMPIRE));
    }
}
