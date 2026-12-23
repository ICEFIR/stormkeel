package dev.projectneutron.neutron.client.mesh;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.nio.ByteBuffer;
import java.util.function.Consumer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Solid faces with block textures that stay on the graphics card. Each frame only their place and turn are sent. Colour and light are in the
 * corners, so a mesh is made anew when those change, when the textures are stitched anew, and when {@link #format} is another.
 *
 * <p>Only for the solid layer: shader packs show a kept copy of an added light far too bright. Render thread only.
 */
public final class SolidMesh implements AutoCloseable {
    private static final ByteBufferBuilder MEMORY = new ByteBufferBuilder(1 << 18), LITTLE = new ByteBufferBuilder(256);
    private static VertexFormat format = DefaultVertexFormat.BLOCK;

    private final VertexBuffer buffer;
    private final float reach;   // how far its farthest corner is from where it is put

    /** `faces` writes at least one face, four corners each, in the form of a block: place, colour, texture, light, normal. */
    SolidMesh(Consumer<VertexConsumer> faces) {
        BufferBuilder out = new BufferBuilder(MEMORY, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
        faces.accept(out);
        MeshData made = out.buildOrThrow();
        reach = reach(made);
        buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        buffer.bind();
        buffer.upload(made);
        VertexBuffer.unbind();
    }

    static float reach(MeshData mesh) {
        ByteBuffer corners = mesh.vertexBuffer();
        VertexFormat form = mesh.drawState().format();
        float most = 0;
        for (int i = 0; i < mesh.drawState().vertexCount(); i++) {
            int at = corners.position() + i * form.getVertexSize() + form.getOffset(VertexFormatElement.POSITION);
            most = Math.max(most, Vector3f.length(corners.getFloat(at), corners.getFloat(at + 4), corners.getFloat(at + 8)));
        }
        return most;
    }

    /** Whether fog falls on it here as on faces that are sent anew. */
    boolean fogIsRight(PoseStack.Pose pose) {
        return format != DefaultVertexFormat.BLOCK || fogIsRight(pose.pose(), reach, RenderSystem.getShaderFogShape(), RenderSystem.getShaderFogStart());
    }

    /**
     * The game's own shader measures fog before it turns a corner. Turned or not, a corner is as far off; but fog like a cylinder asks for its
     * height and its level distance apart, and those are others along the axes of something tilted, by many blocks far above or below it.
     */
    static boolean fogIsRight(Matrix4f pose, float reach, FogShape shape, float start) {
        return shape != FogShape.CYLINDER || Math.abs(pose.m11()) > 1 - 1e-6f || pose.getTranslation(new Vector3f()).length() + reach < start;
    }

    /** Draws at once, as a block entity's renderer is asked to. */
    void draw(PoseStack.Pose pose, float bright) {
        RenderType layer = RenderType.solid();
        layer.setupRenderState();
        ShaderInstance shader = RenderSystem.getShader();
        Matrix4f turn = new Matrix4f(pose.pose());
        // For its fog the game's own shader must hear apart from the turn how far off the mesh is.
        boolean apart = format == DefaultVertexFormat.BLOCK && shader.CHUNK_OFFSET != null;
        if (apart) {
            shader.CHUNK_OFFSET.set(offset(turn));
        }
        float[] tint = RenderSystem.getShaderColor().clone();
        RenderSystem.setShaderColor(tint[0] * bright, tint[1] * bright, tint[2] * bright, tint[3]);
        buffer.bind();
        buffer.drawWithShader(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(turn), RenderSystem.getProjectionMatrix(), shader);
        VertexBuffer.unbind();
        RenderSystem.setShaderColor(tint[0], tint[1], tint[2], tint[3]);
        if (apart) {
            shader.CHUNK_OFFSET.set(0f, 0f, 0f);
        }
        layer.clearRenderState();
    }

    /**
     * Takes the shift out of a pose and returns what a corner has to be shifted by before the turn, for the same place. So its distance from
     * the camera is right as well.
     */
    static Vector3f offset(Matrix4f pose) {
        Vector3f shift = pose.getTranslation(new Vector3f());
        pose.setTranslation(0, 0, 0);
        return new Matrix4f(pose).invert().transformPosition(shift);
    }

    @Override
    public void close() {
        buffer.close();
    }

    /** The form in which corners are made in this frame. It belongs to what a kept mesh looks like: switching shaders changes it. */
    static VertexFormat format() {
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
