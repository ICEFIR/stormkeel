package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.NeutronParticles;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;

/**
 * A puff from the mouth of a great gun: it is born as fire, cools to dark smoke, is braked hard by the air, swells, rolls
 * and rises, and falls apart into single squares at the end. It has no half clear pixels, so puffs need no order.
 */
final class GunSmoke extends TextureSheetParticle {
    /** As drawn by {@code scripts/gun_smoke.py}: for each step of falling apart, one after the other, so many shapes. */
    static final int SHAPES = 3, STEPS = 7;
    private static final float WHOLE_FOR = 0.55f;
    private static final double BRAKE = 0.87, RISES = 0.035;

    private final SpriteSet looks;
    private final int shape = random.nextInt(SHAPES);
    private final boolean mirrored = random.nextBoolean();
    private final float shade = 0.8f + 0.4f * random.nextFloat(), phase = random.nextFloat() * Mth.TWO_PI;
    private float from = 0.8f, to = 2.0f;
    private int hot = 4;

    private GunSmoke(ClientLevel level, double x, double y, double z, double xSpeed, double ySpeed, double zSpeed, SpriteSet looks) {
        super(level, x, y, z);
        this.looks = looks;
        setParticleSpeed(xSpeed, ySpeed, zSpeed);
        hasPhysics = false; // hundreds of them are never asked about blocks
        become(from, to, 100, hot);
    }

    static void register(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(NeutronParticles.GUN_SMOKE.get(), looks -> (type, level, x, y, z, xSpeed, ySpeed, zSpeed) -> new GunSmoke(level, x, y, z, xSpeed, ySpeed, zSpeed, looks));
    }

    /** @param from its first size and {@code to} its last, from the middle to the edge; {@code hot}: ticks until it has cooled */
    void become(float from, float to, int lifetime, int hot) {
        this.from = from;
        this.to = to;
        this.lifetime = lifetime;
        this.hot = hot;
        look();
    }

    @Override
    public void tick() {
        xo = x;
        yo = y;
        zo = z;
        if (++age >= lifetime) {
            remove();
            return;
        }
        double rolls = 0.03 * Math.min(1.0, age / 20.0), turn = phase + age * 0.11;
        move(xd + Math.cos(turn) * rolls, yd + Math.sin(turn) * rolls + RISES * Math.min(1.0, age / 40.0), zd + Math.sin(turn) * rolls);
        xd *= BRAKE;
        yd *= BRAKE;
        zd *= BRAKE;
        look();
    }

    private void look() {
        quadSize = size(age);
        setSpriteAt(step(age, lifetime));
        float cooled = Math.min(1.0f, (float) age / Math.min(hot, lifetime));
        float grey = shade * Mth.lerp(Math.min(1.0f, age / 70.0f), 0.3f, 0.62f);
        if (cooled < 0.5f) {
            setColor(1.0f, Mth.lerp(cooled * 2.0f, 0.96f, 0.6f), Mth.lerp(cooled * 2.0f, 0.78f, 0.16f));
        } else {
            float late = cooled * 2.0f - 1.0f;
            boolean fire = hot > lifetime;  // goes out as fire, not as smoke
            setColor(Mth.lerp(late, 1.0f, fire ? 0.85f : grey), Mth.lerp(late, 0.6f, fire ? 0.25f : grey * 0.97f), Mth.lerp(late, 0.16f, fire ? 0.05f : grey * 0.93f));
        }
    }

    private float size(float at) {
        return Mth.lerp(1.0f - (float) Math.exp(-at / (lifetime * 0.18f)), from, to);
    }

    @Override
    public float getQuadSize(float partial) {
        return size(Math.max(0.0f, age - 1 + partial));
    }

    static int step(int age, int lifetime) {
        float left = ((float) age / lifetime - WHOLE_FOR) / (1.0f - WHOLE_FOR);
        return Mth.clamp((int) Math.ceil(left * (STEPS - 1)), 0, STEPS - 1);
    }

    private void setSpriteAt(int step) {
        setSprite(looks.get(step * SHAPES + shape, SHAPES * STEPS - 1));
    }

    @Override
    protected int getLightColor(float partial) {
        return age < hot ? LightTexture.FULL_BRIGHT : super.getLightColor(partial);
    }

    @Override
    protected float getU0() {
        return mirrored ? super.getU1() : super.getU0();
    }

    @Override
    protected float getU1() {
        return mirrored ? super.getU0() : super.getU1();
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.PARTICLE_SHEET_OPAQUE;
    }
}
