package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;

/**
 * Strength and waits of one shield, kept by its block so that they follow it through ship assembly, unloading and saves. While the
 * shield is up Rust decides about them, and this holds the exact values only from the moment it is asked. A shield that is not up
 * stands still.
 */
public final class ShieldCharge {
    private static final float MOST_POINTS = 1.0e9f;
    private static final String TAG_STRENGTH = "shield_strength";
    private static final String TAG_FULL = "shield_full_strength";
    private static final String TAG_QUIET = "shield_quiet_seconds";
    private static final String TAG_BROKEN = "shield_broken_seconds";

    /** In points as Rust counts them, to the last digit: as a share it would come back a little different. A new one is empty. */
    private float strength;
    private float fullStrength = 1.0f;
    private float quietSeconds;
    private boolean broken;
    private float brokenSeconds;

    public float strength() {
        return strength;
    }

    public float fullStrength() {
        return fullStrength;
    }

    /** Share of the full strength. */
    public float share() {
        return Mth.clamp(strength / fullStrength, 0.0f, 1.0f);
    }

    public float quietSeconds() {
        return quietSeconds;
    }

    public boolean isBroken() {
        return broken;
    }

    public float brokenSeconds() {
        return brokenSeconds;
    }

    /** What players see of the values held here, see {@link NeutronShieldsPayload#STRENGTH_STEPS}. */
    public int step() {
        return broken ? NeutronShieldsPayload.STEP_BROKEN : Mth.ceil(share() * NeutronShieldsPayload.STRENGTH_STEPS);
    }

    /** The exact state of the shield in Rust. */
    void keep(float points, float full, float quiet, boolean isBroken, float brokenFor) {
        strength = points;
        fullStrength = full;
        quietSeconds = quiet;
        broken = isBroken;
        brokenSeconds = brokenFor;
    }

    public void save(CompoundTag tag) {
        tag.putFloat(TAG_STRENGTH, strength);
        tag.putFloat(TAG_FULL, fullStrength);
        tag.putFloat(TAG_QUIET, quietSeconds);
        if (broken) {
            tag.putFloat(TAG_BROKEN, brokenSeconds);
        }
    }

    public void load(CompoundTag tag) {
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
