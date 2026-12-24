package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.net.ShellFlight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Shells in the air, as this client flies them, and the flash that sends them off. The server says when something happens
 * to one. Until then a shell that comes to a block waits before it: whether it gets through is not for the client to say.
 * Only the client's main thread touches this.
 */
final class ShellRenderer {
    private static final ModelResourceLocation MODEL =
        ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "block/shell_in_flight"));
    /** From where a shell starts to the end of the barrel, in blocks. */
    private static final double BARREL = 1.6;
    /** Longer than this no word takes, so what waits for one was forgotten. */
    private static final int MOST_WAIT = 40;
    private static final int MOST_TICKS = 1200;
    private static final float TRAIL = 5.0f;

    private static final class Shell {
        Vec3 before;
        Vec3 at;
        Vec3 speed;
        final boolean missile;
        boolean burns;
        /** What the server said, to be shown with the next tick: where it is by then, and how it goes on, if it does. */
        @Nullable Vec3 told;
        @Nullable Vec3 toldSpeed;
        boolean toldBurns;
        boolean over;
        int endWhy;
        int waits;
        int ticks;
        int quietTicks;
        float lastYaw;
        /** How far it has come, in blocks, one tick ago and now. */
        double flownBefore;
        double flown;
        final Deque<Vec3> trail;

        Shell(Vec3 at, Vec3 speed, boolean missile, boolean burns) {
            this.before = at;
            this.at = at;
            this.speed = speed;
            this.missile = missile;
            this.burns = burns;
            this.toldBurns = burns;
            this.lastYaw = speed.horizontalDistanceSqr() > 1e-6 ? (float) Math.toDegrees(Math.atan2(speed.x, speed.z)) : 0.0f;
            this.trail = missile ? new ArrayDeque<>() : null;
        }
    }

    private static final Map<Integer, Shell> SHELLS = new HashMap<>();
    private static @Nullable ClientLevel level;

    private ShellRenderer() {}

    static void register(IEventBus modEventBus) {
        modEventBus.addListener((ModelEvent.RegisterAdditional event) -> event.register(MODEL));
    }

    static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        SHELLS.clear();
        Impacts.clear();
        MissileHitEffects.clear();
        level = null;
    }

    static void accept(NeutronFlightsPayload payload) {
        forgetOtherWorlds();
        if (level == null) {
            return;
        }
        Impacts.add(payload.hits());
        for (NeutronFlightsPayload.End end : payload.ends()) {
            Shell shell = SHELLS.get(end.id());
            if (shell != null) {
                shell.told = end.at();
                shell.over = true;
                shell.endWhy = end.why();
            }
        }
        Vec3 viewer = viewerEye();
        for (NeutronFlightsPayload.Round round : payload.rounds()) {
            if (round.isMissile() && ClientMissileTracker.isMissileOutOfRange(round.at(), viewer)) {
                SHELLS.remove(round.id());
                continue;
            }
            Shell shell = SHELLS.get(round.id());
            if (shell == null) {
                ClientMissileTracker.makeRoom(SHELLS, s -> s.at, viewer);
                SHELLS.put(round.id(), new Shell(round.at(), round.speed(), round.isMissile(), round.isBurning()));
                if (round.reason() == NeutronFlightsPayload.LAUNCHED) {
                    if (round.isMissile()) {
                        MissileRenderer.coldLaunch(level, round.at(), round.speed());
                    } else {
                        flash(round.at(), round.speed().normalize());
                    }
                }
            } else {
                shell.told = round.at();
                shell.toldSpeed = round.speed();
                shell.toldBurns = round.isBurning();
                shell.quietTicks = 0;
            }
        }
    }

    private static @Nullable Vec3 viewerEye() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? mc.player.getEyePosition() : null;
    }

    private static void forgetOtherWorlds() {
        ClientLevel now = Minecraft.getInstance().level;
        if (level != now) {
            SHELLS.clear();
            Impacts.clear();
            MissileHitEffects.clear();
            level = now;
        }
    }

    // --- Flight ---

    static void onTick(ClientTickEvent.Post event) {
        forgetOtherWorlds();
        if (level != null && !Minecraft.getInstance().isPaused() && level.tickRateManager().runsNormally()) {
            // Age existing effects BEFORE flying rounds so newly spawned bursts/trails render at age 0 on their first frame.
            MissileHitEffects.tick();
            SHELLS.values().removeIf(shell -> !fly(shell));
            Impacts.show(level);
        }
    }

    /** One tick. False if it is gone. */
    private static boolean fly(Shell shell) {
        if (shell.over && shell.told == null) {
            return false;
        }
        shell.before = shell.at;
        shell.flownBefore = shell.flown;
        boolean goesOn = move(shell);
        shell.flown += shell.at.distanceTo(shell.before);
        return goesOn;
    }

    private static boolean move(Shell shell) {
        if (shell.missile) {
            return moveMissile(shell);
        }
        if (shell.told != null) {
            shell.at = shell.told;
            shell.told = null;
            shell.waits = 0;
            if (!shell.over) {
                shell.speed = shell.toldSpeed;
            }
            return true;
        }
        Vec3 to = shell.at.add(ShellFlight.way(shell.speed));
        // It begins inside its gun.
        BlockHitResult hit = shell.ticks == 0 ? null
            : level.clip(new ClipContext(shell.at, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (hit != null && hit.getType() != HitResult.Type.MISS) {
            shell.at = hit.getLocation();
            return ++shell.waits <= MOST_WAIT;
        }
        shell.at = to;
        shell.speed = ShellFlight.after(shell.speed);
        return ++shell.ticks <= MOST_TICKS;
    }

    private static boolean moveMissile(Shell shell) {
        Vec3 viewer = viewerEye();
        if (shell.told != null) {
            Vec3 base = shell.told;
            shell.told = null;
            shell.waits = 0;
            shell.quietTicks = 0;
            if (shell.over) {
                shell.at = base;
                MissileHitEffects.keepTrail(shell.trail, base);
                if (shell.endWhy == NeutronFlightsPayload.BURST) {
                    Vec3 heading = shell.speed.lengthSqr() > 1e-6 ? shell.speed.normalize() : new Vec3(1.0, 0.0, 0.0);
                    BlockHitResult hit = level.clip(new ClipContext(
                        shell.before.subtract(heading.scale(1.0)),
                        base.add(heading.scale(2.5)),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()
                    ));
                    Vec3 faceNormal;
                    Vec3 burstAt = base;
                    if (hit != null && hit.getType() != HitResult.Type.MISS && hit.getLocation().distanceToSqr(base) <= 9.0) {
                        faceNormal = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
                        burstAt = hit.getLocation();
                    } else {
                        faceNormal = MissileHitEffects.dominantFaceNormal(heading);
                    }
                    MissileRenderer.burst(level, burstAt, faceNormal);
                }
                // Hand off immediately so the finished missile does not render its old body/ribbon over the burst & lingering trail.
                return false;
            }
            if (!shell.burns && shell.toldBurns) {
                MissileRenderer.ignite(level, base, shell.toldSpeed);
            }
            shell.burns = shell.toldBurns;
            shell.speed = shell.toldSpeed;
            if (shell.speed.horizontalDistanceSqr() > 1e-6) {
                shell.lastYaw = (float) Math.toDegrees(Math.atan2(shell.speed.x, shell.speed.z));
            }
            Vec3 to = base.add(shell.burns ? shell.speed.scale(0.05) : ShellFlight.way(shell.speed));
            Vec3 heading = shell.speed.lengthSqr() > 1e-6 ? shell.speed.normalize() : new Vec3(0.0, 1.0, 0.0);
            BlockHitResult hit = shell.ticks == 0 ? null
                : level.clip(new ClipContext(base, to.add(heading.scale(MissileRenderer.LENGTH * 0.45)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
            if (hit != null && hit.getType() != HitResult.Type.MISS) {
                shell.at = hit.getLocation().subtract(heading.scale(MissileRenderer.LENGTH * 0.45));
            } else {
                shell.at = to;
            }
            if (!shell.burns) {
                shell.speed = ShellFlight.after(shell.speed);
            }
            if (ClientMissileTracker.isMissileOutOfRange(shell.at, viewer)) {
                return false;
            }
            MissileRenderer.tick(level, shell.at, shell.speed, shell.burns, shell.trail);
            return ++shell.ticks <= MOST_TICKS;
        }
        if (ClientMissileTracker.isMissileOutOfRange(shell.at, viewer)
            || ClientMissileTracker.isMissileExpired(++shell.quietTicks)) {
            return false;
        }
        Vec3 to = shell.at.add(shell.burns ? shell.speed.scale(0.05) : ShellFlight.way(shell.speed));
        if (ClientMissileTracker.isMissileOutOfRange(to, viewer)) {
            return false;
        }
        Vec3 heading = shell.speed.lengthSqr() > 1e-6 ? shell.speed.normalize() : new Vec3(0.0, 1.0, 0.0);
        BlockHitResult hit = shell.ticks == 0 ? null
            : level.clip(new ClipContext(shell.at, to.add(heading.scale(MissileRenderer.LENGTH * 0.45)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (hit != null && hit.getType() != HitResult.Type.MISS) {
            shell.at = hit.getLocation().subtract(heading.scale(MissileRenderer.LENGTH * 0.45));
            return ++shell.waits <= MOST_WAIT;
        }
        shell.at = to;
        if (!shell.burns) {
            shell.speed = ShellFlight.after(shell.speed);
        }
        if (shell.speed.horizontalDistanceSqr() > 1e-6) {
            shell.lastYaw = (float) Math.toDegrees(Math.atan2(shell.speed.x, shell.speed.z));
        }
        MissileRenderer.tick(level, shell.at, shell.speed, shell.burns, shell.trail);
        return ++shell.ticks <= MOST_TICKS;
    }

    // --- What it looks like ---

    private static void flash(Vec3 from, Vec3 way) {
        Vec3 muzzle = from.add(way.scale(BARREL));
        level.addAlwaysVisibleParticle(ParticleTypes.FLASH, true, muzzle.x, muzzle.y, muzzle.z, 0.0, 0.0, 0.0);
        Impacts.burst(level, ParticleTypes.FLAME, muzzle, way, 24, 0.45, 0.1, 1.0f);
        Impacts.burst(level, ParticleTypes.LAVA, muzzle, way, 4, 0.2, 0.1, 1.0f);
        Impacts.burst(level, ParticleTypes.LARGE_SMOKE, muzzle, way, 16, 0.25, 0.08, 1.0f);
        Impacts.burst(level, ParticleTypes.CAMPFIRE_COSY_SMOKE, muzzle, way, 8, 0.12, 0.03, 1.0f);
    }

    static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || (SHELLS.isEmpty() && !MissileHitEffects.hasActive()) || level == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 eye = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        PoseStack pose = event.getPoseStack();
        for (Shell shell : SHELLS.values()) {
            double flown = shell.flownBefore + (shell.flown - shell.flownBefore) * partial;
            if (shell.missile) {
                MissileRenderer.render(
                    level, pose, buffers, eye, shell.before, shell.at, shell.speed, shell.lastYaw, flown, shell.burns, shell.trail, partial
                );
                continue;
            }
            if (flown < BARREL) {
                continue; // still in the gun
            }
            Vec3 at = shell.before.lerp(shell.at, partial).subtract(eye);
            float yaw = (float) Math.toDegrees(Math.atan2(shell.speed.x, shell.speed.z));
            float up = (float) Math.toDegrees(Math.atan2(shell.speed.y, shell.speed.horizontalDistance()));
            pose.pushPose();
            pose.translate(at.x, at.y, at.z);
            pose.mulPose(Axis.YP.rotationDegrees(yaw));
            pose.mulPose(Axis.XP.rotationDegrees(-up));
            if (shell.waits == 0) {
                trail(buffers.getBuffer(RenderType.lightning()), pose.last().pose(), (float) Math.min(TRAIL, flown - BARREL));
            }
            pose.translate(-0.5f, -0.5f, -0.5f);
            mc.getBlockRenderer().getModelRenderer().renderModel(
                pose.last(), buffers.getBuffer(RenderType.solid()), null, mc.getModelManager().getModel(MODEL), 1.0f, 1.0f, 1.0f,
                LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null
            );
            pose.popPose();
        }
        MissileHitEffects.render(pose, buffers, eye, partial);
        buffers.endBatch(RenderType.solid());
        buffers.endBatch(RenderType.lightning());
    }

    /** A glow behind it that gets thinner and fades: four sides, square like everything here. */
    private static void trail(VertexConsumer out, Matrix4f pose, float length) {
        float wide = 0.14f;
        float[][] corners = {{-wide, -wide}, {wide, -wide}, {wide, wide}, {-wide, wide}};
        for (int i = 0; i < 4; i++) {
            float[] a = corners[i];
            float[] b = corners[(i + 1) % 4];
            out.addVertex(pose, a[0], a[1], -0.3f).setColor(1.0f, 0.72f, 0.3f, 0.75f);
            out.addVertex(pose, b[0], b[1], -0.3f).setColor(1.0f, 0.72f, 0.3f, 0.75f);
            out.addVertex(pose, b[0] * 0.2f, b[1] * 0.2f, -0.3f - length).setColor(1.0f, 0.3f, 0.05f, 0.0f);
            out.addVertex(pose, a[0] * 0.2f, a[1] * 0.2f, -0.3f - length).setColor(1.0f, 0.3f, 0.05f, 0.0f);
        }
    }
}
