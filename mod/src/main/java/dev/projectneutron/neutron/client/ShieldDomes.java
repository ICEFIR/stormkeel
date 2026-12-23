package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.compat.ShaderPacks;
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
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL13C;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The shields this client knows, and where they are drawn. Only the client's main thread uses this. */
final class ShieldDomes {
    /** From here on it is drawn with fewer pieces. */
    private static final double FAR = 96.0;
    /** So many are drawn at most while a shader pack is loaded: 4 to 7 ms a frame if all are near. */
    static final int MOST_BY_HAND = 32;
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
        float now = now();
        List<Placed> seen = new ArrayList<>();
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
            if (x != null && y != null && z != null && shown.look.isSeen(ShieldStyle.of(dome.people()), now)) {
                seen.add(Placed.of(shown.look, dome, eye, middle, x.subtract(middle), y.subtract(middle), z.subtract(middle)));
            }
        }
        if (seen.isEmpty()) {
            return;
        }
        float rest = 0.4f + 0.6f * level.getSkyDarken(event.getPartialTick().getGameTimeDeltaPartialTick(false)); // 0.2 at night, 1 by day
        Matrix4f pose = event.getPoseStack().last().pose();
        ShieldCard card = ShaderPacks.inUse() ? null : card();
        if (card == null) {
            byHand(seen, pose, rest, now);
            return;
        }
        BufferUploader.reset();
        Paint.LIGHT.setupRenderState();
        RenderSystem.disableCull();
        RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
        card.draw(new Matrix4f(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(pose), inOrder(seen), rest, now);
        RenderSystem.enableCull();
        Paint.LIGHT.clearRenderState();
        BufferUploader.reset();
    }

    /**
     * The order in which they lie over each other: by people and size, then as they came. It does not depend on where the camera
     * is, so nothing jumps when two of them change places in the view. In a crowd nobody sees a difference to far before near.
     */
    static List<Placed> inOrder(List<Placed> seen) {
        seen.sort(Comparator.comparingInt(Placed::rank));
        return seen;
    }

    /** Null if this card cannot do it; it is tried once. */
    private static @Nullable ShieldCard card() {
        if (!triedCard) {
            triedCard = true;
            try {
                card = GL.getCapabilities().OpenGL33 ? new ShieldCard() : null;
            } catch (IllegalStateException e) {
                Neutron.LOGGER.warn("The graphics card cannot draw shields by itself", e);
            }
        }
        return card;
    }

    private static @Nullable ShieldCard card;
    private static boolean triedCard;

    /**
     * With a shader pack our own shaders are not used, so the processor works out every piece and Minecraft draws them. That is
     * a hundred times slower: only the nearest shields are drawn, and the last of them are weak, so that none comes or goes at once.
     */
    private static void byHand(List<Placed> seen, Matrix4f pose, float rest, float now) {
        seen.sort(Comparator.comparingDouble(shield -> shield.away.lengthSqr()));
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        VertexConsumer out = buffers.getBuffer(Paint.LIGHT);
        for (int i = 0; i < Math.min(seen.size(), MOST_BY_HAND); i++) {
            draw(out, pose, seen.get(i), rest, lightByHand(i), now);
        }
        buffers.endBatch(Paint.LIGHT);
    }

    /** Of the shield with so many nearer ones, from 1 to nearly 0. */
    static float lightByHand(int nearer) {
        return Math.min(1.0f, (MOST_BY_HAND - nearer) / (0.25f * MOST_BY_HAND));
    }

    /** So many blocks from the middle of the shield, along the axes of its ship. */
    static @Nullable Vec3 inWorld(@Nullable ClientLevel level, Dome dome, int x, int y, int z) {
        Vec3 aboard = dome.middle().add(x, y, z);
        return dome.subLevelId() == Ships.GROUND ? aboard : Ships.get().drawnAt(level, dome.subLevelId(), aboard);
    }

    /**
     * A shield as the camera sees it.
     *
     * @param rank by this they lie over each other: the same from everywhere, and equal for those that share their pieces
     * @param away from the camera to its middle
     * @param x    how the first axis of its ship lies in the world, one radius long; `y` and `z` the others
     * @param eye  where the camera is, from its middle along those axes, in radii
     */
    record Placed(ShieldLook look, int rank, ShieldShape shape, ShieldStyle style, float[] crystal, Vec3 away, Vector3f x, Vector3f y, Vector3f z, Vector3f eye) {
        static Placed of(ShieldLook look, Dome dome, Vec3 eye, Vec3 middle, Vec3 x, Vec3 y, Vec3 z) {
            Vec3 away = middle.subtract(eye); // from the camera on: a float cannot hold places far from the origin
            float radius = dome.radius();
            int tiles = Math.max(6, Math.min(24, Math.round(1.3f * radius)));
            boolean far = away.lengthSqr() > FAR * FAR;
            return new Placed(look, dome.people().ordinal() << 8 | tiles, ShieldShape.of(dome.people(), far ? Math.max(5, tiles / 2) : tiles, far), ShieldStyle.of(dome.people()), color(dome.shieldType()),
                away, x.toVector3f().mul(radius), y.toVector3f().mul(radius), z.toVector3f().mul(radius),
                new Vector3f((float) -away.dot(x), (float) -away.dot(y), (float) -away.dot(z)).div(radius));
        }
    }

    /** @param share of its light */
    static void draw(VertexConsumer out, Matrix4f pose, Placed shield, float rest, float share, float now) {
        Matrix4f toCamera = new Matrix4f(pose).mul(new Matrix4f(
            shield.x.x, shield.x.y, shield.x.z, 0.0f,
            shield.y.x, shield.y.y, shield.y.z, 0.0f,
            shield.z.x, shield.z.y, shield.z.z, 0.0f,
            (float) shield.away.x, (float) shield.away.y, (float) shield.away.z, 1.0f));
        shield.look.draw((a, b, c, d, red, green, blue, alpha) -> {
            out.addVertex(toCamera, a.x, a.y, a.z).setColor(red, green, blue, share * alpha);
            out.addVertex(toCamera, b.x, b.y, b.z).setColor(red, green, blue, share * alpha);
            out.addVertex(toCamera, c.x, c.y, c.z).setColor(red, green, blue, share * alpha);
            out.addVertex(toCamera, d.x, d.y, d.z).setColor(red, green, blue, share * alpha);
        }, shield.eye, shield.shape, shield.style, rest, shield.crystal, now);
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
