package dev.projectneutron.neutron.client.mesh;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.function.Consumer;
import net.minecraft.client.renderer.RenderType;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Matrix4f;

/**
 * Solid faces with block textures that stay on the graphics card. Each frame only their place and turn are sent. Colour and light are in the
 * corners, so a mesh is made anew when those change, when the textures are stitched anew, and when {@link #format} is another.
 *
 * <p>Only for the solid layer: shader packs show a kept copy of an added light far too bright. Render thread only.
 */
public final class SolidMesh implements AutoCloseable {
    private static final ByteBufferBuilder MEMORY = new ByteBufferBuilder(1 << 18), LITTLE = new ByteBufferBuilder(256);
    private static VertexFormat format = DefaultVertexFormat.BLOCK;

    private final VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);

    /** `faces` writes at least one face, four corners each, in the form of a block: place, colour, texture, light, normal. */
    public SolidMesh(Consumer<VertexConsumer> faces) {
        BufferBuilder out = new BufferBuilder(MEMORY, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
        faces.accept(out);
        buffer.bind();
        buffer.upload(out.buildOrThrow());
        VertexBuffer.unbind();
    }

    /** Draws at once, as a block entity's renderer is asked to. */
    public void draw(PoseStack.Pose pose) {
        RenderType layer = RenderType.solid();
        layer.setupRenderState();
        buffer.bind();
        buffer.drawWithShader(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose.pose()), RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();
        layer.clearRenderState();
    }

    @Override
    public void close() {
        buffer.close();
    }

    /** The form in which corners are made in this frame. It belongs to what a kept mesh looks like: switching shaders changes it. */
    public static VertexFormat format() {
        return format;
    }

    /** Shader packs give every corner more than the game does. Which form is in use shows only in a buffer that is made now. */
    public static void onFrame(RenderFrameEvent.Pre event) {
        BufferBuilder out = new BufferBuilder(LITTLE, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
        for (int i = 0; i < 4; i++) {
            out.addVertex(i & 1, i >> 1, 0).setColor(-1).setUv(0, 0).setLight(0).setNormal(0, 0, 1);
        }
        try (MeshData made = out.buildOrThrow()) {
            format = made.drawState().format();
        }
    }
}
