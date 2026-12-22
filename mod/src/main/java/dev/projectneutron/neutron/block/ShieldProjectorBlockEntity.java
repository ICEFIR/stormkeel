package dev.projectneutron.neutron.block;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Crystal, power and strength of one shield projector. They live in the block entity so they follow the block through
 * ship assembly, unloading and saves. While it is loaded, Rust decides about the strength and this is a copy, at most
 * one of its 32 steps old; the two waits run on here as they do there. An unloaded shield stands still.
 */
public final class ShieldProjectorBlockEntity extends KineticBlockEntity {
    public static final int SHIELD_TYPES = 5;
    /** From this speed on, in turns per minute, a shield recharges at full rate. */
    public static final float FULL_SPEED = 64.0f;
    private static final int UNTUNED = -1;
    private static final String TAG_SHIELD_TYPE = "shield_type";
    private static final String TAG_STRENGTH = "shield_strength";
    private static final String TAG_QUIET = "shield_quiet_seconds";
    private static final String TAG_BROKEN = "shield_broken_seconds";

    private int shieldType = UNTUNED;
    /** Share of the full strength. A new shield is empty. */
    private float strength;
    private float quietSeconds;
    private boolean broken;
    private float brokenSeconds;
    private int strengthStep;
    /** Game time of the last word from Rust, from which the waits run. */
    private long toldAt;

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

    /** Share of the power it needs, from the shaft below. */
    public float power() {
        return Math.min(Math.abs(getSpeed()) / FULL_SPEED, 1.0f);
    }

    public float strength() {
        return strength;
    }

    public float quietSeconds() {
        return Math.max(quietSeconds - secondsSinceTold(), 0.0f);
    }

    public boolean isBroken() {
        return broken;
    }

    public float brokenSeconds() {
        return Math.max(brokenSeconds - secondsSinceTold(), 0.0f);
    }

    private float secondsSinceTold() {
        return toldAt == 0L || level == null ? 0.0f : (level.getGameTime() - toldAt) / 20.0f;
    }

    /** What players see, see {@link NeutronBattleSnapshotPayload#STRENGTH_STEPS}. */
    public int strengthStep() {
        return strengthStep;
    }

    public void acceptState(int step, float share, float quiet, float brokenFor) {
        strengthStep = step;
        broken = step == NeutronBattleSnapshotPayload.STEP_BROKEN;
        strength = share;
        quietSeconds = quiet;
        brokenSeconds = brokenFor;
        toldAt = level.getGameTime();
        setChanged();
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
        if (isActive() && !clientPacket) {
            tag.putInt(TAG_SHIELD_TYPE, shieldType);
            tag.putFloat(TAG_STRENGTH, strength);
            tag.putFloat(TAG_QUIET, quietSeconds());
            if (broken) {
                tag.putFloat(TAG_BROKEN, brokenSeconds());
            }
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        if (clientPacket) {
            return;
        }
        toldAt = 0L;
        shieldType = tag.contains(TAG_SHIELD_TYPE) ? Math.floorMod(tag.getInt(TAG_SHIELD_TYPE), SHIELD_TYPES) : UNTUNED;
        broken = tag.contains(TAG_BROKEN);
        strength = broken ? 0.0f : finite(tag.getFloat(TAG_STRENGTH), 1.0f);
        quietSeconds = finite(tag.getFloat(TAG_QUIET), 600.0f);
        brokenSeconds = finite(tag.getFloat(TAG_BROKEN), 600.0f);
        strengthStep = broken ? NeutronBattleSnapshotPayload.STEP_BROKEN : Mth.ceil(strength * NeutronBattleSnapshotPayload.STRENGTH_STEPS);
    }

    private static float finite(float value, float most) {
        return Float.isFinite(value) ? Mth.clamp(value, 0.0f, most) : 0.0f;
    }
}
