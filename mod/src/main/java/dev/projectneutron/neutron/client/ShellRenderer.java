package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.net.ShellFlight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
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

import java.util.HashMap;
import java.util.Map;

/**
 * Shells in the air, as this client flies them, and the flash that sends them off. The server says when something happens
 * to one. Until then a shell that comes to a block waits before it: whether it gets through is not for the client to say.
 * Only the client's main thread touches this.
 */
final class ShellRenderer {
    private static final ModelResourceLocation MODEL =
        ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "block/shell_in_flight"));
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
        /** What the server said, to be shown with the next tick: where it is by then, and how it goes on, if it does. */
        @Nullable Vec3 told;
        @Nullable Vec3 toldSpeed;
        int why = NeutronFlightsPayload.LAUNCHED;
        boolean over;
        int waits;
        int ticks;
        /** How far it has come, in blocks, one tick ago and now. */
        double flownBefore;
        double flown;

        Shell(Vec3 at, Vec3 speed) {
            this.before = at;
            this.at = at;
            this.speed = speed;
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
        level = null;
    }

    static void accept(NeutronFlightsPayload payload) {
        forgetOtherWorlds();
        if (level == null) {
            return;
        }
        for (NeutronFlightsPayload.End end : payload.ends()) {
            Shell shell = SHELLS.get(end.id());
            if (shell != null) {
                shell.told = end.at();
                shell.why = end.why();
                shell.over = true;
            }
        }
        for (NeutronFlightsPayload.Round round : payload.rounds()) {
            Shell shell = SHELLS.get(round.id());
            if (shell == null) {
                SHELLS.put(round.id(), new Shell(round.at(), round.speed()));
                if (round.why() == NeutronFlightsPayload.LAUNCHED) {
                    flash(round.at(), round.speed().normalize());
                }
            } else {
                shell.told = round.at();
                shell.toldSpeed = round.speed();
                shell.why = round.why();
            }
        }
    }

    private static void forgetOtherWorlds() {
        ClientLevel now = Minecraft.getInstance().level;
        if (level != now) {
            SHELLS.clear();
            level = now;
        }
    }

    // --- Flight ---

    static void onTick(ClientTickEvent.Post event) {
        forgetOtherWorlds();
        if (level != null && !Minecraft.getInstance().isPaused() && level.tickRateManager().runsNormally()) {
            SHELLS.values().removeIf(shell -> !fly(shell));
        }
    }

    /** One tick. False if it is gone. */
    private static boolean fly(Shell shell) {
        if (shell.over && shell.told == null) {
            end(shell);
            return false;
        }
        shell.before = shell.at;
        shell.flownBefore = shell.flown;
        boolean goesOn = move(shell);
        shell.flown += shell.at.distanceTo(shell.before);
        return goesOn;
    }

    private static boolean move(Shell shell) {
        if (shell.told != null) {
            shell.at = shell.told;
            shell.told = null;
            shell.waits = 0;
            if (!shell.over) {
                if (shell.why == NeutronFlightsPayload.BOUNCED) {
                    burst(ParticleTypes.FIREWORK, shell.at, shell.toldSpeed.normalize(), 10, 0.35, 0.25);
                }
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

    // --- What it looks like ---

    private static void flash(Vec3 from, Vec3 way) {
        Vec3 muzzle = from.add(way.scale(BARREL));
        level.addAlwaysVisibleParticle(ParticleTypes.FLASH, true, muzzle.x, muzzle.y, muzzle.z, 0.0, 0.0, 0.0);
        burst(ParticleTypes.FLAME, muzzle, way, 24, 0.45, 0.1);
        burst(ParticleTypes.LAVA, muzzle, way, 4, 0.2, 0.1);
        burst(ParticleTypes.LARGE_SMOKE, muzzle, way, 16, 0.25, 0.08);
        burst(ParticleTypes.CAMPFIRE_COSY_SMOKE, muzzle, way, 8, 0.12, 0.03);
    }

    /** Particles that fly off in one direction, all with another speed and a little to the side. */
    private static void burst(ParticleOptions kind, Vec3 at, Vec3 way, int count, double speed, double spread) {
        RandomSource random = level.random;
        for (int i = 0; i < count; i++) {
            Vec3 v = way.scale(speed * random.nextDouble()).add(random.nextGaussian() * spread, random.nextGaussian() * spread, random.nextGaussian() * spread);
            level.addAlwaysVisibleParticle(kind, true, at.x, at.y, at.z, v.x, v.y, v.z);
        }
    }

    private static void end(Shell shell) {
        if (shell.why != NeutronFlightsPayload.STOPPED) {
            return; // a shield shows its own hits
        }
        Vec3 way = shell.speed.normalize();
        BlockPos into = BlockPos.containing(shell.at.add(way.scale(0.1)));
        BlockState block = level.getBlockState(into);
        burst(ParticleTypes.LARGE_SMOKE, shell.at, way.scale(-1.0), 6, 0.1, 0.03);
        burst(ParticleTypes.CRIT, shell.at, way.scale(-1.0), 12, 0.6, 0.3);
        if (!block.isAir()) {
            burst(new BlockParticleOption(ParticleTypes.BLOCK, block), shell.at, way.scale(-1.0), 24, 0.4, 0.15);
            level.playLocalSound(shell.at.x, shell.at.y, shell.at.z, block.getSoundType(level, into, null).getBreakSound(), SoundSource.BLOCKS, 2.0f, 0.6f, false);
        }
    }

    static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || SHELLS.isEmpty() || level == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 eye = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        PoseStack pose = event.getPoseStack();
        for (Shell shell : SHELLS.values()) {
            double flown = shell.flownBefore + (shell.flown - shell.flownBefore) * partial;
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
