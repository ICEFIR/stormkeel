package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** What a player feels of hits on shields. Whoever is behind one that takes a heavy blow is shaken for a moment. */
final class ShieldBlows {
    /** Blows from this on are felt, and the heaviest right beside it turns the view by so many degrees at first. */
    private static final double FELT_FROM = 0.45;
    private static final double MOST = 1.5;
    /** Seconds until nothing is felt any more. */
    private static final float LASTS = 1.4f;

    /** @param at when the wave comes to the player */
    private record Jolt(float at, double strength) {}

    private static final List<Jolt> JOLTS = new ArrayList<>();
    /** The setting of the player. */
    static BooleanSupplier shakes = () -> true;

    private ShieldBlows() {}

    /**
     * Every hit on a shield that this player is told of comes through here, so its sound belongs here as well.
     *
     * @param place where, from the middle of the shield, along the axes of its ship
     * @param blow  how heavy, from 0 to 1
     */
    static void felt(Dome dome, Vec3 place, float blow, float now) {
        double strength = MOST * ShieldWave.smooth(FELT_FROM, 1.0, blow);
        ClientLevel level = Minecraft.getInstance().level;
        if (strength <= 0.0 || level == null || !shakes.getAsBoolean()) {
            return;
        }
        Vec3 middle = ShieldDomes.inWorld(level, dome, 0, 0, 0);
        Vec3 x = ShieldDomes.inWorld(level, dome, 1, 0, 0);
        Vec3 y = ShieldDomes.inWorld(level, dome, 0, 1, 0);
        Vec3 z = ShieldDomes.inWorld(level, dome, 0, 0, 1);
        if (middle == null || x == null || y == null || z == null) {
            return;
        }
        Vec3 way = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().subtract(middle);
        Vec3 eye = new Vec3(way.dot(x.subtract(middle)), way.dot(y.subtract(middle)), way.dot(z.subtract(middle)));
        double away = eye.distanceTo(place);
        double left = 1.0 - away / ShieldWave.reach(blow);
        if (left > 0.0 && dome.body().at(Vec3.ZERO).holds(eye)) {
            add(now + (float) away / ShieldWave.speed(blow), strength * left);
        }
    }

    static void forget() {
        JOLTS.clear();
    }

    /** How far they turn the view now. {@link CameraShake} takes it together with what great guns do. */
    static double degrees(float now) {
        if (JOLTS.isEmpty()) {
            return 0.0;
        }
        if (!shakes.getAsBoolean()) { // it may have been switched off since
            forget();
            return 0.0;
        }
        JOLTS.removeIf(jolt -> now - jolt.at > LASTS);
        double all = 0.0;
        for (Jolt jolt : JOLTS) {
            float age = now - jolt.at;
            if (age > 0.0f) {
                all = Math.hypot(all, jolt.strength * Math.exp(-4.5 * age) * (1.0 - age / LASTS));
            }
        }
        return all;
    }

    static void define(ModConfigSpec.Builder options) {
        ModConfigSpec.BooleanValue shake = options
            .comment("Whether the view shakes for a moment when the shield round you takes a heavy blow. How much follows Minecraft's setting for distortion effects.")
            .define("shieldShake", true);
        shakes = shake::get;
    }

    static void add(float at, double strength) {
        JOLTS.add(new Jolt(at, strength));
    }
}
