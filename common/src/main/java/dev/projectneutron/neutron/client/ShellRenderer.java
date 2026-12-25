package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.client.effect.Effects;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.net.ShellFlight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shells in the air, as this client flies them, and the flash that sends them off. The server says when something happens
 * to one. Until then a shell that comes to a block waits before it: whether it gets through is not for the client to say.
 * Only the client's main thread touches this.
 */
final class ShellRenderer {
    private static final ModelResourceLocation MODEL =
        ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "block/shell_in_flight"));
    /** Longer than this no word takes, so what waits for one was forgotten. */
    private static final int MOST_WAIT = 40;
    private static final int MOST_TICKS = 1200;
    private static final float TRAIL = 5.0f;
    private static final float[] HOT = {1.0f, 0.72f, 0.3f, 0.75f}, COOLED = {1.0f, 0.3f, 0.05f, 0.0f};

    /**
     * What a motor leaves in the air in one tick.
     *
     * @param flown how far the nozzle has come with its motor on, this tick included, in blocks; {@code piece}: so many ticks were before it
     */
    record Trail(Vec3 from, Vec3 to, Vec3 jet, float thrust, float flown, int id, int piece) {}

    static final class Shell {
        Vec3 before;
        Vec3 at;
        Vec3 speed;
        Vec3 noseBefore;
        Vec3 nose;
        Vec3 jetBefore;
        Vec3 jet;
        float thrustBefore;
        float thrust;
        final boolean missile;
        boolean burns;
        /** What the server said, to be shown with the next tick: where it is by then, and how it goes on, if it does. */
        @Nullable Vec3 told;
        @Nullable Vec3 toldSpeed;
        @Nullable Vec3 toldNose;
        @Nullable Vec3 toldJet;
        float toldThrust;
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
        final int id;
        /** How far its nozzle has come with the motor on, in blocks. */
        float trailed;
        private int pieces;

        /** What the server says of it now, for the next tick. */
        void hear(NeutronFlightsPayload.Round round) {
            told = round.at();
            toldSpeed = round.speed();
            toldBurns = round.isBurning();
            if (missile) {
                toldNose = round.noseDir();
                toldJet = round.jetDir();
                toldThrust = round.thrustShare();
            }
            quietTicks = 0;
        }

        /** It ends there. What was said of its motor just before still counts for the way to that place. */
        void hear(NeutronFlightsPayload.End end) {
            told = end.at();
            over = true;
            endWhy = end.why();
        }

        /** A missile's motor and how it lies are now as the server said last. */
        void heedMotor() {
            burns = toldBurns;
            nose = toldNose;
            jet = toldJet;
            thrust = toldThrust;
        }

        /** The way its nozzle is drawn on in this tick, if there is one and its motor burns. Asked once a tick, after it has moved, however that came about. */
        @Nullable Trail trail() {
            Vec3 from = MissileRenderer.nozzle(before, noseBefore), to = MissileRenderer.nozzle(at, nose);
            float length = (float) from.distanceTo(to);
            if (!missile || !burns || length < 1.0e-4f || isJump(to.subtract(from), length)) {
                return null;
            }
            trailed += length;
            return new Trail(from, to, jet, thrust, trailed, id, pieces++);
        }

        /** After a pause of the server or the net a missile is put where it really is. It has not flown that way, so no trail may lie across it. */
        private boolean isJump(Vec3 step, float length) {
            return length > 2.0 * speed.length() / 20.0 + 1.0 || length > 1.0f && step.dot(speed) < 0.0;
        }

        Shell(int id, Vec3 at, Vec3 speed, boolean missile, boolean burns, Vec3 nose, Vec3 jet, float thrust) {
            this.before = at;
            this.at = at;
            this.speed = speed;
            Vec3 safeNose = nose.lengthSqr() > 1e-6 ? nose.normalize() : (speed.lengthSqr() > 1e-6 ? speed.normalize() : new Vec3(0.0, 1.0, 0.0));
            Vec3 safeJet = jet.lengthSqr() > 1e-6 ? jet.normalize() : safeNose.scale(-1.0);
            this.noseBefore = safeNose;
            this.nose = safeNose;
            this.jetBefore = safeJet;
            this.jet = safeJet;
            this.thrustBefore = thrust;
            this.thrust = thrust;
            this.toldNose = safeNose;
            this.toldJet = safeJet;
            this.toldThrust = thrust;
            this.missile = missile;
            this.burns = burns;
            this.toldBurns = burns;
            Vec3 yawRef = missile ? safeNose : speed;
            this.lastYaw = yawRef.horizontalDistanceSqr() > 1e-6 ? (float) Math.toDegrees(Math.atan2(yawRef.x, yawRef.z)) : 0.0f;
            this.id = id;
        }
    }

    private static final Map<Integer, Shell> SHELLS = new HashMap<>();
    private static @Nullable ClientLevel level;

    private ShellRenderer() {}

    static void register(IEventBus modEventBus) {
        modEventBus.addListener((ModelEvent.RegisterAdditional event) -> event.register(MODEL));
        modEventBus.addListener((RegisterClientReloadListenersEvent event) -> event.registerReloadListener(reloadListener()));
    }

    /** Resource reload hook so F3+T clears client flights and hit effects. */
    static ResourceManagerReloadListener reloadListener() {
        return resourceManager -> forget();
    }

    static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        forget();
        level = null;
    }

    /** All that belongs to a world that is gone. */
    static void forget() {
        SHELLS.clear();
        Impacts.clear();
        MissileHitEffects.clear();
        CameraShake.forget();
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
                shell.hear(end);
            }
        }
        Vec3 viewer = viewerEye();
        List<NeutronFlightsPayload.Round> shots = new ArrayList<>();
        for (NeutronFlightsPayload.Round round : payload.rounds()) {
            if (round.isMissile() && ClientMissileTracker.isMissileOutOfRange(round.at(), viewer)) {
                SHELLS.remove(round.id());
                continue;
            }
            if (MuzzleBlast.isShot(round)) {
                shots.add(round);
                if (viewer != null && !round.at().closerThan(viewer, NeutronFlightsPayload.SEEN_FROM)) {
                    continue;      // only to be heard: nobody would tell what becomes of the shell
                }
            }
            Shell shell = SHELLS.get(round.id());
            if (shell == null) {
                ClientMissileTracker.makeRoom(SHELLS, s -> s.at, viewer);
                Vec3 nose = round.isMissile() ? round.noseDir() : round.speed();
                Vec3 jet = round.isMissile() ? round.jetDir() : nose.scale(-1.0);
                float thrust = round.isMissile() ? round.thrustShare() : 0.0f;
                SHELLS.put(round.id(), new Shell(round.id(), round.at(), round.speed(), round.isMissile(), round.isBurning(), nose, jet, thrust));
                if (round.isMissile() && round.reason() == NeutronFlightsPayload.LAUNCHED) {
                    MissileRenderer.coldLaunch(level, round.at(), nose, round.id());
                }
            } else {
                shell.hear(round);
            }
        }
        MuzzleBlast.show(level, shots);
    }

    private static @Nullable Vec3 viewerEye() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? mc.player.getEyePosition() : null;
    }

    private static void forgetOtherWorlds() {
        ClientLevel now = Minecraft.getInstance().level;
        if (level != now) {
            forget();
            level = now;
        }
    }

    // --- Flight ---

    static void onTick(ClientTickEvent.Post event) {
        forgetOtherWorlds();
        if (level != null && !Minecraft.getInstance().isPaused() && level.tickRateManager().runsNormally()) {
            Effects.tick();      // first, for what is left behind now is drawn from the beginning of this tick on
            stepActiveTick(() -> SHELLS.values().removeIf(shell -> !fly(shell)));
            Impacts.show(level);
        }
    }

    /** Ages existing hit effects before advancing active flights so new bursts and trails start at age 0. */
    static void stepActiveTick(Runnable advanceFlights) {
        MissileHitEffects.tick();
        advanceFlights.run();
    }

    /** One tick. False if it is gone. */
    private static boolean fly(Shell shell) {
        if (shell.over && shell.told == null) {
            return false;
        }
        shell.before = shell.at;
        shell.flownBefore = shell.flown;
        shell.noseBefore = shell.nose;
        shell.jetBefore = shell.jet;
        shell.thrustBefore = shell.thrust;
        boolean goesOn = move(shell);
        if (shell.trail() instanceof Trail trail) {
            MissileRenderer.trail(level, trail);
        }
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
                shell.heedMotor();
                if (shell.endWhy == NeutronFlightsPayload.BURST) {
                    Vec3 heading = shell.speed.lengthSqr() > 1e-6 ? shell.speed.normalize() : new Vec3(1.0, 0.0, 0.0);
                    Ships.WorldHit hit = Ships.get().clipWorld(
                        level, shell.before.subtract(heading.scale(1.0)), base.add(heading.scale(2.5))
                    );
                    Vec3 faceNormal;
                    Vec3 burstAt = base;
                    if (hit != null && hit.point().distanceToSqr(base) <= 9.0) {
                        faceNormal = hit.normal();
                        burstAt = hit.point();
                    } else {
                        faceNormal = MissileHitEffects.dominantFaceNormal(heading);
                    }
                    MissileRenderer.burst(level, burstAt, faceNormal);
                }
                // Hand off immediately so the finished missile does not render its old body over the burst.
                return false;
            }
            if (!shell.burns && shell.toldBurns) {
                MissileRenderer.ignite(level, base, shell.toldNose, shell.toldJet, shell.id);
            }
            shell.heedMotor();
            shell.speed = shell.toldSpeed;
            if (shell.nose.horizontalDistanceSqr() > 1e-6) {
                shell.lastYaw = (float) Math.toDegrees(Math.atan2(shell.nose.x, shell.nose.z));
            }
            Vec3 to = base.add(shell.speed.scale(0.05));
            Vec3 heading = shell.nose.lengthSqr() > 1e-6 ? shell.nose.normalize() : new Vec3(0.0, 1.0, 0.0);
            Ships.WorldHit hit = shell.ticks == 0 ? null
                : Ships.get().clipWorld(level, base, to.add(heading.scale(MissileRenderer.LENGTH * 0.45)));
            shell.at = clippedMissilePos(to, heading, hit);
            if (!shell.burns) {
                shell.speed = ShellFlight.after(shell.speed);
            }
            if (ClientMissileTracker.isMissileOutOfRange(shell.at, viewer)) {
                return false;
            }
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
        Vec3 heading = shell.nose.lengthSqr() > 1e-6
            ? shell.nose.normalize()
            : (shell.speed.lengthSqr() > 1e-6 ? shell.speed.normalize() : new Vec3(0.0, 1.0, 0.0));
        Ships.WorldHit hit = shell.ticks == 0 ? null
            : Ships.get().clipWorld(level, shell.at, to.add(heading.scale(MissileRenderer.LENGTH * 0.45)));
        if (hit != null) {
            shell.at = clippedMissilePos(to, heading, hit);
            return ++shell.waits <= MOST_WAIT;
        }
        shell.at = to;
        if (!shell.burns) {
            shell.speed = ShellFlight.after(shell.speed);
        }
        if (shell.nose.horizontalDistanceSqr() > 1e-6) {
            shell.lastYaw = (float) Math.toDegrees(Math.atan2(shell.nose.x, shell.nose.z));
        }
        return ++shell.ticks <= MOST_TICKS;
    }

    /** Pulls the missile render center back from a world-space surface hit so the nose stops at the wall. */
    static Vec3 clippedMissilePos(Vec3 predicted, Vec3 heading, @Nullable Ships.WorldHit hit) {
        return hit == null ? predicted : hit.point().subtract(heading.scale(MissileRenderer.LENGTH * 0.45));
    }

    // --- What it looks like ---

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
                    level, pose, buffers, eye, shell.before, shell.at,
                    shell.noseBefore, shell.nose, shell.jetBefore, shell.jet,
                    shell.thrustBefore, shell.thrust, shell.lastYaw, flown, shell.burns, partial
                );
                continue;
            }
            if (flown < NeutronFlightsPayload.BARREL) {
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
                // A glow behind it that gets thinner and fades: four sides, square like everything here.
                Glow.in(buffers).jet(pose.last(), 0.14f, -0.3f, (float) Math.min(TRAIL, flown - NeutronFlightsPayload.BARREL), 0.2f, HOT, COOLED);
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
}
