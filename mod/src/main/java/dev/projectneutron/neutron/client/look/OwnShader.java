package dev.projectneutron.neutron.client.look;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.projectneutron.neutron.compat.ShaderPacks;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.material.FogType;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Stormkeel's own shader (D-090): on by default, and it steps aside as soon as a shader pack draws the world. */
public final class OwnShader {
    /** So long, in seconds, until the eye has got used to most of a new place: a doorway is no switch. */
    private static final double SETTLES = 0.4;

    private static final LookSwitch<LookCard> SWITCH = new LookSwitch<>(LookOption::chosen, ShaderPacks::inUse, LookCard::new, LookCard::release, LookCard::close);
    private static float open = 1.0f;
    private static float room;
    private static boolean plainLamps;
    private static long lastFrame;

    private OwnShader() {}

    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || mc.level == null || !SWITCH.isOn()) {
            return;
        }
        try (GlScope before = new GlScope()) {
            SWITCH.finish(card -> {
                card.draw(mc.getMainRenderTarget(), frame(mc, mc.level, event, LookOption.chosen() == LookOption.FULL));
                plainLamps = card.plainLamps();
                room = Math.max(card.indoors(), 1.0f - Mth.clampedMap(open, 0.45f, 0.9f, 0.0f, 1.0f));
            });
        }
    }

    /** Whether our light shines: not beside a shader pack, nor after a fault. */
    public static boolean isOn() {
        return SWITCH.isOn();
    }

    /** Whether lamps are ours too. If their maps have failed, the game's own light stays in all its parts. */
    public static boolean lightsLamps() {
        return SWITCH.isOn() && !plainLamps;
    }

    /** Whether the watcher stands in a room, of a ship or on the land, from 0 to 1. */
    public static float indoors() {
        return room;
    }

    /** Turns the game's sky onto the path of the light, as long as our light shines. */
    public static void tilt(PoseStack sky, ClientLevel level, float partial) {
        if (SWITCH.isOn()) {
            tilted(sky, level.getSunAngle(partial));
        }
    }

    /**
     * Paints our own sky, as long as our light shines.
     *
     * @param view  from the world's directions into the camera's
     * @param below after sun, moon and stars: over what has set
     */
    public static void paintSky(ClientLevel level, Camera camera, Matrix4f view, Matrix4f lens, float partial, boolean below) {
        if (isInAir(level, camera) && SWITCH.isOn()) {
            try (GlScope before = new GlScope()) {
                SWITCH.draw(card -> card.sky(SkyNow.of(level, camera.getPosition(), partial), lens, view, below));
            }
        }
    }

    /**
     * On a tilted path the square of the sun would lean. So it is also turned about its own middle, until two of its edges are level.
     *
     * @param sky      as the game has it after its quarter turn, just before it turns it to the hour
     * @param sunAngle by which it will do so
     */
    static void tilted(PoseStack sky, float sunAngle) {
        Vector3f up = sky.last().pose().transformDirection(new Vector3f(0.0f, 1.0f, 0.0f)); // the world's, as the camera sees it: the quarter turn leaves it alone
        sky.mulPose(Axis.ZN.rotation(SunHour.TOWARDS_SOUTH));
        Quaternionf hour = Axis.XP.rotation(sunAngle);
        Matrix4f there = new Matrix4f(sky.last().pose()).rotate(hour);
        Vector3f sun = there.transformDirection(new Vector3f(0.0f, 1.0f, 0.0f)), level = up.cross(sun);
        double turn = Math.atan2(-level.dot(there.transformDirection(new Vector3f(0.0f, 0.0f, 1.0f))), level.dot(there.transformDirection(new Vector3f(1.0f, 0.0f, 0.0f))));
        sky.mulPose(new Quaternionf(hour).rotateY((float) turn).mul(hour.conjugate(new Quaternionf())));
    }

    /**
     * The game's own fog hides everything at the view distance, ships too. While our light shines the land fades in our last step alone, where ships
     * can be told from it. Not before that step has worked with this setting, or the land would end in a hard edge for a frame.
     */
    public static void onFog(ViewportEvent.RenderFog event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getMode() == FogRenderer.FogMode.FOG_TERRAIN && mc.level != null && mc.level.dimensionType().hasSkyLight()
            && event.getFarPlaneDistance() >= mc.gameRenderer.getRenderDistance() // else it is that of blindness or of a boss
            && isInAir(mc.level, event.getCamera()) && SWITCH.isProven()) {
            event.setNearPlaneDistance(1.0e7f);
            event.setFarPlaneDistance(2.0e7f);
            event.setCanceled(true); // only then the game takes the numbers
        }
    }

    /** The game itself knows only its own water, lava and snow; a pond of ours has its own fog too. */
    private static boolean isInAir(ClientLevel level, Camera camera) {
        return camera.getFluidInCamera() == FogType.NONE && !Immersion.isBelowSurface(level, camera.getPosition());
    }

    public static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        SWITCH.rest();
    }

    /** The game has worked out new light in this part of the level, or of a ship. On the thread that draws. */
    public static void onLightChanged(int partX, int partY, int partZ) {
        SWITCH.holds(card -> card.lightChanged(partX, partY, partZ));
    }

    /** Machines and still models have been read anew: no shadow may show the old ones. On the thread that draws. */
    public static void onReload(ResourceManager files) {
        SWITCH.rest();
    }

    private static LookCard.Frame frame(Minecraft mc, ClientLevel level, RenderLevelStageEvent event, boolean full) {
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Camera camera = event.getCamera();
        boolean sky = level.dimensionType().hasSkyLight() && isInAir(level, camera);
        SunHour hour = SunHour.of(level.getSunAngle(partial));
        Lens lens = Lens.of(event.getProjectionMatrix());
        Matrix4f view = lens.sways().mul(event.getModelViewMatrix(), new Matrix4f());
        float dry = 1.0f - 0.8f * level.getRainLevel(partial), seen = sky ? open(level, camera.getBlockPosition()) : 0.0f;
        return new LookCard.Frame(
            lens.wide(), lens.high(), lens.depthA(), lens.depthB(),
            view.transformDirection(hour.way()).normalize(), view.transformDirection(new Vector3f(0.0f, 1.0f, 0.0f)).normalize(),
            view.transformDirection(new Vector3f(1.0f, 0.0f, 0.0f)).normalize(), hour.low() * dry, hour.night(),
            seen * dry, sky ? mc.gameRenderer.getRenderDistance() : 0.0f,
            blind(camera) ? 0.0f : Mth.lerp(seen, 1.0f, hour.glow()),
            level.dimensionType().hasSkyLight() ? Mth.clampedMap(level.getSkyDarken(partial), 0.2f, 1.0f, 0.0f, 1.0f) : 0.0f, full,
            SkyNow.of(level, camera.getPosition(), partial), level, camera.getPosition(), view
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
