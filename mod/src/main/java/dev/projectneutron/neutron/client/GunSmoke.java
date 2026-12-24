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

import java.util.ArrayDeque;
import java.util.Deque;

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
    /** How brightly a shot near by lights it just now, 0 to 1. */
    private float lit;

    /** The light of the last shots on the smoke that hangs there already: so each shot of a salvo is seen, though it goes off inside the smoke of the one before. */
    private record Flash(Vec3 at, double reach, long tick) {}

    private static final int GLOWS = 4;   // ticks
    private static final Deque<Flash> FLASHES = new ArrayDeque<>();

    static void flash(Vec3 at, double reach, long now) {
        FLASHES.removeIf(old -> now - old.tick >= GLOWS || now < old.tick);
        if (FLASHES.size() < 16) {
            FLASHES.add(new Flash(at, reach, now));
        }
    }

    /** The world they shone in is gone. */
    static void forget() {
        FLASHES.clear();
    }

    /** How brightly the flashes light a puff that is {@code age} ticks old, 0 to 1. */
    static float lit(Vec3 place, int age, long now) {
        float most = 0.0f;
        for (Flash flash : FLASHES) {
            long since = now - flash.tick;
            if (since >= 0 && since < GLOWS && age > since) {      // not on what the same shot has thrown out
                double near = 1.0 - flash.at.distanceTo(place) / flash.reach;
                most = Math.max(most, (float) near * (1.0f - (float) since / GLOWS));
            }
        }
        return Mth.clamp(1.6f * most, 0.0f, 1.0f);
    }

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

    /** So far, in blocks, the air lets a puff come in so many ticks. */
    static double way(double speed, int ticks) {
        return speed * (1.0 - Math.pow(BRAKE, ticks)) / (1.0 - BRAKE);
    }

    private void look() {
        quadSize = size(age);
        setSpriteAt(step(age, lifetime));
        lit = FLASHES.isEmpty() ? 0.0f : lit(new Vec3(x, y, z), age, level.getGameTime());
        float cooled = Math.min(1.0f, (float) age / Math.min(hot, lifetime)) * (hot == CORE ? 0.3f : 1.0f);
        if (cooled < 0.5f) {
            setColor(1.0f, Mth.lerp(cooled * 2.0f, 0.97f, 0.66f), Mth.lerp(cooled * 2.0f, 0.82f, 0.2f));
            return;
        }
        float grey = shade * Mth.lerp(Math.min(1.0f, age / 70.0f), DARK, LIGHT), late = cooled * 2.0f - 1.0f;
        Vec3 ends = hot >= FIRE ? new Vec3(0.9, 0.3, 0.06) : new Vec3(grey * tint.x, grey * 0.95 * tint.y, grey * 0.88 * tint.z);
        setColor(channel(late, 1.0f, ends.x), channel(late, 0.66f, ends.y), channel(late, 0.2f, ends.z));
        setColor(channel(lit, rCol, 1.0), channel(lit, gCol, 0.72), channel(lit, bCol, 0.3));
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
        return age < hot || lit > 0.3f ? LightTexture.FULL_BRIGHT : super.getLightColor(partial);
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
