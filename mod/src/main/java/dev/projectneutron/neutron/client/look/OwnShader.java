package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.compat.ShaderPacks;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.material.FogType;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Stormkeel's own shader (D-090): on by default, and it steps aside as soon as a shader pack draws the world. */
public final class OwnShader {
    /** So long, in seconds, until the eye has got used to most of a new place: a doorway is no switch. */
    private static final double SETTLES = 0.4;

    private static final LookSwitch<LookCard> SWITCH = new LookSwitch<>(LookOption::chosen, ShaderPacks::inUse, LookCard::new, LookCard::release, LookCard::close);
    private static float open = 1.0f;
    private static long lastFrame;

    private OwnShader() {}

    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || mc.level == null || !SWITCH.isOn()) {
            return;
        }
        try (GlScope before = new GlScope()) {
            SWITCH.draw(card -> card.draw(mc.getMainRenderTarget(), frame(mc, mc.level, event, LookOption.chosen() == LookOption.FULL)));
        }
    }

    public static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        SWITCH.rest();
    }

    /** Machines and still models have been read anew: no shadow may show the old ones. On the thread that draws. */
    public static void onReload(ResourceManager files) {
        SWITCH.rest();
    }

    private static LookCard.Frame frame(Minecraft mc, ClientLevel level, RenderLevelStageEvent event, boolean full) {
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Camera camera = event.getCamera();
        boolean sky = level.dimensionType().hasSkyLight() && camera.getFluidInCamera() == FogType.NONE;
        SunHour hour = SunHour.of(level.getSunAngle(partial));
        Matrix4f lens = event.getProjectionMatrix();
        float dry = 1.0f - 0.8f * level.getRainLevel(partial), seen = sky ? open(level, camera.getBlockPosition()) : 0.0f;
        return new LookCard.Frame(
            1.0f / lens.m00(), 1.0f / lens.m11(), lens.m22(), lens.m32(),
            event.getModelViewMatrix().transformDirection(hour.way()).normalize(), event.getModelViewMatrix().transformDirection(new Vector3f(0.0f, 1.0f, 0.0f)), hour.low() * dry, hour.night(),
            seen * dry, sky ? mc.gameRenderer.getRenderDistance() : 0.0f,
            blind(camera) ? 0.0f : Mth.lerp(seen, 1.0f, hour.glow()), full,
            level, camera.getPosition(), event.getModelViewMatrix()
        );
    }

    /** Then the world sinks into the dark, and no light may shine through it. */
    private static boolean blind(Camera camera) {
        return camera.getEntity() instanceof LivingEntity watcher && (watcher.hasEffect(MobEffects.BLINDNESS) || watcher.hasEffect(MobEffects.DARKNESS));
    }

    private static float open(ClientLevel level, BlockPos watcher) {
        float sees = level.getBrightness(LightLayer.SKY, watcher) / 15.0f;
        long now = System.nanoTime();
        open += (sees * sees - open) * (float) (1.0 - Math.exp((lastFrame - now) / (SETTLES * 1e9)));
        lastFrame = now;
        return open;
    }
}
