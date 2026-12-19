package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.ClientTrajectoryInterpolator;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * Client-only 3D world-space renderer for Stormkeel's active Energy Shield Domes,
 * Animated Blueprint Drydock Wireframes, and Interpolated Trajectory Actors (`Dist.CLIENT` only).
 *
 * Uses NeoForge `RenderLevelStageEvent` (`AFTER_TRANSLUCENT_BLOCKS`) with thread-safe bounded
 * snapshot state, exception-safe `PoseStack` scoping, and lazy `RenderType.lines()` acquisition
 * so vanilla line batches are never prematurely flushed when nothing is visible.
 */
public final class NeutronClientRenderer {
    private record ActorSnapshot(long subLevelId, float x, float y, float z, float vx, float vy, float vz) {}

    private static final Object STATE_LOCK = new Object();
    private static final List<NeutronBattleSnapshotPayload.ShieldDomeDto> ACTIVE_SHIELDS = new ArrayList<>();
    private static final List<NeutronBattleSnapshotPayload.DrydockHoloDto> ACTIVE_DRYDOCKS = new ArrayList<>();
    private static final ClientTrajectoryInterpolator INTERPOLATOR = new ClientTrajectoryInterpolator();

    private static volatile SubLevelAdapter subLevelAdapter = SubLevelAdapter.VANILLA_FALLBACK;
    private static long lastFrameNanos = 0L;

    private NeutronClientRenderer() {}

    public static void setSubLevelAdapter(SubLevelAdapter adapter) {
        if (adapter != null) {
            subLevelAdapter = adapter;
        }
    }

    public static void applyBattleSnapshot(NeutronBattleSnapshotPayload payload) {
        synchronized (STATE_LOCK) {
            if (payload.replaceExisting()) {
                ACTIVE_SHIELDS.clear();
                ACTIVE_DRYDOCKS.clear();
            }
            for (NeutronBattleSnapshotPayload.ShieldDomeDto d : payload.shieldDomes()) {
                if (ACTIVE_SHIELDS.size() >= NeutronBattleSnapshotPayload.MAX_SHIELD_DOMES) {
                    ACTIVE_SHIELDS.remove(0);
                }
                ACTIVE_SHIELDS.add(d);
            }
            for (NeutronBattleSnapshotPayload.DrydockHoloDto h : payload.drydockHolos()) {
                if (ACTIVE_DRYDOCKS.size() >= NeutronBattleSnapshotPayload.MAX_DRYDOCK_HOLOS) {
                    ACTIVE_DRYDOCKS.remove(0);
                }
                ACTIVE_DRYDOCKS.add(h);
            }
        }
    }

    public static boolean applyActorTrajectoryState(
        int slot,
        int generation,
        int kind,
        long subLevelId,
        long serverTick,
        float x,
        float y,
        float z,
        float vx,
        float vy,
        float vz
    ) {
        synchronized (STATE_LOCK) {
            return INTERPOLATOR.applyServerState(slot, generation, kind, subLevelId, serverTick, x, y, z, vx, vy, vz);
        }
    }

    public static int activeShieldCount() {
        synchronized (STATE_LOCK) {
            return ACTIVE_SHIELDS.size();
        }
    }

    public static int activeDrydockCount() {
        synchronized (STATE_LOCK) {
            return ACTIVE_DRYDOCKS.size();
        }
    }

    public static int activeActorCount() {
        synchronized (STATE_LOCK) {
            return INTERPOLATOR.activeCount();
        }
    }

    public static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        synchronized (STATE_LOCK) {
            ACTIVE_SHIELDS.clear();
            ACTIVE_DRYDOCKS.clear();
            INTERPOLATOR.clear();
            lastFrameNanos = 0L;
        }
    }

    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }

        List<NeutronBattleSnapshotPayload.ShieldDomeDto> shieldsCopy;
        List<NeutronBattleSnapshotPayload.DrydockHoloDto> drydocksCopy;
        List<ActorSnapshot> actorSnapshots;

        synchronized (STATE_LOCK) {
            long now = System.nanoTime();
            if (lastFrameNanos != 0L) {
                float dt = Math.min(0.1f, Math.max(0.0f, (now - lastFrameNanos) * 1.0e-9f));
                INTERPOLATOR.stepRenderFrame(dt);
            }
            lastFrameNanos = now;

            if (ACTIVE_SHIELDS.isEmpty() && ACTIVE_DRYDOCKS.isEmpty() && INTERPOLATOR.activeCount() == 0) {
                return;
            }
            shieldsCopy = ACTIVE_SHIELDS.isEmpty() ? List.of() : new ArrayList<>(ACTIVE_SHIELDS);
            drydocksCopy = ACTIVE_DRYDOCKS.isEmpty() ? List.of() : new ArrayList<>(ACTIVE_DRYDOCKS);
            if (INTERPOLATOR.activeCount() == 0) {
                actorSnapshots = List.of();
            } else {
                actorSnapshots = new ArrayList<>(INTERPOLATOR.activeCount());
                for (ClientTrajectoryInterpolator.TrackedActor a : INTERPOLATOR.activeActors()) {
                    actorSnapshots.add(new ActorSnapshot(
                        a.subLevelId, a.renderX(), a.renderY(), a.renderZ(), a.velX, a.velY, a.velZ
                    ));
                }
            }
        }

        Vec3 cam = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource bufferSource = mc.renderBuffers().bufferSource();
        float timeSec = (level.getGameTime() + event.getPartialTick().getGameTimeDeltaPartialTick(false)) * 0.05f;

        VertexConsumer lines = null;
        poseStack.pushPose();
        try {
            poseStack.translate(-cam.x, -cam.y, -cam.z);
            Matrix4f mat = poseStack.last().pose();

            for (NeutronBattleSnapshotPayload.ShieldDomeDto dome : shieldsCopy) {
                Vec3 center = subLevelAdapter.toWorldPos(level, dome.subLevelId(), new Vec3(dome.x(), dome.y(), dome.z()));
                if (center.distanceToSqr(cam) > 256.0 * 256.0) {
                    continue;
                }
                if (lines == null) {
                    lines = bufferSource.getBuffer(RenderType.lines());
                }
                float[] rgba = colorForShieldType(dome.shieldType(), dome.integrityFrac(), timeSec);
                drawHexShieldCage(lines, mat, (float) center.x, (float) center.y, (float) center.z, dome.radius(), rgba);
            }

            for (NeutronBattleSnapshotPayload.DrydockHoloDto holo : drydocksCopy) {
                Vec3 origin = subLevelAdapter.toWorldPos(level, holo.subLevelId(), new Vec3(holo.x(), holo.y(), holo.z()));
                if (origin.distanceToSqr(cam) > 256.0 * 256.0) {
                    continue;
                }
                if (lines == null) {
                    lines = bufferSource.getBuffer(RenderType.lines());
                }
                float[] rgba = colorForEmpire(holo.empireStyle());
                float scanY = (float) origin.y + 0.5f + ((timeSec * 2.2f) % 6.0f);
                drawDrydockWireframe(lines, mat, (float) origin.x, (float) origin.y, (float) origin.z, 5.0f, 6.0f, scanY, rgba);
            }

            for (ActorSnapshot actor : actorSnapshots) {
                Vec3 pos = subLevelAdapter.toWorldPos(
                    level,
                    actor.subLevelId(),
                    new Vec3(actor.x(), actor.y(), actor.z())
                );
                if (pos.distanceToSqr(cam) > 384.0 * 384.0) {
                    continue;
                }
                if (lines == null) {
                    lines = bufferSource.getBuffer(RenderType.lines());
                }
                drawTracerSegment(lines, mat, (float) pos.x, (float) pos.y, (float) pos.z, actor.vx(), actor.vy(), actor.vz());
            }
        } finally {
            poseStack.popPose();
        }

        if (lines != null) {
            bufferSource.endBatch(RenderType.lines());
        }
    }

    private static float[] colorForShieldType(int shieldType, float integrityFrac, float timeSec) {
        float pulse = 0.72f + 0.20f * (float) Math.sin(timeSec * 3.0f);
        float alpha = Math.max(0.20f, Math.min(0.95f, (0.35f + 0.55f * integrityFrac) * pulse));
        return switch (shieldType) {
            case 1 -> new float[]{1.00f, 0.80f, 0.22f, alpha};
            case 2 -> new float[]{0.76f, 0.32f, 1.00f, alpha};
            case 3 -> new float[]{1.00f, 0.54f, 0.16f, alpha};
            case 4 -> new float[]{0.20f, 0.92f, 0.52f, alpha};
            default -> new float[]{0.22f, 0.88f, 1.00f, alpha};
        };
    }

    private static float[] colorForEmpire(int empireStyle) {
        return switch (empireStyle) {
            case 1 -> new float[]{1.00f, 0.62f, 0.18f, 0.85f};
            case 2 -> new float[]{0.32f, 0.94f, 1.00f, 0.85f};
            default -> new float[]{0.96f, 0.82f, 0.36f, 0.85f};
        };
    }

    private static void drawHexShieldCage(
        VertexConsumer vc,
        Matrix4f mat,
        float cx,
        float cy,
        float cz,
        float radius,
        float[] rgba
    ) {
        int rings = 5;
        int segs = 12;
        for (int r = 1; r < rings; r++) {
            float phi = (float) (Math.PI * r / rings - Math.PI * 0.5);
            float y = cy + radius * (float) Math.sin(phi);
            float ringR = radius * (float) Math.cos(phi);
            for (int s = 0; s < segs; s++) {
                float a0 = (float) (2.0 * Math.PI * s / segs);
                float a1 = (float) (2.0 * Math.PI * ((s + 1) % segs) / segs);
                emitLine(
                    vc, mat,
                    cx + ringR * (float) Math.cos(a0), y, cz + ringR * (float) Math.sin(a0),
                    cx + ringR * (float) Math.cos(a1), y, cz + ringR * (float) Math.sin(a1),
                    rgba
                );
            }
        }
        for (int s = 0; s < segs; s += 2) {
            float a = (float) (2.0 * Math.PI * s / segs);
            float ca = (float) Math.cos(a);
            float sa = (float) Math.sin(a);
            for (int r = 0; r < rings; r++) {
                float phi0 = (float) (Math.PI * r / rings - Math.PI * 0.5);
                float phi1 = (float) (Math.PI * (r + 1) / rings - Math.PI * 0.5);
                emitLine(
                    vc, mat,
                    cx + radius * (float) Math.cos(phi0) * ca, cy + radius * (float) Math.sin(phi0), cz + radius * (float) Math.cos(phi0) * sa,
                    cx + radius * (float) Math.cos(phi1) * ca, cy + radius * (float) Math.sin(phi1), cz + radius * (float) Math.cos(phi1) * sa,
                    rgba
                );
            }
        }
    }

    private static void drawDrydockWireframe(
        VertexConsumer vc,
        Matrix4f mat,
        float cx,
        float baseY,
        float cz,
        float halfW,
        float height,
        float scanY,
        float[] rgba
    ) {
        float x0 = cx - halfW, x1 = cx + halfW;
        float z0 = cz - halfW, z1 = cz + halfW;
        float y0 = baseY, y1 = baseY + height;
        emitLine(vc, mat, x0, y0, z0, x1, y0, z0, rgba);
        emitLine(vc, mat, x1, y0, z0, x1, y0, z1, rgba);
        emitLine(vc, mat, x1, y0, z1, x0, y0, z1, rgba);
        emitLine(vc, mat, x0, y0, z1, x0, y0, z0, rgba);
        emitLine(vc, mat, x0, y1, z0, x1, y1, z0, rgba);
        emitLine(vc, mat, x1, y1, z0, x1, y1, z1, rgba);
        emitLine(vc, mat, x1, y1, z1, x0, y1, z1, rgba);
        emitLine(vc, mat, x0, y1, z1, x0, y1, z0, rgba);
        emitLine(vc, mat, x0, y0, z0, x0, y1, z0, rgba);
        emitLine(vc, mat, x1, y0, z0, x1, y1, z0, rgba);
        emitLine(vc, mat, x1, y0, z1, x1, y1, z1, rgba);
        emitLine(vc, mat, x0, y0, z1, x0, y1, z1, rgba);
        float[] scanColor = new float[]{1.0f, 1.0f, 1.0f, 0.92f};
        emitLine(vc, mat, x0, scanY, z0, x1, scanY, z0, scanColor);
        emitLine(vc, mat, x1, scanY, z0, x1, scanY, z1, scanColor);
        emitLine(vc, mat, x1, scanY, z1, x0, scanY, z1, scanColor);
        emitLine(vc, mat, x0, scanY, z1, x0, scanY, z0, scanColor);
    }

    private static void drawTracerSegment(
        VertexConsumer vc,
        Matrix4f mat,
        float x,
        float y,
        float z,
        float vx,
        float vy,
        float vz
    ) {
        float tailScale = 0.08f;
        float[] color = new float[]{1.0f, 0.86f, 0.32f, 0.95f};
        emitLine(vc, mat, x, y, z, x - vx * tailScale, y - vy * tailScale, z - vz * tailScale, color);
    }

    private static void emitLine(
        VertexConsumer vc,
        Matrix4f mat,
        float x0,
        float y0,
        float z0,
        float x1,
        float y1,
        float z1,
        float[] rgba
    ) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float dz = z1 - z0;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float nx = len > 1e-5f ? dx / len : 0.0f;
        float ny = len > 1e-5f ? dy / len : 1.0f;
        float nz = len > 1e-5f ? dz / len : 0.0f;
        vc.addVertex(mat, x0, y0, z0).setColor(rgba[0], rgba[1], rgba[2], rgba[3]).setNormal(nx, ny, nz);
        vc.addVertex(mat, x1, y1, z1).setColor(rgba[0], rgba[1], rgba[2], rgba[3]).setNormal(nx, ny, nz);
    }
}
