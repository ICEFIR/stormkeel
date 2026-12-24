package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sound.NeutronSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.Deque;

/**
 * Draws a 6.3-block placeholder Starling missile from its reported position, velocity, and motor state, with
 * cold-launch smoke, ignition flash, curved rocket trail, opening fins, and impact burst. Zero Minecraft entities.
 */
public final class MissileRenderer {
    /** Total placeholder length in blocks (from motor foot z=0 to lit tip z=6.30). */
    public static final float LENGTH = 6.30f;
    private static final float Z_SHIFT = -LENGTH * 0.5f;
    /** Distance flown before folded fins and strakes begin unfolding (in blocks). */
    private static final double FIN_OPEN_AT = 3.65;
    private static final double FIN_OPEN_SPAN = 1.50;
    private static final int MAX_TRAIL_POINTS = 48;

    private static final ResourceLocation TEX_DARK = tex("dusk_plate");
    private static final ResourceLocation TEX_BODY = tex("white_ceramic");
    private static final ResourceLocation TEX_RED = tex("vermilion_lacquer");
    private static final ResourceLocation TEX_WINDOW = tex("blackened_iron");
    private static final ResourceLocation TEX_GOLD = tex("gold_trim");
    private static final ResourceLocation TEX_CRYSTAL = tex("crystal_panel");

    private MissileRenderer() {}

    private static ResourceLocation tex(String name) {
        return ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "block/" + name);
    }

    /** Cold vertical ejection puff at the ground nest (steam/smoke only, no motor flame). */
    static void coldLaunch(ClientLevel level, Vec3 at, Vec3 dir) {
        Vec3 safe = dir.lengthSqr() > 1e-6 ? dir.normalize() : new Vec3(0.0, 1.0, 0.0);
        Impacts.burst(level, ParticleTypes.CAMPFIRE_COSY_SMOKE, at, safe, 12, 0.14, 0.07, 1.2f);
        Impacts.burst(level, ParticleTypes.CLOUD, at, safe.scale(-0.3), 10, 0.16, 0.09, 1.0f);
    }

    /** Motor ignition flash, sparks, and arcane chime when {@code burns} flips false -> true. */
    static void ignite(ClientLevel level, Vec3 at, Vec3 dir) {
        Vec3 safe = dir.lengthSqr() > 1e-6 ? dir.normalize() : new Vec3(0.0, 1.0, 0.0);
        Vec3 tail = at.add(safe.scale(Z_SHIFT));
        level.addAlwaysVisibleParticle(ParticleTypes.FLASH, true, tail.x, tail.y, tail.z, 0.0, 0.0, 0.0);
        Impacts.burst(level, ParticleTypes.END_ROD, tail, safe.scale(-1.0), 16, 0.35, 0.12, 1.2f);
        Impacts.burst(level, ParticleTypes.FLAME, tail, safe.scale(-1.0), 20, 0.45, 0.10, 1.2f);
        Impacts.burst(level, ParticleTypes.ELECTRIC_SPARK, tail, safe.scale(-1.0), 18, 0.40, 0.14, 1.1f);
        SoundEvent sound = NeutronSounds.bySoundId(NativeSimBridge.SOUND_ARCANE_MISSILE);
        if (sound != null) {
            level.playLocalSound(tail.x, tail.y, tail.z, sound, SoundSource.BLOCKS, 1.6f, 1.05f, false);
        }
    }

    /** Armed warhead detonation VFX and sound when the server reports {@code OVER_BURST}. */
    static void burst(ClientLevel level, Vec3 at) {
        level.addAlwaysVisibleParticle(ParticleTypes.FLASH, true, at.x, at.y, at.z, 0.0, 0.0, 0.0);
        level.addAlwaysVisibleParticle(ParticleTypes.EXPLOSION_EMITTER, true, at.x, at.y, at.z, 0.0, 0.0, 0.0);
        Impacts.burst(level, ParticleTypes.ELECTRIC_SPARK, at, Vec3.ZERO, 36, 0.0, 0.38, 1.3f);
        Impacts.burst(level, ParticleTypes.END_ROD, at, Vec3.ZERO, 24, 0.0, 0.26, 1.2f);
        Impacts.burst(level, ParticleTypes.FLAME, at, Vec3.ZERO, 28, 0.0, 0.24, 1.4f);
        Impacts.burst(level, ParticleTypes.LARGE_SMOKE, at, new Vec3(0.0, 1.0, 0.0), 18, 0.20, 0.14, 1.5f);
        SoundEvent sound = NeutronSounds.bySoundId(NativeSimBridge.SOUND_AA_FLAK_AIRBURST);
        if (sound != null) {
            level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.BLOCKS, 2.2f, 0.92f, false);
        }
    }

    /** Per-client-tick trail history and motor smoke particles. */
    static void tick(ClientLevel level, Vec3 at, Vec3 speed, boolean burns, Deque<Vec3> trail) {
        Vec3 heading = speed.lengthSqr() > 1e-6 ? speed.normalize() : new Vec3(0.0, 1.0, 0.0);
        Vec3 tail = at.add(heading.scale(Z_SHIFT));
        if (burns) {
            trail.addLast(tail);
            while (trail.size() > MAX_TRAIL_POINTS) {
                trail.removeFirst();
            }
            Impacts.burst(level, ParticleTypes.CLOUD, tail, heading.scale(-1.0), 2, 0.12, 0.04, 0.7f);
            Impacts.burst(level, ParticleTypes.END_ROD, tail, heading.scale(-1.0), 1, 0.16, 0.03, 0.65f);
        } else {
            if (!trail.isEmpty()) {
                trail.removeFirst();
            }
            if (level.random.nextInt(3) == 0) {
                Impacts.burst(level, ParticleTypes.CLOUD, tail, heading.scale(-1.0), 1, 0.05, 0.03, 0.55f);
            }
        }
    }

    /** Renders the 6.3-block Starling body, opening fins, motor plume, and curved world-space trail. */
    static void render(
        ClientLevel level, PoseStack pose, MultiBufferSource.BufferSource buffers, Vec3 eye,
        Vec3 before, Vec3 at, Vec3 speed, float fallbackYaw, double flown, boolean burns, Deque<Vec3> trail, float partial
    ) {
        Vec3 worldPos = before.lerp(at, partial);
        Vec3 rel = worldPos.subtract(eye);
        Vec3 heading = speed.lengthSqr() > 1e-6 ? speed.normalize() : new Vec3(0.0, 1.0, 0.0);
        float yaw = speed.horizontalDistanceSqr() > 1e-6
            ? (float) Math.toDegrees(Math.atan2(speed.x, speed.z))
            : fallbackYaw;
        float up = (float) Math.toDegrees(Math.atan2(speed.y, speed.horizontalDistance()));

        int light = LevelRenderer.getLightColor(level, BlockPos.containing(worldPos));
        float open = (float) Math.clamp((flown - FIN_OPEN_AT) / FIN_OPEN_SPAN, 0.0, 1.0);

        pose.pushPose();
        pose.translate(rel.x, rel.y, rel.z);
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        pose.mulPose(Axis.XP.rotationDegrees(-up));

        VertexConsumer solid = buffers.getBuffer(RenderType.solid());
        PoseStack.Pose current = pose.last();
        Matrix3f normalMat = current.normal();

        // Main fuselage sections (6.30-block Starling placeholder, z in 0.00..6.30 shifted by Z_SHIFT)
        box(solid, current, normalMat, TEX_DARK, 0.28f, 0.28f, 0.00f, 0.40f, light, 0.90f, 0.90f, 0.94f, false);
        box(solid, current, normalMat, TEX_BODY, 0.35f, 0.35f, 0.40f, 4.20f, light, 1.00f, 1.00f, 1.00f, false);
        box(solid, current, normalMat, TEX_RED, 0.38f, 0.38f, 2.75f, 3.12f, light, 1.00f, 0.96f, 0.96f, false);
        box(solid, current, normalMat, TEX_WINDOW, 0.365f, 0.365f, 3.66f, 3.78f, light, 0.85f, 0.85f, 0.90f, false);
        box(solid, current, normalMat, TEX_GOLD, 0.38f, 0.38f, 4.00f, 4.20f, light, 1.00f, 0.98f, 0.92f, false);

        // 4-step crystal tip: steps 1-2 unlit, steps 3-4 always lit in flight
        box(solid, current, normalMat, TEX_CRYSTAL, 0.30f, 0.30f, 4.20f, 4.90f, light, 0.88f, 0.96f, 1.00f, false);
        box(solid, current, normalMat, TEX_CRYSTAL, 0.21f, 0.21f, 4.90f, 5.50f, light, 0.92f, 0.98f, 1.00f, false);
        box(solid, current, normalMat, TEX_CRYSTAL, 0.12f, 0.12f, 5.50f, 5.95f, LightTexture.FULL_BRIGHT, 0.82f, 0.98f, 1.00f, true);
        box(solid, current, normalMat, TEX_CRYSTAL, 0.06f, 0.06f, 5.95f, 6.30f, LightTexture.FULL_BRIGHT, 1.00f, 1.00f, 1.00f, true);

        // Four cross fins (0.14 thick -> 0.07 half-thickness) in 3 steps, unfolding at 3.65 blocks flown
        float fin1 = lerp(0.50f, 0.86f, open);
        float fin2 = lerp(0.48f, 0.69f, open);
        float fin3 = lerp(0.45f, 0.53f, open);
        crossFin(solid, current, normalMat, TEX_BODY, fin1, 0.07f, 0.10f, 0.62f, light);
        crossFin(solid, current, normalMat, TEX_BODY, fin2, 0.07f, 0.62f, 1.10f, light);
        crossFin(solid, current, normalMat, TEX_BODY, fin3, 0.07f, 1.10f, 1.55f, light);

        // Two gold strakes (0.10 thick -> 0.05 half-thickness), z = 1.85..2.65
        float strake = lerp(0.40f, 0.52f, open);
        box(solid, current, normalMat, TEX_GOLD, strake, 0.05f, 1.85f, 2.65f, light, 1.00f, 0.98f, 0.92f, false);

        // Rocket motor flame plume while burning
        if (burns) {
            VertexConsumer glow = buffers.getBuffer(RenderType.lightning());
            plume(glow, current.pose(), 0.24f, 3.6f, 0.72f, 0.96f, 1.00f, 0.92f, 1.00f, 0.78f, 0.28f);
            plume(glow, current.pose(), 0.40f, 2.4f, 1.00f, 0.84f, 0.36f, 0.55f, 0.95f, 0.42f, 0.12f);
        }
        pose.popPose();

        // World-space curved ribbon trail showing the exact launch + ignition + turn arc
        if (!trail.isEmpty()) {
            Vec3 currentTail = worldPos.add(heading.scale(Z_SHIFT));
            ribbon(buffers.getBuffer(RenderType.lightning()), pose.last().pose(), eye, trail, currentTail);
        }
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static void crossFin(
        VertexConsumer out, PoseStack.Pose pose, Matrix3f normalMat, ResourceLocation tex,
        float reach, float halfThick, float zFrom, float zTo, int light
    ) {
        box(out, pose, normalMat, tex, reach, halfThick, zFrom, zTo, light, 0.98f, 0.98f, 1.0f, false);
        box(out, pose, normalMat, tex, halfThick, reach, zFrom, zTo, light, 0.98f, 0.98f, 1.0f, false);
    }

    private static void box(
        VertexConsumer out, PoseStack.Pose pose, Matrix3f normalMat, ResourceLocation tex,
        float hx, float hy, float zFrom, float zTo, int light, float r, float g, float b, boolean fullBright
    ) {
        TextureAtlasSprite sprite = Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS).apply(tex);
        float u0 = sprite.getU0();
        float u1 = sprite.getU1();
        float v0 = sprite.getV0();
        float v1 = sprite.getV1();
        float x0 = -hx, x1 = hx;
        float y0 = -hy, y1 = hy;
        float z0 = zFrom + Z_SHIFT, z1 = zTo + Z_SHIFT;

        quad(out, pose, normalMat, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1, u0, v0, u1, v1, light, r, g, b, fullBright);
        quad(out, pose, normalMat, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1, u0, v0, u1, v1, light, r, g, b, fullBright);
        quad(out, pose, normalMat, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0, u0, v0, u1, v1, light, r, g, b, fullBright);
        quad(out, pose, normalMat, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0, u0, v0, u1, v1, light, r, g, b, fullBright);
        quad(out, pose, normalMat, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0, 1, 0, u0, v0, u1, v1, light, r, g, b, fullBright);
        quad(out, pose, normalMat, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0, u0, v0, u1, v1, light, r, g, b, fullBright);
    }

    private static void quad(
        VertexConsumer out, PoseStack.Pose pose, Matrix3f normalMat,
        float ax, float ay, float az, float bx, float by, float bz,
        float cx, float cy, float cz, float dx, float dy, float dz,
        float nx, float ny, float nz, float u0, float v0, float u1, float v1,
        int light, float r, float g, float b, boolean fullBright
    ) {
        float shade = 1.0f;
        if (!fullBright) {
            Vector3f wn = normalMat.transform(new Vector3f(nx, ny, nz));
            wn.normalize();
            shade = Math.min(1.0f, wn.x * wn.x * 0.6f + wn.y * wn.y * (3.0f + wn.y) * 0.25f + wn.z * wn.z * 0.8f);
        }
        float cr = r * shade, cg = g * shade, cb = b * shade;
        out.addVertex(pose, ax, ay, az).setColor(cr, cg, cb, 1.0f).setUv(u0, v1).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        out.addVertex(pose, bx, by, bz).setColor(cr, cg, cb, 1.0f).setUv(u1, v1).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        out.addVertex(pose, cx, cy, cz).setColor(cr, cg, cb, 1.0f).setUv(u1, v0).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        out.addVertex(pose, dx, dy, dz).setColor(cr, cg, cb, 1.0f).setUv(u0, v0).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
    }

    /** Tapered 4-sided glowing jet behind the motor nozzle (z = Z_SHIFT backwards). */
    private static void plume(
        VertexConsumer out, Matrix4f pose, float wide, float length,
        float r0, float g0, float b0, float a0, float r1, float g1, float b1
    ) {
        float[][] corners = {{-wide, -wide}, {wide, -wide}, {wide, wide}, {-wide, wide}};
        float zBase = Z_SHIFT - 0.05f;
        float zTip = zBase - length;
        for (int i = 0; i < 4; i++) {
            float[] a = corners[i];
            float[] b = corners[(i + 1) % 4];
            out.addVertex(pose, a[0], a[1], zBase).setColor(r0, g0, b0, a0);
            out.addVertex(pose, b[0], b[1], zBase).setColor(r0, g0, b0, a0);
            out.addVertex(pose, b[0] * 0.12f, b[1] * 0.12f, zTip).setColor(r1, g1, b1, 0.0f);
            out.addVertex(pose, a[0] * 0.12f, a[1] * 0.12f, zTip).setColor(r1, g1, b1, 0.0f);
        }
    }

    /** Camera-facing curved ribbon along the missile's burning trajectory. */
    private static void ribbon(VertexConsumer out, Matrix4f pose, Vec3 eye, Deque<Vec3> history, Vec3 currentTail) {
        int n = history.size() + 1;
        if (n < 2) {
            return;
        }
        Vec3[] pts = new Vec3[n];
        int idx = 0;
        for (Vec3 p : history) {
            pts[idx++] = p;
        }
        pts[idx] = currentTail;

        for (int i = 0; i < n - 1; i++) {
            Vec3 p0 = pts[i];
            Vec3 p1 = pts[i + 1];
            Vec3 seg = p1.subtract(p0);
            if (seg.lengthSqr() < 1e-6) {
                continue;
            }
            float t0 = (float) i / (n - 1);
            float t1 = (float) (i + 1) / (n - 1);
            float w0 = 0.06f + 0.24f * t0;
            float w1 = 0.06f + 0.24f * t1;
            float a0 = 0.72f * t0 * t0;
            float a1 = 0.72f * t1 * t1;

            Vec3 toEye = eye.subtract(p0.lerp(p1, 0.5));
            Vec3 side = seg.cross(toEye);
            if (side.lengthSqr() < 1e-8) {
                side = seg.cross(new Vec3(0.0, 1.0, 0.0));
                if (side.lengthSqr() < 1e-8) {
                    side = new Vec3(1.0, 0.0, 0.0);
                }
            }
            side = side.normalize();

            Vec3 r0 = p0.subtract(eye);
            Vec3 r1 = p1.subtract(eye);
            Vec3 s0 = side.scale(w0);
            Vec3 s1 = side.scale(w1);

            float cr0 = lerp(0.55f, 0.85f, t0), cg0 = lerp(0.82f, 0.96f, t0), cb0 = 1.0f;
            float cr1 = lerp(0.55f, 1.00f, t1), cg1 = lerp(0.82f, 0.94f, t1), cb1 = lerp(1.0f, 0.78f, t1);

            out.addVertex(pose, (float) (r0.x - s0.x), (float) (r0.y - s0.y), (float) (r0.z - s0.z)).setColor(cr0, cg0, cb0, a0);
            out.addVertex(pose, (float) (r0.x + s0.x), (float) (r0.y + s0.y), (float) (r0.z + s0.z)).setColor(cr0, cg0, cb0, a0);
            out.addVertex(pose, (float) (r1.x + s1.x), (float) (r1.y + s1.y), (float) (r1.z + s1.z)).setColor(cr1, cg1, cb1, a1);
            out.addVertex(pose, (float) (r1.x - s1.x), (float) (r1.y - s1.y), (float) (r1.z - s1.z)).setColor(cr1, cg1, cb1, a1);
        }
    }
}
