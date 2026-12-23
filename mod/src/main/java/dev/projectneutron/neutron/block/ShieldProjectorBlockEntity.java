package dev.projectneutron.neutron.block;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.projectneutron.neutron.item.NeutronItems;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sim.ShieldTuning;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Crystal, power and strength of one shield projector. They live in the block entity so they follow the block through
 * ship assembly, unloading and saves. While it is loaded Rust decides about strength and waits, and this holds the exact
 * values only from the moment it is asked for them. An unloaded shield stands still.
 */
public final class ShieldProjectorBlockEntity extends KineticBlockEntity {
    public static final int SHIELD_TYPES = 5;
    private static final int UNTUNED = -1;
    private static final float MOST_POINTS = 1.0e9f;
    private static final String TAG_SHIELD_TYPE = "shield_type";
    private static final String TAG_PEOPLE = "shield_people";
    private static final String TAG_STRENGTH = "shield_strength";
    private static final String TAG_FULL = "shield_full_strength";
    private static final String TAG_QUIET = "shield_quiet_seconds";
    private static final String TAG_BROKEN = "shield_broken_seconds";

    private int shieldType = UNTUNED;
    private ShieldPeople people = ShieldPeople.PLAIN;
    /** In points as Rust counts them, to the last digit: as a share it would come back a little different. A new one is empty. */
    private float strength;
    private float fullStrength = 1.0f;
    private float quietSeconds;
    private boolean broken;
    private float brokenSeconds;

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

    /** Whose craft it is. */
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
        people = item.getOrDefault(NeutronItems.SHIELD_PEOPLE, ShieldPeople.PLAIN);
    }

    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder item) {
        super.collectImplicitComponents(item);
        if (people != ShieldPeople.PLAIN) { // else it would not stack with a new one
            item.set(NeutronItems.SHIELD_PEOPLE, people);
        }
    }

    @Override
    public void removeComponentsFromTag(CompoundTag tag) {
        super.removeComponentsFromTag(tag);
        tag.remove(TAG_PEOPLE);
    }

    /** Share of the power it needs, from the shaft below. */
    public float power() {
        return Math.min(Math.abs(getSpeed()) / ShieldTuning.SHIPPED.fullSpeedRpm(), 1.0f);
    }

    /** Share of the full strength. */
    public float strength() {
        askRust();
        return share();
    }

    public float strengthPoints() {
        askRust();
        return strength;
    }

    public float fullStrengthPoints() {
        askRust();
        return fullStrength;
    }

    private float share() {
        return Mth.clamp(strength / fullStrength, 0.0f, 1.0f);
    }

    public float quietSeconds() {
        askRust();
        return quietSeconds;
    }

    public boolean isBroken() {
        askRust();
        return broken;
    }

    public float brokenSeconds() {
        askRust();
        return brokenSeconds;
    }

    /** What players see of the values held here, see {@link NeutronShieldsPayload#STRENGTH_STEPS}. */
    public int strengthStep() {
        return broken ? NeutronShieldsPayload.STEP_BROKEN : Mth.ceil(share() * NeutronShieldsPayload.STRENGTH_STEPS);
    }

    private void askRust() {
        if (level instanceof ServerLevel) {
            NeutronSimManager.getInstance().keepExactShield(this);
        }
    }

    /** The exact state of its shield in Rust. */
    public void keep(float points, float full, float quiet, boolean isBroken, float brokenFor) {
        strength = points;
        fullStrength = full;
        quietSeconds = quiet;
        broken = isBroken;
        brokenSeconds = brokenFor;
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
            askRust();
            tag.putInt(TAG_SHIELD_TYPE, shieldType);
            tag.putFloat(TAG_STRENGTH, strength);
            tag.putFloat(TAG_FULL, fullStrength);
            tag.putFloat(TAG_QUIET, quietSeconds);
            if (broken) {
                tag.putFloat(TAG_BROKEN, brokenSeconds);
            }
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
        broken = tag.contains(TAG_BROKEN);
        float full = finite(tag.getFloat(TAG_FULL), MOST_POINTS);
        fullStrength = full > 0.0f ? full : 1.0f; // without it the strength is a share
        strength = broken ? 0.0f : finite(tag.getFloat(TAG_STRENGTH), fullStrength);
        quietSeconds = finite(tag.getFloat(TAG_QUIET), 600.0f);
        brokenSeconds = finite(tag.getFloat(TAG_BROKEN), 600.0f);
    }

    private static float finite(float value, float most) {
        return Float.isFinite(value) ? Mth.clamp(value, 0.0f, most) : 0.0f;
    }
}
