package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.client.effect.Effects;
import dev.projectneutron.neutron.net.NeutronCloudsPayload;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.sim.GunTuning;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sound.NeutronSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;

/**
 * Fire, smoke, thunder and shake of a gun that has fired. All of it follows one number, the strength of the shot: 1 for a bore of
 * 800 mm, and less for a smaller gun.
 */
final class MuzzleBlast {
    /** From this bore on, in blocks, a gun sounds like a great one. */
    static final float GREAT = 0.3f;
    /** From the first of these to the second the near sound of a great gun goes over into the one from afar. */
    static final double ONLY_NEAR = 64.0, ONLY_FAR = 120.0;
    /** So many shots of one tick are heard and shake the picture. */
    private static final int WHOLE = 12;
    /** Blocks in a tick, which are 343 in a second. */
    private static final double SPEED_OF_SOUND = 17.15;

    private MuzzleBlast() {}

    /** How much of a shot reaches the viewer: its strength, less with the distance, and nothing where it is not heard. */
    static double felt(GunTuning.Bore bore, double distance) {
        return bore.strength() * loud(bore, distance);
    }

    /** Whether the shot that is felt so much is one of those that are heard: near and strong ones come first, others only if there is room. */
    static boolean isHeard(double felt, int stronger) {
        return felt > 0.0 && stronger < WHOLE;
    }

    /** All shots of one tick. */
    static void show(ClientLevel level, List<NeutronFlightsPayload.Round> shots) {
        if (shots.isEmpty()) {
            return;
        }
        Vec3 eye = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        List<NeutronFlightsPayload.Round> sorted = shots.stream().sorted(Comparator.comparingDouble(shot -> -felt(shot, eye))).toList();
        double[] felt = sorted.stream().mapToDouble(shot -> felt(shot, eye)).toArray();
        for (int i = 0; i < felt.length; i++) {
            NeutronFlightsPayload.Round shot = sorted.get(i);
            show(level, shot.muzzle(), GunTuning.bore(shot.gun()), isHeard(felt[i], i));
        }
        // Not by distance: where not all find room, every player has to lose the same ones.
        shots.stream().sorted(Comparator.<NeutronFlightsPayload.Round>comparingDouble(shot -> -GunTuning.bore(shot.gun()).strength()).thenComparingInt(shot -> -shot.id())).forEach(shot ->
            Effects.burst(level, Effects.MUZZLE_BLAST, shot.muzzle(), shot.speed().normalize(), GunTuning.bore(shot.gun()).strength(), shot.id()));
    }

    private static double felt(NeutronFlightsPayload.Round shot, Vec3 eye) {
        return felt(GunTuning.bore(shot.gun()), shot.muzzle().distanceTo(eye));
    }

    /** Smoke that was there before we came: no flash, no thunder. */
    static void showOld(NeutronCloudsPayload payload) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level != null) {
            for (NeutronCloudsPayload.Cloud cloud : payload.clouds()) {
                Effects.old(level, Effects.MUZZLE_BLAST, cloud.at(), cloud.way(), GunTuning.bore(cloud.gun()).strength(), cloud.seed(), cloud.age());
            }
        }
    }

    /** False for a missile, for a round that flies already, and for a make of gun that is not known here. */
    static boolean isShot(NeutronFlightsPayload.Round round) {
        return !round.isMissile() && round.reason() == NeutronFlightsPayload.LAUNCHED && GunTuning.bore(round.gun()).strength() > 0.0f;
    }

    private static void show(ClientLevel level, Vec3 muzzle, GunTuning.Bore bore, boolean heard) {
        float strength = bore.strength();
        double distance = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceTo(muzzle);
        if (heard) {
            thunder(muzzle, distance, bore);
            CameraShake.add(strength, distance, late(distance));
        }
        int lit = Math.round(2.0f * strength);      // ticks; none for a small gun
        if (lit > 0 && distance < LIGHTS * strength) {
            level.setSkyFlashTime(lit);      // as lightning does, so that barrel, deck and smoke are lit
        }
    }

    /** So far away, in blocks, a shot of strength 1 lights what one sees. */
    private static final double LIGHTS = 160.0;

    // --- Thunder ---

    /**
     * Minecraft lets a sound fade out over a few blocks, so how loud it is here is worked out by ourselves. Several guns of one battery are not made
     * one: their own sounds add up to the salvo.
     */
    private static void thunder(Vec3 muzzle, double distance, GunTuning.Bore bore) {
        double loud = loud(bore, distance);
        int late = late(distance);
        if (bore.caliber() < GREAT) {
            sound(NeutronSounds.bySoundId(NativeSimBridge.SOUND_LEVIATHAN_CANNON), muzzle, 0.7 * loud, 1.45f, late);
            return;
        }
        double turn = Math.PI / 2.0 * far(distance);
        sound(NeutronSounds.GREAT_GUN_NEAR.get(), muzzle, loud * Math.cos(turn), 1.0f, late);
        sound(NeutronSounds.GREAT_GUN_FAR.get(), muzzle, loud * Math.sin(turn), 1.0f, late);
    }

    private static void sound(@Nullable SoundEvent sound, Vec3 at, double loud, float pitch, int late) {
        if (sound != null && loud > 0.01) {
            Minecraft.getInstance().getSoundManager().playDelayed(new SimpleSoundInstance(
                sound.getLocation(), SoundSource.BLOCKS, (float) loud, pitch, SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.NONE, at.x, at.y, at.z, false
            ), late);
        }
    }

    /** 1 at the gun, and 0 from where nobody is told of the shot any more, so no sound breaks off. */
    static double loud(GunTuning.Bore bore, double distance) {
        return Math.max(0.0, 1.0 - distance / bore.heard());
    }

    /** How far the near sound has gone over into the far one: 0 not yet, 1 altogether. It begins and ends softly. */
    static double far(double distance) {
        return (1.0 - Math.cos(Math.PI * Mth.clamp((distance - ONLY_NEAR) / (ONLY_FAR - ONLY_NEAR), 0.0, 1.0))) / 2.0;
    }

    static int late(double distance) {
        return (int) Math.round(distance / SPEED_OF_SOUND);
    }
}
