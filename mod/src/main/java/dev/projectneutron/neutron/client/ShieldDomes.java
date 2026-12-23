package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.LinkedHashMap;
import java.util.Map;

/** The shields this client knows, and where they are drawn. Only the client's main thread uses this. */
final class ShieldDomes {
    /** From here on it is drawn with fewer pieces. */
    private static final double FAR = 96.0;
    private static final long START = System.nanoTime();

    /** Made with the first frame: it needs the game. */
    private static final class Paint {
        /** Lies over what is behind it, as added light would turn gold and orange white before a blue sky. Writes no depth, or it would hide smoke and clouds. */
        static final RenderType LIGHT = RenderType.create("neutron_shield", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 1 << 16, false, true,
            RenderType.CompositeState.builder()
                .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                .createCompositeState(false));
    }

    private static final class Shown {
        Dome dome;
        final ShieldLook look;

        Shown(Dome dome, ShieldLook look) {
            this.dome = dome;
            this.look = look;
        }
    }

    private static final Map<Integer, Shown> SHOWN = new LinkedHashMap<>();

    private ShieldDomes() {}

    private static float now() {
        return (System.nanoTime() - START) * 1.0e-9f;
    }

    static int count() {
        return SHOWN.size();
    }

    static void accept(NeutronShieldsPayload payload) {
        float now = now();
        if (payload.reset()) {
            SHOWN.clear();
        }
        payload.gone().forEach(SHOWN::remove);
        for (Dome dome : payload.placed()) {
            Shown shown = SHOWN.get(dome.id());
            if (shown == null) {
                SHOWN.put(dome.id(), new Shown(dome, new ShieldLook(dome.id(), dome.step(), !payload.reset(), now)));
            } else {
                shown.dome = dome;
            }
        }
        for (NeutronShieldsPayload.Hit hit : payload.hits()) {
            Shown shown = SHOWN.get(hit.id());
            if (shown != null) {
                shown.look.hit(new Vector3f(hit.x(), hit.y(), hit.z()), now);
            }
        }
        for (Dome dome : payload.placed()) { // after the hits, as it fails from the last one on
            SHOWN.get(dome.id()).look.strength(dome.step(), now);
        }
        for (NeutronShieldsPayload.Strength told : payload.told()) {
            Shown shown = SHOWN.get(told.id());
            if (shown != null) {
                shown.dome = shown.dome.withStep(told.step());
                shown.look.strength(told.step(), now);
            }
        }
    }

    static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        SHOWN.clear();
    }

    static void onRenderLevelStage(RenderLevelStageEvent event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || SHOWN.isEmpty() || level == null) {
            return;
        }
        Vec3 eye = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        VertexConsumer out = buffers.getBuffer(Paint.LIGHT);
        float now = now();
        float rest = 0.4f + 0.6f * level.getSkyDarken(event.getPartialTick().getGameTimeDeltaPartialTick(false)); // 0.2 at night, 1 by day
        for (Shown shown : SHOWN.values()) {
            Dome dome = shown.dome;
            Vec3 middle = inWorld(level, dome, 0, 0, 0);
            double reach = 1.2 * dome.radius(); // its tiles drop when it fails
            if (middle == null || dome.subLevelId() != Ships.GROUND && !Ships.get().isTrueToSize(level, dome.subLevelId()) || !middle.closerThan(eye, NeutronShieldsPayload.SEEN_FROM + dome.radius()) || !event.getFrustum().isVisible(AABB.ofSize(middle, 2.0 * reach, 2.0 * reach, 2.0 * reach))) {
                continue;
            }
            Vec3 x = inWorld(level, dome, 1, 0, 0);
            Vec3 y = inWorld(level, dome, 0, 1, 0);
            Vec3 z = inWorld(level, dome, 0, 0, 1);
            if (x != null && y != null && z != null) {
                draw(out, event.getPoseStack().last().pose(), shown.look, rest, dome, eye, middle, x.subtract(middle), y.subtract(middle), z.subtract(middle), now);
            }
        }
        buffers.endBatch(Paint.LIGHT);
    }

    /** So many blocks from the middle of the shield, along the axes of its ship. */
    static @Nullable Vec3 inWorld(@Nullable ClientLevel level, Dome dome, int x, int y, int z) {
        Vec3 aboard = dome.middle().add(x, y, z);
        return dome.subLevelId() == Ships.GROUND ? aboard : Ships.get().drawnAt(level, dome.subLevelId(), aboard);
    }

    /** @param x how the first axis of its ship lies in the world; `y` and `z` the others */
    static void draw(VertexConsumer out, Matrix4f pose, ShieldLook look, float rest, Dome dome, Vec3 eye, Vec3 middle, Vec3 x, Vec3 y, Vec3 z, float now) {
        // From the camera on: a float cannot hold places far from the origin.
        Vec3 away = middle.subtract(eye);
        float radius = dome.radius();
        Matrix4f toCamera = new Matrix4f(pose).mul(new Matrix4f(
            (float) x.x * radius, (float) x.y * radius, (float) x.z * radius, 0.0f,
            (float) y.x * radius, (float) y.y * radius, (float) y.z * radius, 0.0f,
            (float) z.x * radius, (float) z.y * radius, (float) z.z * radius, 0.0f,
            (float) away.x, (float) away.y, (float) away.z, 1.0f));
        Vector3f from = new Vector3f((float) -away.dot(x), (float) -away.dot(y), (float) -away.dot(z)).div(radius);
        int tiles = Math.max(6, Math.min(24, Math.round(1.3f * radius)));
        boolean far = away.lengthSqr() > FAR * FAR;
        look.draw((a, b, c, d, red, green, blue, alpha) -> {
            out.addVertex(toCamera, a.x, a.y, a.z).setColor(red, green, blue, alpha);
            out.addVertex(toCamera, b.x, b.y, b.z).setColor(red, green, blue, alpha);
            out.addVertex(toCamera, c.x, c.y, c.z).setColor(red, green, blue, alpha);
            out.addVertex(toCamera, d.x, d.y, d.z).setColor(red, green, blue, alpha);
        }, from, ShieldShape.of(dome.people(), far ? Math.max(5, tiles / 2) : tiles, far), rest, color(dome.shieldType()), now);
    }

    private static float[] color(int shieldType) {
        return switch (shieldType) {
            case 1 -> new float[]{1.00f, 0.80f, 0.22f};
            case 2 -> new float[]{0.76f, 0.32f, 1.00f};
            case 3 -> new float[]{1.00f, 0.54f, 0.16f};
            case 4 -> new float[]{0.20f, 0.92f, 0.52f};
            default -> new float[]{0.22f, 0.88f, 1.00f};
        };
    }
}
