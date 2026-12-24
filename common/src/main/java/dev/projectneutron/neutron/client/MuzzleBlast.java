package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.NeutronParticles;
import dev.projectneutron.neutron.compat.ShaderPacks;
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
import net.minecraft.util.RandomSource;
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
    /** So many shots of one tick are heard and shake the picture, and more than this share the smoke of so many. */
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

    /**
     * How much of its smoke each shot of one tick makes. Only shots felt at least half as much count against it: so guns of one battery share
     * alike, and a crowd of small or distant ones takes nothing from a great gun near by.
     *
     * @param felt the strongest first
     */
    static float part(double[] felt, int shot) {
        int against = shot + 1;
        while (against < felt.length && felt[against] >= felt[shot] / 2.0) {
            against++;
        }
        return Math.min(1.0f, (float) WHOLE / against);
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
            show(level, muzzle(shot), shot.speed().normalize(), GunTuning.bore(shot.gun()), part(felt, i), isHeard(felt[i], i));
        }
    }

    private static double felt(NeutronFlightsPayload.Round shot, Vec3 eye) {
        return felt(GunTuning.bore(shot.gun()), muzzle(shot).distanceTo(eye));
    }

    private static Vec3 muzzle(NeutronFlightsPayload.Round shot) {
        return shot.at().add(shot.speed().normalize().scale(ShellRenderer.BARREL));
    }

    /** False for a missile, for a round that flies already, and for a make of gun that is not known here. */
    static boolean isShot(NeutronFlightsPayload.Round round) {
        return !round.isMissile() && round.reason() == NeutronFlightsPayload.LAUNCHED && GunTuning.bore(round.gun()).strength() > 0.0f;
    }

    private static void show(ClientLevel level, Vec3 muzzle, Vec3 way, GunTuning.Bore bore, float part, boolean heard) {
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
        blast(level, muzzle, way, strength, part);
        GunSmoke.flash(muzzle.add(way.scale(8.0 * strength)), 22.0 * strength, level.getGameTime());
    }

    /** So far away, in blocks, a shot of strength 1 lights what one sees. */
    private static final double LIGHTS = 160.0;

    /**
     * One kind of piece in the blast, for strength 1. Lengths, speeds and sizes go with the strength. `least` and `more`: at least so much, and up to
     * so much more by chance.
     *
     * @param count  so many of them
     * @param ahead  blocks before the mouth where it is born; the farther out, the smaller it is
     * @param along  blocks a tick along the bore
     * @param aside  blocks a tick to the side, as a spread around 0; for a ring, at least that
     * @param born   size at birth, from the middle to the edge, and `grown`: at the end
     * @param life   ticks
     * @param cools  ticks until fire has become smoke; {@link GunSmoke#FIRE}: it goes out as fire, {@link GunSmoke#CORE}: as the white heart of it
     */
    private record Piece(int count, Range ahead, Range along, Range aside, boolean ring, float born, Range grown, Range life, Range cools) {}

    private record Range(double least, double more) {
        double at(double share) {
            return least + more * share;
        }

        double any(RandomSource random) {
            return at(random.nextDouble());
        }
    }

    private static final Range NONE = new Range(0, 0), FIRE = new Range(GunSmoke.FIRE, 0), CORE = new Range(GunSmoke.CORE, 0);
    /** What all have in common, brake, rise and roll, stands in {@link GunSmoke}. */
    private static final List<Piece> BLAST = List.of(
        new Piece(26, new Range(0, 17), new Range(0.3, 0.5), new Range(0.1, 0), false, 1.8f, new Range(2.4, 0.8), new Range(4, 3), CORE),        // the white heart of the fire
        new Piece(56, new Range(0, 22), new Range(0.3, 0.5), new Range(0.3, 0), false, 2.0f, new Range(3.2, 1.8), new Range(6, 5), FIRE),       // the tongue around it, three to four barrels wide out
        new Piece(12, NONE, new Range(0.3, 0.3), new Range(0.5, 0), false, 3.4f, new Range(6.0, 1.5), new Range(3, 3), CORE),                    // the white ball at the mouth
        new Piece(26, NONE, new Range(0.3, 0.6), new Range(0.8, 0), false, 3.0f, new Range(5.5, 2.0), new Range(5, 4), FIRE),                    // the fire around it, three barrels wide
        new Piece(24, NONE, new Range(0.2, 0.3), new Range(1.4, 1.2), true, 1.6f, new Range(2.6, 1.0), new Range(4, 4), FIRE),                   // jets to all sides
        new Piece(100, NONE, new Range(0.2, 3.8), new Range(0.3, 0), false, 1.6f, new Range(4.2, 2.4), new Range(150, 130), new Range(4, 6)),    // smoke that is thrown far out
        new Piece(44, NONE, new Range(0.35, 0), new Range(0.6, 0.9), true, 1.5f, new Range(3.8, 1.8), new Range(130, 110), new Range(3, 4))      // and to all sides
    );
    static final int TONGUE = 1, BALL = 3, SMOKE_AHEAD = 5;
    /** So much smaller is what is born farthest out. */
    private static final double TAPERS = 0.4;

    /** So many blocks before the mouth the farthest piece of this kind ends, at strength 1. */
    static double reach(int kind) {
        Piece piece = BLAST.get(kind);
        return piece.ahead.at(1.0) + GunSmoke.way(piece.along.at(1.0), (int) piece.life.at(1.0)) + piece.grown.at(1.0) * (piece.ahead.more > 0 ? 1.0 - TAPERS : 1.0);
    }

    /** So many blocks wide this kind is in the end, at strength 1. */
    static double breadth(int kind) {
        Piece piece = BLAST.get(kind);
        return 2.0 * (GunSmoke.way(piece.aside.at(0.5), (int) piece.life.at(0.5)) + piece.grown.at(0.5));
    }

    /** Longer than this, in ticks, only smoke lives, and that of a weaker shot is gone sooner. */
    private static final int SMOKE = 20;

    private static void blast(ClientLevel level, Vec3 muzzle, Vec3 way, float strength, float part) {
        RandomSource random = level.random;
        Vec3 sky = sky(level), sun = sun(level);
        for (Piece piece : BLAST) {
            for (int i = puffs(level, piece.count, part * Math.min(1.0f, 0.25f + 0.75f * strength)); i > 0; i--) {
                double out = random.nextDouble(), life = piece.life.any(random);
                float size = strength * (piece.ahead.more > 0 ? 1.0f - (float) (TAPERS * out) : 1.0f);
                Vec3 side = aside(random, way);
                Vec3 speed = way.scale(piece.along.any(random)).add((piece.ring ? side.normalize() : side).scale(piece.aside.any(random)));
                Vec3 at = muzzle.add(way.scale(piece.ahead.at(out) * strength));
                if (!(Minecraft.getInstance().particleEngine.createParticle(NeutronParticles.GUN_SMOKE.get(), at.x, at.y, at.z, speed.x * strength, speed.y * strength, speed.z * strength) instanceof GunSmoke puff)) {
                    continue;
                }
                puff.become(piece.born * size, (float) piece.grown.any(random) * size, (int) (life > SMOKE ? life * Math.min(1.0f, 0.3f + 0.7f * strength) : life), (int) piece.cools.any(random),
                    sky.scale(1.0 + 0.3 * side.normalize().dot(sun)));      // the side of the cloud towards the sun is lighter
            }
        }
    }

    /** What the sky adds to the grey of smoke: nothing by day, the colour of the sunrise when there is one. A shader pack does that by itself. */
    private static Vec3 sky(ClientLevel level) {
        float[] glow = level.effects().getSunriseColor(level.getTimeOfDay(1.0f), 1.0f);
        return glow == null || ShaderPacks.inUse() ? new Vec3(1.0, 1.0, 1.0) : new Vec3(1.0, 1.0, 1.0).lerp(new Vec3(0.4 + glow[0], 0.4 + glow[1], 0.4 + glow[2]), 0.6 * glow[3]);
    }

    /** The way to the sun, or away from the moon at night. */
    private static Vec3 sun(ClientLevel level) {
        double turn = level.getSunAngle(1.0f);
        return new Vec3(-Math.sin(turn), Math.cos(turn), 0.0);
    }

    private static int puffs(ClientLevel level, int all, float part) {
        return Impacts.wanted(Impacts.count(level, all, part));
    }

    /** Somewhere to the side of the bore, not along it, about one block away. */
    private static Vec3 aside(RandomSource random, Vec3 way) {
        Vec3 any = new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
        return any.subtract(way.scale(any.dot(way)));
    }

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
