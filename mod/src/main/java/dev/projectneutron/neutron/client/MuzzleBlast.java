package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.NeutronParticles;
import dev.projectneutron.neutron.sim.GunTuning;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sound.NeutronSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/** Flash, smoke and thunder at the mouth of a gun that has fired, as big as its bore. */
final class MuzzleBlast {
    /** From this bore on, in blocks, a gun throws heavy smoke that rolls and stays. */
    static final float GREAT = 0.3f;
    /** The bore for which the numbers below are written. */
    private static final float WRITTEN_FOR = 0.8f;
    /** It is heard this many blocks away for each block of its bore. */
    private static final float HEARD = 640.0f;
    /** From the first of these to the second its crack goes over into the roll that is all one hears from afar. */
    static final double ROLLS_FROM = 80.0, ONLY_ROLLS = 140.0;
    /** Of the loudest there is: three guns together must not be cut off. */
    private static final float LOUD = 0.7f;
    /** More shots than this in one tick share the smoke and thunder of so many. */
    private static final int WHOLE = 12;
    /** Blocks in a tick. */
    private static final double SPEED_OF_SOUND = 17.0;

    private MuzzleBlast() {}

    /** The share of each if so many guns fire in one tick. */
    static float part(long fired) {
        return Math.min(1.0f, (float) WHOLE / Math.max(1L, fired));
    }

    static void show(ClientLevel level, Vec3 muzzle, Vec3 way, GunTuning.Bore bore, float part) {
        float caliber = bore.caliber();
        if (level.random.nextFloat() < part) {
            thunder(level.random, muzzle, caliber);
        }
        level.addAlwaysVisibleParticle(ParticleTypes.FLASH, true, muzzle.x, muzzle.y, muzzle.z, 0.0, 0.0, 0.0);
        if (caliber >= GREAT) {
            great(level, muzzle, way, caliber / WRITTEN_FOR, part);
            return;
        }
        Impacts.burst(level, ParticleTypes.FLAME, muzzle, way, Impacts.count(level, 24, part), 0.45, 0.1, 1.0f);
        Impacts.burst(level, ParticleTypes.LAVA, muzzle, way, Impacts.count(level, 4, part), 0.2, 0.1, 1.0f);
        Impacts.burst(level, ParticleTypes.LARGE_SMOKE, muzzle, way, Impacts.count(level, 16, part), 0.25, 0.08, 1.0f);
        Impacts.burst(level, ParticleTypes.CAMPFIRE_COSY_SMOKE, muzzle, way, Impacts.count(level, 8, part), 0.12, 0.03, 1.0f);
    }

    private static void great(ClientLevel level, Vec3 muzzle, Vec3 way, float size, float part) {
        RandomSource random = level.random;
        // The ball of fire at the mouth, and the tongue that shoots out of it.
        for (int i = puffs(level, 5, part); i > 0; i--) {
            puff(muzzle.add(aside(random, way, 1.0 * size)), way.scale(0.3 * size), size, 2.4f, 5.0f, 4 + random.nextInt(3), 99);
        }
        for (int i = puffs(level, 34, part); i > 0; i--) {
            double out = random.nextDouble();
            puff(muzzle, way.scale((0.6 + 3.9 * out) * size).add(aside(random, way, (0.34 - 0.18 * out) * size)), size, 1.1f, 3.0f - 1.4f * (float) out, 5 + random.nextInt(5), 99);
        }
        // Smoke: most of it is thrown far out, some goes to all sides, and the rest hangs before the mouth.
        for (int i = puffs(level, 90, part); i > 0; i--) {
            double out = random.nextDouble();
            puff(muzzle, way.scale((0.2 + 3.6 * out) * size).add(aside(random, way, 0.25 * size)), size, 1.3f, 3.0f + 1.8f * random.nextFloat(), 100 + random.nextInt(100), 3 + random.nextInt(5));
        }
        for (int i = puffs(level, 36, part); i > 0; i--) {
            Vec3 side = aside(random, way, 1.0).normalize();
            puff(muzzle, side.scale((0.5 + 0.7 * random.nextDouble()) * size).add(way.scale(0.35 * size)), size, 1.2f, 2.6f + 1.4f * random.nextFloat(), 80 + random.nextInt(80), 2 + random.nextInt(3));
        }
    }

    private static int puffs(ClientLevel level, int all, float part) {
        return Impacts.wanted(Impacts.count(level, all, part));
    }

    /** Somewhere to the side of the bore, not along it. */
    private static Vec3 aside(RandomSource random, Vec3 way, double spread) {
        Vec3 any = new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).scale(spread);
        return any.subtract(way.scale(any.dot(way)));
    }

    private static void puff(Vec3 at, Vec3 speed, float size, float from, float to, int lifetime, int hot) {
        if (Minecraft.getInstance().particleEngine.createParticle(NeutronParticles.GUN_SMOKE.get(), at.x, at.y, at.z, speed.x, speed.y, speed.z) instanceof GunSmoke puff) {
            puff.become(from * size, to * size, lifetime, hot);
        }
    }

    // --- Thunder ---

    /** Minecraft lets a sound fade out over a few blocks, so how loud it is here is worked out by ourselves. */
    private static void thunder(RandomSource random, Vec3 muzzle, float caliber) {
        double distance = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceTo(muzzle);
        double loud = LOUD * (1.0 - distance / (HEARD * caliber)), far = caliber >= GREAT ? far(distance) : 0.0;
        // Several guns of one battery are not one sound played over itself.
        float pitch = (caliber >= GREAT ? 1.0f : 1.45f) * (0.96f + 0.08f * random.nextFloat());
        sound(NativeSimBridge.SOUND_LEVIATHAN_CANNON, muzzle, loud * (1.0 - far), pitch, late(distance));
        sound(NativeSimBridge.SOUND_LEVIATHAN_DISTANT, muzzle, loud * far, pitch, late(distance));
    }

    private static void sound(int id, Vec3 at, double loud, float pitch, int late) {
        SoundEvent sound = NeutronSounds.bySoundId(id);
        if (sound != null && loud > 0.01) {
            Minecraft.getInstance().getSoundManager().playDelayed(new SimpleSoundInstance(
                sound.getLocation(), SoundSource.BLOCKS, (float) loud, pitch, SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.NONE, at.x, at.y, at.z, false
            ), late);
        }
    }

    /** How much of the sound is the roll from afar. */
    static double far(double distance) {
        return Mth.clamp((distance - ROLLS_FROM) / (ONLY_ROLLS - ROLLS_FROM), 0.0, 1.0);
    }

    static int late(double distance) {
        return (int) (distance / SPEED_OF_SOUND);
    }
}
