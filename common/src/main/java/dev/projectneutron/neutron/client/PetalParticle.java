package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.flora.FaeCherry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;

/** A petal that sails down in slow arcs, turns over and goes out where it lands. */
final class PetalParticle extends TextureSheetParticle {
    private static final int LONGEST = 220;
    private static final double SINKS = 0.028, SWAYS = 0.018;
    private final float phase = random.nextFloat() * 6.28f, way = random.nextFloat() * 6.28f;
    private final float spin = (random.nextFloat() - 0.5f) * 0.12f;

    private PetalParticle(ClientLevel level, double x, double y, double z, SpriteSet looks) {
        super(level, x, y, z);
        pickSprite(looks);
        lifetime = LONGEST;
        quadSize = 0.07f + random.nextFloat() * 0.035f;
        setSize(0.05f, 0.05f);
        yd = -SINKS;
    }

    static void register(RegisterParticleProvidersEvent event) {
        FaeCherry.kinds().values().forEach(kind -> event.registerSpriteSet(kind.petal().get(),
            looks -> (type, level, x, y, z, xSpeed, ySpeed, zSpeed) -> new PetalParticle(level, x, y, z, looks)));
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.PARTICLE_SHEET_OPAQUE;
    }

    @Override
    public void tick() {
        double swing = Math.cos(phase + age * 0.09);
        xd = Math.cos(way) * SWAYS * swing + 0.004;
        zd = Math.sin(way) * SWAYS * swing;
        yd = -SINKS * (0.6 + 0.4 * swing * swing);   // slower at the end of each arc
        oRoll = roll;
        roll += spin;
        xo = x;
        yo = y;
        zo = z;
        if (age++ >= lifetime || onGround) {
            remove();
        } else {
            move(xd, yd, zd);
        }
    }
}
