package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.NeutronParticles;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;

/**
 * A puff from the mouth of a great gun: it is born as fire, cools to dark smoke, is braked hard by the air, swells, rolls
 * and rises, and falls apart into single squares at the end. It has no half clear pixels, so puffs need no order.
 */
final class GunSmoke extends TextureSheetParticle {
    /** As drawn by {@code scripts/gun_smoke.py}: for each step of falling apart, one after the other, so many shapes. */
    static final int SHAPES = 3, STEPS = 7;
    /** For {@code hot}: it never becomes smoke but goes out as fire, or as the white heart of it. */
    static final int FIRE = 1000, CORE = 2000;
    /** Grey of the smoke when it is born and when it is old, before the tint, and how warm it is. */
    private static final float DARK = 0.46f, LIGHT = 0.7f;
    private static final float WHOLE_FOR = 0.55f;
    private static final double BRAKE = 0.87, RISES = 0.035;

    private final SpriteSet looks;
    private final int shape = random.nextInt(SHAPES);
    private final boolean mirrored = random.nextBoolean();
    private final float shade = 0.8f + 0.4f * random.nextFloat(), phase = random.nextFloat() * Mth.TWO_PI;
    private float from = 0.8f, to = 2.0f;
    private int hot = 4;
    private Vec3 tint = new Vec3(1.0, 1.0, 1.0);

    private GunSmoke(ClientLevel level, double x, double y, double z, double xSpeed, double ySpeed, double zSpeed, SpriteSet looks) {
        super(level, x, y, z);
        this.looks = looks;
        setParticleSpeed(xSpeed, ySpeed, zSpeed);
        hasPhysics = false; // hundreds of them are never asked about blocks
        become(from, to, 100, hot, tint);
    }

    static void register(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(NeutronParticles.GUN_SMOKE.get(), looks -> (type, level, x, y, z, xSpeed, ySpeed, zSpeed) -> new GunSmoke(level, x, y, z, xSpeed, ySpeed, zSpeed, looks));
    }

    /** @param from its first size and {@code to} its last, from the middle to the edge; {@code hot}: ticks until it has cooled, {@code tint}: what light does to its grey */
    void become(float from, float to, int lifetime, int hot, Vec3 tint) {
        this.from = from;
        this.to = to;
        this.lifetime = lifetime;
        this.hot = hot;
        this.tint = tint;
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
        float cooled = Math.min(1.0f, (float) age / Math.min(hot, lifetime)) * (hot == CORE ? 0.3f : 1.0f);
        if (cooled < 0.5f) {
            setColor(1.0f, Mth.lerp(cooled * 2.0f, 0.97f, 0.66f), Mth.lerp(cooled * 2.0f, 0.82f, 0.2f));
            return;
        }
        float grey = shade * Mth.lerp(Math.min(1.0f, age / 70.0f), DARK, LIGHT), late = cooled * 2.0f - 1.0f;
        Vec3 ends = hot >= FIRE ? new Vec3(0.9, 0.3, 0.06) : new Vec3(grey * tint.x, grey * 0.95 * tint.y, grey * 0.88 * tint.z);
        setColor(channel(late, 1.0f, ends.x), channel(late, 0.66f, ends.y), channel(late, 0.2f, ends.z));
    }

    private static float channel(float share, float from, double to) {
        return Mth.clamp(Mth.lerp(share, from, (float) to), 0.0f, 1.0f);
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
