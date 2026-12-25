package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.client.effect.Effects;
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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;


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
    private static final ResourceLocation TEX_DARK = tex("dusk_plate");
    private static final ResourceLocation TEX_BODY = tex("white_ceramic");
    private static final ResourceLocation TEX_RED = tex("vermilion_lacquer");
    private static final ResourceLocation TEX_WINDOW = tex("blackened_iron");
    private static final ResourceLocation TEX_GOLD = tex("gold_trim");
    private static final ResourceLocation TEX_CRYSTAL = tex("crystal_panel");

    /** Each make of missile has its own: the Starling is fae, so slim, pale and clean. */
    private static final ResourceLocation LAUNCH = effect("starling_launch"), IGNITION = effect("starling_ignition"), TRAIL = effect("starling_trail");

    private MissileRenderer() {}

    private static ResourceLocation effect(String name) {
        return ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, name);
    }

    private static ResourceLocation tex(String name) {
        return ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "block/" + name);
    }

    /** It is thrown out cold: a short burst of light and splinters from the opening, no flame. */
    static void coldLaunch(ClientLevel level, Vec3 at, Vec3 dir, int id) {
        Vec3 way = unit(dir, new Vec3(0.0, 1.0, 0.0));
        Effects.burst(level, LAUNCH, at, way, 1.0f, id);
    }

    private static Vec3 unit(Vec3 way, Vec3 otherwise) {
        return way.lengthSqr() > 1e-6 ? way.normalize() : otherwise;
    }

    /** Where its nozzle is. */
    static Vec3 nozzle(Vec3 at, Vec3 nose) {
        return at.add(unit(nose, new Vec3(0.0, 1.0, 0.0)).scale(Z_SHIFT));
    }

    /** Its motor lights: a flash, sparks and a chime. */
    static void ignite(ClientLevel level, Vec3 at, Vec3 nose, Vec3 jet, int id) {
        Vec3 tail = nozzle(at, nose);
        Effects.burst(level, IGNITION, tail, unit(jet, unit(nose, new Vec3(0.0, 1.0, 0.0)).scale(-1.0)), 1.0f, id);
        SoundEvent sound = NeutronSounds.bySoundId(NativeSimBridge.SOUND_ARCANE_MISSILE);
        if (sound != null) {
            level.playLocalSound(tail.x, tail.y, tail.z, sound, SoundSource.BLOCKS, 1.6f, 1.05f, false);
        }
    }

    /** Armed warhead detonation VFX and sound when the server reports {@code OVER_BURST}. */
    static void burst(ClientLevel level, Vec3 at, Vec3 faceNormal) {
        MissileHitEffects.spawnBurst(level, at, faceNormal);
        SoundEvent sound = NeutronSounds.bySoundId(NativeSimBridge.SOUND_AA_FLAK_AIRBURST);
        if (sound != null) {
            level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.BLOCKS, 2.0f, 1.05f, false);
        }
        SoundEvent chime = NeutronSounds.bySoundId(NativeSimBridge.SOUND_SHIELD_OVERLOAD_SHATTER);
        if (chime != null) {
            level.playLocalSound(at.x, at.y, at.z, chime, SoundSource.BLOCKS, 1.1f, 1.35f, false);
        }
    }

    /** It lies on the way its nozzle is drawn on, and is blown along the jet: so one sees the jet push while the missile tips over. */
    static void trail(ClientLevel level, ShellRenderer.Trail left) {
        Vec3 step = left.to().subtract(left.from());
        Effects.trail(level, TRAIL, left.to(), step, left.flown(), unit(left.jet(), step.scale(-1.0).normalize()), 0.7f + 0.3f * Math.clamp(left.thrust(), 0.0f, 1.0f), left.id(), left.piece());
    }

    /** Smoothly interpolates two unit directions between ticks without roll snap. */
    static Vec3 slerpUnit(Vec3 a, Vec3 b, float t) {
        Vec3 ua = a.lengthSqr() > 1e-6 ? a.normalize() : new Vec3(0.0, 1.0, 0.0);
        Vec3 ub = b.lengthSqr() > 1e-6 ? b.normalize() : ua;
        double dot = Math.clamp(ua.dot(ub), -1.0, 1.0);
        if (dot > 0.9995 || dot < -0.9995) {
            Vec3 lin = ua.lerp(ub, t);
            return lin.lengthSqr() > 1e-8 ? lin.normalize() : ub;
        }
        double theta = Math.acos(dot);
        double sinTheta = Math.sin(theta);
        double wa = Math.sin((1.0 - t) * theta) / sinTheta;
        double wb = Math.sin(t * theta) / sinTheta;
        return ua.scale(wa).add(ub.scale(wb)).normalize();
    }

    /** Expresses a world-space exhaust jet direction in the missile's local frame (where straight aft is {@code (0, 0, -1)}). */
    static Vector3f localJet(Vec3 worldJet, float yawDeg, float upDeg) {
        Vector3f v = new Vector3f((float) worldJet.x, (float) worldJet.y, (float) worldJet.z);
        if (v.lengthSquared() < 1e-8f) {
            return new Vector3f(0.0f, 0.0f, -1.0f);
        }
        v.normalize();
        Quaternionf inv = Axis.XP.rotationDegrees(upDeg).mul(Axis.YP.rotationDegrees(-yawDeg));
        inv.transform(v);
        return v.normalize();
    }

    /** Renders the 6.3-block Starling body along its real nose attitude, opening fins, tilted thrust-scaled plume, and curved trail. */
    static void render(
        ClientLevel level, PoseStack pose, MultiBufferSource.BufferSource buffers, Vec3 eye,
        Vec3 before, Vec3 at, Vec3 noseBefore, Vec3 nose, Vec3 jetBefore, Vec3 jet,
        float thrustBefore, float thrust, float fallbackYaw, double flown, boolean burns, float partial
    ) {
        Vec3 worldPos = before.lerp(at, partial);
        Vec3 rel = worldPos.subtract(eye);
        Vec3 noseDir = slerpUnit(noseBefore, nose, partial);
        Vec3 jetDir = slerpUnit(jetBefore, jet, partial);
        float thrustNow = Math.clamp(lerp(thrustBefore, thrust, partial), 0.0f, 1.0f);
        float yaw = noseDir.horizontalDistanceSqr() > 1e-6
            ? (float) Math.toDegrees(Math.atan2(noseDir.x, noseDir.z))
            : fallbackYaw;
        float up = (float) Math.toDegrees(Math.atan2(noseDir.y, noseDir.horizontalDistance()));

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

        // Rocket motor flame plume while burning: grows with real thrust spool and tilts along the TVC jet
        if (burns && thrustNow > 0.01f) {
            float scaleLen = 0.36f + 0.78f * thrustNow;
            float scaleWide = 0.68f + 0.36f * thrustNow;
            float scaleAlpha = 0.58f + 0.42f * thrustNow;
            Vector3f jetLocal = localJet(jetDir, yaw, up);
            Quaternionf tilt = new Quaternionf().rotationTo(new Vector3f(0.0f, 0.0f, -1.0f), jetLocal);
            float nozzleZ = Z_SHIFT - 0.05f;
            pose.pushPose();
            pose.translate(0.0f, 0.0f, nozzleZ);
            pose.mulPose(tilt);
            pose.translate(0.0f, 0.0f, -nozzleZ);
            Glow glow = Glow.in(buffers);
            PoseStack.Pose plumePose = pose.last();
            glow.jet(plumePose, 0.24f * scaleWide, nozzleZ, 3.6f * scaleLen, 0.12f,
                new float[] {1.00f, 0.99f, 0.94f, 0.92f * scaleAlpha},
                new float[] {0.42f, 0.90f, 1.00f, 0.0f});
            glow.jet(plumePose, 0.40f * scaleWide, nozzleZ, 2.4f * scaleLen, 0.12f,
                new float[] {0.36f, 0.86f, 1.00f, 0.55f * scaleAlpha},
                new float[] {0.18f, 0.55f, 1.00f, 0.0f});
            pose.popPose();
        }
        pose.popPose();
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

}
