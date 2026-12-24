package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.compat.ShaderPacks;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.material.FogType;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;

/** Stormkeel's own shader (D-090): on by default, and it steps aside as soon as a shader pack draws the world. */
public final class OwnShader {
    /** So long, in seconds, until the eye has got used to most of a new place: a doorway is no switch. */
    private static final double SETTLES = 0.4;

    private static @Nullable LookCard card;
    private static boolean tried;
    private static float open = 1.0f;
    private static long lastFrame;

    private OwnShader() {}

    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        LookOption option = LookOption.chosen();
        Minecraft mc = Minecraft.getInstance();
        if (option == LookOption.OFF || mc.level == null || ShaderPacks.inUse() || card() == null) {
            return;
        }
        card.draw(mc.getMainRenderTarget(), frame(mc, mc.level, event, option == LookOption.FULL));
    }

    private static LookCard.Frame frame(Minecraft mc, ClientLevel level, RenderLevelStageEvent event, boolean full) {
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Camera camera = event.getCamera();
        boolean sky = level.dimensionType().hasSkyLight() && camera.getFluidInCamera() == FogType.NONE;
        SunHour hour = SunHour.of(level.getSunAngle(partial));
        Matrix4f lens = event.getProjectionMatrix();
        float dry = 1.0f - 0.8f * level.getRainLevel(partial);
        return new LookCard.Frame(
            1.0f / lens.m00(), 1.0f / lens.m11(), lens.m22(), lens.m32(),
            event.getModelViewMatrix().transformDirection(hour.way()).normalize(), hour.low() * dry, hour.night(),
            sky ? open(level, camera.getBlockPosition()) * dry : 0.0f, sky ? mc.gameRenderer.getRenderDistance() : 0.0f,
            sky ? hour.glow() : 1.0f, full
        );
    }

    private static float open(ClientLevel level, BlockPos watcher) {
        float sees = level.getBrightness(LightLayer.SKY, watcher) / 15.0f;
        long now = System.nanoTime();
        open += (sees * sees - open) * (float) (1.0 - Math.exp((lastFrame - now) / (SETTLES * 1e9)));
        lastFrame = now;
        return open;
    }

    /** Null if this card cannot do it; it is tried once, and then the plain picture stays. */
    private static @Nullable LookCard card() {
        if (!tried) {
            tried = true;
            try {
                card = GL.getCapabilities().OpenGL33 ? new LookCard() : null;
            } catch (IllegalStateException e) {
                Neutron.LOGGER.warn("Our own shader does not run on this graphics card, so the picture stays plain", e);
            }
        }
        return card;
    }
}
