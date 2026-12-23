package dev.projectneutron.neutron.client.module;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.module.Wing;
import dev.projectneutron.neutron.module.WingShape.Pose;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.TextureAtlasStitchedEvent;
import org.joml.Matrix4f;

/**
 * The faces of each wing at rest, kept on the graphics card. Only the wing's own renderer draws them, in the place of the ones it would
 * send, so a wing can neither be missing nor be there twice.
 */
public final class WingAtRest {
    /** All that the finished faces depend on. */
    record Look(int heard, Direction out, Pose pose, double opened, List<Integer> light, VertexFormat format) {}

    private record Two(VertexBuffer solid, VertexBuffer shining) implements AutoCloseable {
        @Override
        public void close() {
            solid.close();
            shining.close();
        }
    }

    private static final Kept<ModuleFootEntity, Look, Two> KEPT = new Kept<>();
    private static final ByteBufferBuilder MEMORY = new ByteBufferBuilder(1 << 18), LITTLE = new ByteBufferBuilder(256);
    private static VertexFormat format = DefaultVertexFormat.BLOCK;

    private WingAtRest() {}

    /** Draws at once, with the state of the two layers. `faces` writes the solid ones or those that shine, counted from the foot's corner. */
    static void draw(ModuleFootEntity foot, List<Integer> light, PoseStack pose, boolean near, BiConsumer<Boolean, VertexConsumer> faces) {
        Wing wing = foot.wing();
        Two two = KEPT.of(foot, new Look(wing.heard(), wing.out(), wing.pose(), wing.opened(0), light, format), () -> new Two(make(RenderType.solid(), out -> faces.accept(false, out)), make(WingRenderer.shining(), out -> faces.accept(true, out))));
        draw(two.solid, RenderType.solid(), pose);
        if (near) {
            draw(two.shining, WingRenderer.shining(), pose);
        }
    }

    private static VertexBuffer make(RenderType layer, Consumer<VertexConsumer> faces) {
        BufferBuilder out = new BufferBuilder(MEMORY, layer.mode(), layer.format());
        faces.accept(out);
        VertexBuffer made = new VertexBuffer(VertexBuffer.Usage.STATIC);
        made.bind();
        made.upload(out.buildOrThrow());
        VertexBuffer.unbind();
        return made;
    }

    private static void draw(VertexBuffer mesh, RenderType layer, PoseStack pose) {
        layer.setupRenderState();
        mesh.bind();
        mesh.drawWithShader(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose.last().pose()), RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();
        layer.clearRenderState();
    }

    /** It stirs, and is sent anew each frame until it rests again. */
    static void stirs(ModuleFootEntity foot) {
        KEPT.drop(foot);
    }

    /** Shader packs give every vertex more than the game does. Which form is in use shows only in a buffer that is made now. */
    public static void onFrame(RenderFrameEvent.Pre event) {
        BufferBuilder out = new BufferBuilder(LITTLE, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
        for (int i = 0; i < 4; i++) {
            out.addVertex(i & 1, i >> 1, 0).setColor(-1).setUv(0, 0).setLight(0).setNormal(0, 0, 1);
        }
        try (MeshData made = out.buildOrThrow()) {
            format = made.drawState().format();
        }
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        KEPT.dropIf(foot -> foot.isRemoved() || foot.getLevel() != Minecraft.getInstance().level);
    }

    /** The places of the textures may be others now. */
    public static void onTextures(TextureAtlasStitchedEvent event) {
        RenderSystem.recordRenderCall(() -> KEPT.dropIf(foot -> true));
    }
}
