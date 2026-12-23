package dev.projectneutron.neutron.block;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.projectneutron.neutron.item.CombatItems;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sim.ShieldCharge;
import dev.projectneutron.neutron.sim.ShieldSource;
import dev.projectneutron.neutron.sim.ShieldTuning;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Crystal, power and strength of one shield projector. They live in the block entity so they follow the block through
 * ship assembly, unloading and saves. While it is loaded Rust decides about strength and waits, and this holds the exact
 * values only from the moment it is asked for them. An unloaded shield stands still.
 */
public final class ShieldProjectorBlockEntity extends KineticBlockEntity implements ShieldSource {
    public static final int SHIELD_TYPES = 5;
    private static final int UNTUNED = -1;
    private static final String TAG_SHIELD_TYPE = "shield_type";
    private static final String TAG_PEOPLE = "shield_people";

    private int shieldType = UNTUNED;
    private ShieldPeople people = ShieldPeople.PLAIN;
    private final ShieldCharge charge = new ShieldCharge();

    public ShieldProjectorBlockEntity(BlockPos pos, BlockState state) {
        super(CombatBlocks.SHIELD_PROJECTOR_ENTITY.get(), pos, state);
    }

    /** A projector raises its shield once it has been tuned. */
    @Override
    public boolean isActive() {
        return shieldType != UNTUNED;
    }

    @Override
    public int shieldType() {
        return shieldType;
    }

    @Override
    public ShieldPeople people() {
        return people;
    }

    public void setPeople(ShieldPeople maker) {
        people = maker;
        setChanged();
        NeutronSimManager.getInstance().updateShield(this);
    }

    /** What the item in hand says becomes the block's, and the other way round. */
    @Override
    protected void applyImplicitComponents(DataComponentInput item) {
        super.applyImplicitComponents(item);
        people = item.getOrDefault(CombatItems.SHIELD_PEOPLE, ShieldPeople.PLAIN);
    }

    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder item) {
        super.collectImplicitComponents(item);
        if (people != ShieldPeople.PLAIN) { // else it would not stack with a new one
            item.set(CombatItems.SHIELD_PEOPLE, people);
        }
    }

    @Override
    public void removeComponentsFromTag(CompoundTag tag) {
        super.removeComponentsFromTag(tag);
        tag.remove(TAG_PEOPLE);
    }

    /** Share of the power it needs, from the shaft below. */
    @Override
    public float power() {
        return Math.min(Math.abs(getSpeed()) / ShieldTuning.SHIPPED.fullSpeedRpm(), 1.0f);
    }

    @Override
    public Maker maker() {
        return Maker.PROJECTOR;
    }

    @Override
    public ShieldCharge charge() {
        return charge;
    }

    /** Share of the full strength. */
    public float strength() {
        return chargeNow().share();
    }

    public float strengthPoints() {
        return chargeNow().strength();
    }

    public float fullStrengthPoints() {
        return chargeNow().fullStrength();
    }

    public float quietSeconds() {
        return chargeNow().quietSeconds();
    }

    public boolean isBroken() {
        return chargeNow().isBroken();
    }

    public float brokenSeconds() {
        return chargeNow().brokenSeconds();
    }

    public void setShieldType(int type) {
        shieldType = type;
        setChanged();
        NeutronSimManager.getInstance().updateShield(this);
    }

    /** The first use of an untuned projector selects type 1. */
    public int cycleShieldType() {
        setShieldType((Math.max(shieldType, 0) + 1) % SHIELD_TYPES);
        return shieldType;
    }

    @Override
    public void onSpeedChanged(float previousSpeed) {
        super.onSpeedChanged(previousSpeed);
        NeutronSimManager.getInstance().updateShield(this);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        NeutronSimManager.getInstance().updateShield(this);
    }

    @Override
    public void invalidate() {
        super.invalidate();
        NeutronSimManager.getInstance().removeShield(this);
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        if (people != ShieldPeople.PLAIN) {
            tag.putString(TAG_PEOPLE, people.getSerializedName());
        }
        if (isActive() && !clientPacket) {
            tag.putInt(TAG_SHIELD_TYPE, shieldType);
            chargeNow().save(tag);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        people = ShieldPeople.CODEC.byName(tag.getString(TAG_PEOPLE), ShieldPeople.PLAIN);
        if (clientPacket) {
            return;
        }
        shieldType = tag.contains(TAG_SHIELD_TYPE) ? Math.floorMod(tag.getInt(TAG_SHIELD_TYPE), SHIELD_TYPES) : UNTUNED;
        charge.load(tag);
    }
}
