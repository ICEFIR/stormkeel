package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.block.ShieldPeople;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/** A block entity that raises a shield, and what the simulation asks of it. It tells {@link NeutronSimManager#updateShield} of every change. */
public interface ShieldSource {
    /** What makes a shield: its size and strength are in {@code shields.toml}, under this name. The order is that of Rust. */
    enum Maker { PROJECTOR, FIORWING }

    Maker maker();

    /** Whose craft it is. It decides how the shield looks and nothing else. */
    ShieldPeople people();

    /** Whether there is a shield at all, be it broken or without power. */
    boolean isActive();

    int shieldType();

    /** Share of the power it needs. */
    float power();

    /** Its strength and waits, as held by the block. */
    ShieldCharge charge();

    Level getLevel();

    void setChanged();

    /** The same as it is at this moment: on a server Rust is asked first. */
    default ShieldCharge chargeNow() {
        if (getLevel() instanceof ServerLevel) {
            NeutronSimManager.getInstance().keepExactShield(this);
        }
        return charge();
    }

    default BlockEntity block() {
        return (BlockEntity) this;
    }
}
