package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.NeutronParticles;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sound.NeutronSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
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
    /** From here on only the roll of it arrives. */
    static final double FAR = 120.0;
    /** More shots than this in one tick share the smoke and thunder of so many. */
    private static final int WHOLE = 12;
    /** Blocks in a tick. */
    private static final double SPEED_OF_SOUND = 17.0;

    private MuzzleBlast() {}

    /** The share of each if so many guns fire in one tick. */
    static float part(long fired) {
        return Math.min(1.0f, (float) WHOLE / Math.max(1L, fired));
    }

    static void show(ClientLevel level, Vec3 muzzle, Vec3 way, float caliber, float part) {
        if (level.random.nextFloat() < part) {
            thunder(level, muzzle, caliber);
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
            puff(muzzle.add(aside(random, way, 0.6 * size)), way.scale(0.15 * size), size, 1.6f, 3.4f, 4 + random.nextInt(3), 99);
        }
        for (int i = puffs(level, 26, part); i > 0; i--) {
            double out = random.nextDouble();
            puff(muzzle, way.scale((0.4 + 2.4 * out) * size).add(aside(random, way, (0.22 - 0.12 * out) * size)), size, 0.7f, 1.9f - 0.9f * (float) out, 5 + random.nextInt(5), 99);
        }
        // Smoke: most of it is thrown far out, some goes to all sides, and the rest hangs before the mouth.
        for (int i = puffs(level, 60, part); i > 0; i--) {
            double out = random.nextDouble();
            puff(muzzle, way.scale((0.15 + 2.1 * out) * size).add(aside(random, way, 0.16 * size)), size, 0.9f, 2.0f + random.nextFloat(), 90 + random.nextInt(90), 3 + random.nextInt(5));
        }
        for (int i = puffs(level, 26, part); i > 0; i--) {
            Vec3 side = aside(random, way, 1.0).normalize();
            puff(muzzle, side.scale((0.35 + 0.4 * random.nextDouble()) * size).add(way.scale(0.25 * size)), size, 0.8f, 1.7f + random.nextFloat(), 70 + random.nextInt(70), 2 + random.nextInt(3));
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

    private static void thunder(ClientLevel level, Vec3 muzzle, float caliber) {
        Minecraft mc = Minecraft.getInstance();
        double distance = mc.gameRenderer.getMainCamera().getPosition().distanceTo(muzzle);
        SoundEvent sound = NeutronSounds.bySoundId(soundAt(distance, caliber));
        if (sound == null || distance > HEARD * caliber) {
            return;
        }
        // Several guns of one battery are not one sound played over itself.
        float pitch = (caliber >= GREAT ? 1.0f : 1.45f) * (0.96f + 0.08f * level.random.nextFloat());
        mc.getSoundManager().playDelayed(new SimpleSoundInstance(
            sound, SoundSource.BLOCKS, volume(caliber), pitch, RandomSource.create(level.random.nextLong()), muzzle.x, muzzle.y, muzzle.z
        ), late(distance));
    }

    static int soundAt(double distance, float caliber) {
        return caliber >= GREAT && distance > FAR ? NativeSimBridge.SOUND_LEVIATHAN_DISTANT : NativeSimBridge.SOUND_LEVIATHAN_CANNON;
    }

    /** The game lets a sound of volume 1 fade out over 16 blocks, and a louder one that much farther. */
    static float volume(float caliber) {
        return HEARD * caliber / 16.0f;
    }

    static int late(double distance) {
        return (int) (distance / SPEED_OF_SOUND);
    }
}
