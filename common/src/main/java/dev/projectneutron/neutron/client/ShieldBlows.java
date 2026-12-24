package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.NeutronConfig;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ViewportEvent;

import java.util.ArrayList;
import java.util.List;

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
        if (strength <= 0.0 || level == null || !NeutronConfig.SHIELD_SHAKE.get()) {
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
            JOLTS.add(new Jolt(now + (float) away / ShieldWave.speed(blow), strength * left));
        }
    }

    static void forget() {
        JOLTS.clear();
    }

    static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        if (JOLTS.isEmpty()) {
            return;
        }
        if (!NeutronConfig.SHIELD_SHAKE.get()) { // it may have been switched off since
            forget();
            return;
        }
        float now = ShieldDomes.now();
        JOLTS.removeIf(jolt -> now - jolt.at > LASTS);
        double turns = 0.0;
        double nods = 0.0;
        for (Jolt jolt : JOLTS) {
            float age = now - jolt.at;
            if (age > 0.0f) {
                double left = jolt.strength * Math.exp(-4.5 * age) * (1.0 - age / LASTS);
                nods += left * Math.sin(33.0 * age);
                turns += 0.7 * left * Math.sin(25.0 * age + 0.8);
            }
        }
        double share = Minecraft.getInstance().options.screenEffectScale().get(); // Minecraft's own setting for such things
        event.setPitch(event.getPitch() + (float) (share * Math.clamp(nods, -MOST, MOST)));
        event.setRoll(event.getRoll() + (float) (share * Math.clamp(turns, -MOST, MOST)));
    }
}
