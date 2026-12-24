package dev.projectneutron.neutron.client;

import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * What a player may choose about shields.
 *
 * @param shakes  whether the view shakes from a heavy blow
 * @param faeHits how hits on fae shields look
 */
record ShieldOptions(BooleanSupplier shakes, Supplier<FaeHits> faeHits) {
    static final ShieldOptions PLAIN = new ShieldOptions(() -> true, () -> FaeHits.HAZE);
    static ShieldOptions chosen = PLAIN;

    static void define(ModConfigSpec.Builder options) {
        var faeHits = options
            .comment("What a hit on a fae shield looks like.", "HAZE: soft light swells from the hit and flows over the shield. RING: a ring runs over the shield, as on those of the humans.")
            .defineEnum("faeShieldHits", FaeHits.HAZE);
        var shakes = options
            .comment("Whether the view shakes for a moment when the shield round you takes a heavy blow. How much follows Minecraft's setting for distortion effects.")
            .define("shieldShake", true);
        chosen = new ShieldOptions(shakes::get, faeHits::get);
    }
}
