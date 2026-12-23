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
import dev.projectneutron.neutron.sim.ShieldBody;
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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The shields this client knows, and where they are drawn. Only the client's main thread uses this. */
final class ShieldDomes {
    /** So many are drawn at most while a shader pack is loaded. */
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
                SHOWN.put(dome.id(), new Shown(dome, new ShieldLook(dome.step(), !payload.reset(), now)));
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
        for (Shown shown : shownNow(now)) {
            Dome dome = shown.dome;
            Vec3 middle = inWorld(level, dome, 0, 0, 0);
            double reach = dome.body().reach();
            if (middle == null || dome.subLevelId() != Ships.GROUND && !Ships.get().isTrueToSize(level, dome.subLevelId()) || !middle.closerThan(eye, NeutronShieldsPayload.SEEN_FROM + reach) || !event.getFrustum().isVisible(AABB.ofSize(middle, 2.0 * reach, 2.0 * reach, 2.0 * reach))) {
                continue;
            }
            Vec3 x = inWorld(level, dome, 1, 0, 0);
            Vec3 y = inWorld(level, dome, 0, 1, 0);
            Vec3 z = inWorld(level, dome, 0, 0, 1);
            if (x != null && y != null && z != null) {
                seen.add(Placed.of(shown.look, dome, eye, middle, x.subtract(middle), y.subtract(middle), z.subtract(middle)));
            }
        }
        if (seen.isEmpty()) {
            return;
        }
        float day = Math.clamp((level.getSkyDarken(event.getPartialTick().getGameTimeDeltaPartialTick(false)) - 0.5f) * 2.0f, 0.0f, 1.0f);
        Matrix4f pose = event.getPoseStack().last().pose();
        ShieldLight light = ShaderPacks.inUse() ? null : light();
        if (light == null) {
            byHand(seen, pose, now);
            return;
        }
        BufferUploader.reset();
        Paint.LIGHT.setupRenderState();
        RenderSystem.disableCull();
        light.draw(new Matrix4f(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(pose), inOrder(seen), day, now);
        light.keepOnly(SHOWN.values().stream().map(shown -> shown.dome.body()).collect(Collectors.toSet()));
        RenderSystem.enableCull();
        Paint.LIGHT.clearRenderState();
        BufferUploader.reset();
    }

    /**
     * What there is to draw. All projectors of a ship have the same body round her, so only one is seen: the first that stands, as
     * that one takes the hits. One that is just breaking is seen as well.
     */
    private static List<Shown> shownNow(float now) {
        List<Shown> all = new ArrayList<>();
        Map<Long, Shown> first = new HashMap<>();
        for (Shown shown : SHOWN.values()) {
            if (shown.look.isSeen(ShieldStyle.of(shown.dome.people(), shown.dome.shieldType()), now)) {
                all.add(shown);
                if (shown.look.stands() && isRoundShip(shown.dome)) {
                    first.merge(shown.dome.subLevelId(), shown, (a, b) -> a.dome.id() < b.dome.id() ? a : b);
                }
            }
        }
        all.removeIf(shown -> shown.look.stands() && isRoundShip(shown.dome) && first.get(shown.dome.subLevelId()) != shown);
        return all;
    }

    private static boolean isRoundShip(Dome dome) {
        return dome.subLevelId() != Ships.GROUND && !dome.body().isBall();
    }

    /** The order in which they lie over each other: the ovals, then the stones, each as they came. It does not depend on where the camera is, so nothing jumps. */
    static List<Placed> inOrder(List<Placed> seen) {
        seen.sort(Comparator.comparingInt((Placed shield) -> shield.body().isStone() ? 1 : 0).thenComparingInt(Placed::id));
        return seen;
    }

    /** Null if this card cannot do it; it is tried once. */
    private static @Nullable ShieldLight light() {
        if (!triedLight) {
            triedLight = true;
            try {
                light = GL.getCapabilities().OpenGL33 ? new ShieldLight() : null;
            } catch (IllegalStateException e) {
                Neutron.LOGGER.warn("The graphics card cannot draw shields by itself", e);
            }
        }
        return light;
    }

    private static @Nullable ShieldLight light;
    private static boolean triedLight;

    /**
     * With a shader pack our own shaders are not used, so the processor works out every piece and Minecraft draws them. Only the
     * nearest shields are drawn, and the last of them are weak, so that none comes or goes at once.
     */
    private static void byHand(List<Placed> seen, Matrix4f pose, float now) {
        seen.sort(Comparator.comparingDouble(shield -> shield.away.lengthSqr()));
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        VertexConsumer out = buffers.getBuffer(Paint.LIGHT);
        for (int i = 0; i < Math.min(seen.size(), MOST_BY_HAND); i++) {
            ShieldByHand.draw(out, pose, seen.get(i), lightByHand(i), now);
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
     * @param away from the camera to its middle
     * @param x    how the first axis of its ship lies in the world, one long; `y` and `z` the others
     * @param eye  where the camera is, from its middle along those axes
     */
    record Placed(int id, ShieldLook look, ShieldBody body, ShieldStyle style, Vec3 away, Vec3 x, Vec3 y, Vec3 z, Vec3 eye) {
        static Placed of(ShieldLook look, Dome dome, Vec3 eye, Vec3 middle, Vec3 x, Vec3 y, Vec3 z) {
            Vec3 away = middle.subtract(eye); // from the camera on: a float cannot hold places far from the origin
            return new Placed(dome.id(), look, dome.body().aroundMiddle(), ShieldStyle.of(dome.people(), dome.shieldType()), away, x, y, z, new Vec3(-away.dot(x), -away.dot(y), -away.dot(z)));
        }

        boolean showsSigns() {
            return style.ripple() == ShieldStyle.Ripple.SIGN && body.isStone();
        }

        /** Where one of the last hits is: the number of the face for a sign, else the place on the shield. */
        Vec3 hit(int number) {
            Vec3 way = new Vec3(look.towards(number));
            if (!body.isStone()) {
                return way.scale(1.0 / way.multiply(1.0 / body.half().x, 1.0 / body.half().y, 1.0 / body.half().z).length());
            }
            int face = 0;
            double most = 0.0; // the face that the way from the middle leaves through
            for (int i = 0; i < body.faces().size(); i++) {
                double reach = way.dot(body.faces().get(i).outward()) / body.faces().get(i).distance();
                if (reach > most) {
                    most = reach;
                    face = i;
                }
            }
            return showsSigns() ? new Vec3(face, 0, 0) : way.scale(1.0 / most);
        }

        /** From along the axes of the ship to the camera's. */
        Matrix4f toCamera(Matrix4f pose) {
            return new Matrix4f(pose).mul(new Matrix4f(
                (float) x.x, (float) x.y, (float) x.z, 0.0f,
                (float) y.x, (float) y.y, (float) y.z, 0.0f,
                (float) z.x, (float) z.y, (float) z.z, 0.0f,
                (float) away.x, (float) away.y, (float) away.z, 1.0f));
        }
    }
}
