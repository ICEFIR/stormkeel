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
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Flash, smoke and thunder at the mouth of a gun that has fired, as big as its bore. */
final class MuzzleBlast {
    /** From this bore on, in blocks, a gun throws heavy smoke that rolls and stays. */
    static final float GREAT = 0.3f;
    /** The bore for which the numbers below are written. */
    private static final float WRITTEN_FOR = 0.8f;
    /** It is heard this many blocks away for each block of its bore. */
    private static final float HEARD = 640.0f;
    /** From the first of these to the second the near sound of a great gun goes over into the one from afar. */
    static final double ONLY_NEAR = 64.0, ONLY_FAR = 120.0;
    /** More shots than this in one tick share the smoke and thunder of so many. */
    private static final int WHOLE = 12;
    /** Blocks in a tick, which are 343 in a second. */
    private static final double SPEED_OF_SOUND = 17.15;

    private MuzzleBlast() {}

    /** The share of each if so many guns fire in one tick. */
    static float part(long fired) {
        return Math.min(1.0f, (float) WHOLE / Math.max(1L, fired));
    }

    static void show(ClientLevel level, Vec3 muzzle, Vec3 way, GunTuning.Bore bore, float part) {
        float caliber = bore.caliber();
        if (level.random.nextFloat() < part) {
            thunder(muzzle, caliber);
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

    /**
     * One kind of piece in the blast of a great gun, for a bore of {@link #WRITTEN_FOR}; lengths and speeds grow with the bore. `least` and `more`:
     * at least so much, and up to so much more by chance.
     *
     * @param count  so many of them
     * @param along  blocks a tick along the bore
     * @param aside  blocks a tick to the side, as a spread around 0; for a ring, at least that
     * @param born   size at birth, from the middle to the edge, and `grown`: at the end
     * @param life   ticks
     * @param cools  ticks until fire has become smoke; {@link #NEVER}: it goes out as fire
     */
    private record Piece(int count, Range along, Range aside, boolean ring, float born, Range grown, Range life, Range cools) {}

    private record Range(double least, double more) {
        double any(RandomSource random) {
            return least + more * random.nextDouble();
        }
    }

    private static final Range NEVER = new Range(1000, 0);
    /** What all have in common, brake, rise and roll, stands in {@link GunSmoke}. */
    private static final List<Piece> GREAT_BLAST = List.of(
        new Piece(5, new Range(0.3, 0), new Range(0.15, 0), false, 2.4f, new Range(5.0, 0), new Range(4, 3), NEVER),               // the ball of fire at the mouth
        new Piece(34, new Range(0.6, 3.9), new Range(0.24, 0), false, 1.1f, new Range(1.6, 1.4), new Range(5, 5), NEVER),          // the tongue that shoots out of it
        new Piece(90, new Range(0.2, 3.6), new Range(0.25, 0), false, 1.3f, new Range(3.0, 1.8), new Range(100, 100), new Range(3, 5)),   // smoke that is thrown far out
        new Piece(36, new Range(0.35, 0), new Range(0.5, 0.7), true, 1.2f, new Range(2.6, 1.4), new Range(80, 80), new Range(2, 3))       // and to all sides
    );

    private static void great(ClientLevel level, Vec3 muzzle, Vec3 way, float size, float part) {
        RandomSource random = level.random;
        for (Piece piece : GREAT_BLAST) {
            for (int i = puffs(level, piece.count, part); i > 0; i--) {
                Vec3 side = aside(random, way);
                side = (piece.ring ? side.normalize() : side).scale(piece.aside.any(random));
                puff(muzzle, way.scale(piece.along.any(random)).add(side).scale(size), size, piece.born, (float) piece.grown.any(random), (int) piece.life.any(random), (int) piece.cools.any(random));
            }
        }
    }

    private static int puffs(ClientLevel level, int all, float part) {
        return Impacts.wanted(Impacts.count(level, all, part));
    }

    /** Somewhere to the side of the bore, not along it, about one block away. */
    private static Vec3 aside(RandomSource random, Vec3 way) {
        Vec3 any = new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
        return any.subtract(way.scale(any.dot(way)));
    }

    private static void puff(Vec3 at, Vec3 speed, float size, float from, float to, int lifetime, int hot) {
        if (Minecraft.getInstance().particleEngine.createParticle(NeutronParticles.GUN_SMOKE.get(), at.x, at.y, at.z, speed.x, speed.y, speed.z) instanceof GunSmoke puff) {
            puff.become(from * size, to * size, lifetime, hot);
        }
    }

    // --- Thunder ---

    /**
     * Minecraft lets a sound fade out over a few blocks, so how loud it is here is worked out by ourselves. Several guns of one battery are not made
     * one: their own sounds add up to the salvo.
     */
    private static void thunder(Vec3 muzzle, float caliber) {
        double distance = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceTo(muzzle);
        double loud = 1.0 - distance / (HEARD * caliber);
        int late = late(distance);
        if (caliber < GREAT) {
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

    /** How far the near sound has gone over into the far one: 0 not yet, 1 altogether. It begins and ends softly. */
    static double far(double distance) {
        return (1.0 - Math.cos(Math.PI * Mth.clamp((distance - ONLY_NEAR) / (ONLY_FAR - ONLY_NEAR), 0.0, 1.0))) / 2.0;
    }

    static int late(double distance) {
        return (int) Math.round(distance / SPEED_OF_SOUND);
    }
}
