package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.net.NeutronFlightsPayload.Hit;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sound.NeutronSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** What a shell throws up where it meets a block: pieces and dust of that block, and sparks if it is hard. */
final class Impacts {
    /** More hits than this in one tick share the particles and sounds of so many. */
    private static final int WHOLE = 24;

    /** They wait for the next tick, when the shell itself gets there. */
    private static final List<Hit> NEXT = new ArrayList<>();

    private Impacts() {}

    static void clear() {
        NEXT.clear();
    }

    static int waiting() {
        return NEXT.size();
    }

    static void add(List<Hit> hits) {
        NEXT.addAll(hits);
    }

    static void show(ClientLevel level) {
        float part = Math.min(1.0f, (float) WHOLE / Math.max(1, NEXT.size()));
        for (Hit hit : NEXT) {
            Vec3 drawn = hit.ship() == Ships.GROUND ? null : Ships.get().drawnAt(level, hit.ship(), hit.aboard());
            show(level, drawn == null ? hit : new Hit(hit.how(), drawn, hit.way(), hit.block()), part);
        }
        NEXT.clear();
    }

    private static void show(ClientLevel level, Hit hit, float part) {
        BlockState block = Block.stateById(hit.block());
        if (block.isAir()) {
            return; // a number that this client does not know
        }
        boolean heard = level.random.nextFloat() < part;
        ParticleOptions pieces = new BlockParticleOption(ParticleTypes.BLOCK, block);
        boolean sparks = block.is(BlockTags.MINEABLE_WITH_PICKAXE);
        Vec3 back = hit.way().scale(-1.0);
        Vec3 before = hit.at().add(back.scale(0.2)); // in the block itself it is dark, and so would be what starts there
        Consumer<Particle> dust = dustOf(block.getMapColor(level, BlockPos.containing(hit.at())).col, level.random);
        switch (hit.how()) {
            case NeutronFlightsPayload.BROKE -> {
                burst(level, pieces, before, back, count(level, 24, part), 0.35, 0.09, 1.0f);
                burst(level, pieces, hit.at().add(hit.way()), hit.way(), count(level, 30, part), 0.6, 0.1, 1.2f); // out at the other side
                burst(level, ParticleTypes.POOF, before, back, count(level, 14, part), 0.22, 0.07, 1.1f, dust);
                burst(level, ParticleTypes.POOF, hit.at().add(hit.way()), hit.way(), count(level, 16, part), 0.32, 0.08, 1.3f, dust);
                if (sparks) {
                    burst(level, ParticleTypes.ELECTRIC_SPARK, before, back, count(level, 10, part), 0.5, 0.12, 1.0f);
                }
            }
            case NeutronFlightsPayload.GLANCED -> {
                burst(level, ParticleTypes.ELECTRIC_SPARK, hit.at(), hit.way(), count(level, 36, part), 1.1, 0.12, 1.2f);
                burst(level, ParticleTypes.SMALL_FLAME, hit.at(), hit.way(), count(level, 14, part), 0.7, 0.07, 1.5f, Impacts::brief);
                if (heard) {
                    sound(level, hit.at(), NeutronSounds.bySoundId(NativeSimBridge.SOUND_ARMOR_RICOCHET), 1.0f);
                }
            }
            default -> {
                burst(level, pieces, before, back, count(level, 30, part), 0.35, 0.12, 1.0f);
                burst(level, ParticleTypes.POOF, before, back, count(level, 18, part), 0.24, 0.1, 1.2f, dust);
                if (sparks) {
                    burst(level, ParticleTypes.ELECTRIC_SPARK, before, back, count(level, 30, part), 0.6, 0.22, 1.2f);
                    burst(level, ParticleTypes.SMALL_FLAME, before, back, count(level, 12, part), 0.35, 0.12, 1.5f, Impacts::brief);
                }
                // A block that breaks is heard anyway.
                if (heard) {
                    sound(level, hit.at(), block.getSoundType(level, BlockPos.containing(hit.at()), null).getBreakSound(), 0.6f);
                }
            }
        }
    }

    /** Dust in the colour of the block, each puff a little lighter or darker, and gone within a second. */
    private static Consumer<Particle> dustOf(int color, RandomSource random) {
        return puff -> {
            float light = 0.9f + 0.5f * random.nextFloat();
            puff.setColor(tone(color >> 16, light), tone(color >> 8, light), tone(color, light));
            puff.setLifetime(6 + random.nextInt(10));
        };
    }

    private static float tone(int channel, float light) {
        return Math.min(1.0f, (channel & 0xFF) / 255.0f * light);
    }

    /** A flame thrown off by a hit is out again at once; it does not hang in the air like that of a torch. */
    private static void brief(Particle flame) {
        flame.setLifetime(3 + (int) (Math.random() * 5));
    }

    /** On average this share of so many. */
    static int count(ClientLevel level, int all, float part) {
        return (int) (all * part + level.random.nextFloat());
    }

    private static void sound(ClientLevel level, Vec3 at, SoundEvent sound, float pitch) {
        if (sound != null) {
            level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.BLOCKS, 2.0f, pitch, false);
        }
    }

    /** So many of them, as the player has set it. */
    static int wanted(int count) {
        return switch (Minecraft.getInstance().options.particles().get()) {
            case ALL -> count;
            case DECREASED -> (count + 1) / 2;
            case MINIMAL -> (count + 3) / 4;
        };
    }

    static void burst(ClientLevel level, ParticleOptions kind, Vec3 at, Vec3 way, int count, double speed, double spread, float size) {
        burst(level, kind, at, way, count, speed, spread, size, particle -> {});
    }

    /**
     * Particles that fly off in one direction, in blocks per tick, all with another speed and a little to the side. Most
     * kinds make something of their own of the speed they are born with, so it is set once more.
     */
    private static void burst(ClientLevel level, ParticleOptions kind, Vec3 at, Vec3 way, int count, double speed, double spread, float size,
            Consumer<Particle> finish) {
        Minecraft mc = Minecraft.getInstance();
        RandomSource random = level.random;
        for (int i = wanted(count); i > 0; i--) {
            Vec3 v = way.scale(speed * random.nextDouble()).add(random.nextGaussian() * spread, random.nextGaussian() * spread, random.nextGaussian() * spread);
            Particle particle = mc.particleEngine.createParticle(kind, at.x, at.y, at.z, v.x, v.y, v.z);
            if (particle != null) {
                particle.setParticleSpeed(v.x, v.y, v.z);
                particle.scale(size);
                finish.accept(particle);
            }
        }
    }
}
