package dev.projectneutron.neutron.client;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

import java.util.ArrayList;
import java.util.List;

/** The blow of a great shot in the view of whoever stands near, and with it that on a shield, see {@link ShieldBlows}. It moves the picture alone, never where one aims, and obeys the setting for distortion effects. */
final class CameraShake {
    /** Degrees right beside a shot of strength 1, and the blocks after which half of that is left. */
    private static final double MOST = 1.6, HALF = 30.0;
    private static final double FADES = 0.84, NOTHING = 0.02;

    private record Blow(int due, double degrees) {}

    private static final List<Blow> COMING = new ArrayList<>();
    private static int ticks;
    private static double before, now;

    private CameraShake() {}

    /** @param late ticks until it arrives, together with the sound */
    static void add(float strength, double distance, int late) {
        double degrees = degrees(strength, distance);
        if (degrees > NOTHING) {
            COMING.add(new Blow(ticks + late, degrees));
        }
    }

    static double degrees(float strength, double distance) {
        return MOST * strength / (1.0 + distance / HALF);
    }

    static void onTick(ClientTickEvent.Post event) {
        if (!Minecraft.getInstance().isPaused()) {
            tick();
        }
    }

    static void tick() {
        ticks++;
        before = now;
        now = now * FADES < NOTHING ? 0.0 : now * FADES;
        COMING.removeIf(blow -> {
            if (blow.due > ticks) {
                return false;
            }
            now = Math.min(MOST, Math.hypot(now, blow.degrees));      // two at once are not twice as bad
            return true;
        });
    }

    static void onAngles(ViewportEvent.ComputeCameraAngles event) {
        double partial = event.getPartialTick(), degrees = together(Mth.lerp(partial, before, now), ShieldBlows.degrees(ShieldDomes.now())) * Minecraft.getInstance().options.screenEffectScale().get();
        if (degrees > 0.0) {
            double at = ticks + partial;
            event.setPitch((float) (event.getPitch() + degrees * Math.sin(at * 2.1)));
            event.setYaw((float) (event.getYaw() + 0.4 * degrees * Math.sin(at * 1.7 + 2.0)));
            event.setRoll((float) (event.getRoll() + 0.7 * degrees * Math.sin(at * 2.6 + 1.0)));
        }
    }

    /** A gun and a hit on the shield at once are not twice as bad either. */
    static double together(double guns, double shields) {
        return Math.min(MOST, Math.hypot(guns, shields));
    }

    static double now() {
        return now;
    }

    /** The world it came from is gone. */
    static void forget() {
        COMING.clear();
        ShieldBlows.forget();
        before = now = 0.0;
    }
}
