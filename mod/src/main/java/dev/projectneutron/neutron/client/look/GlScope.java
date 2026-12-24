package dev.projectneutron.neutron.client.look;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import org.lwjgl.opengl.ARBDrawBuffersBlend;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL40C;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

/**
 * What {@link LookCard} changes in OpenGL, as it was before, and put back at the end whatever happens in between: whoever draws
 * after us must not notice. It is set through the game's own functions, as those remember what is bound. Only blending and the
 * colours that are written are not: each picture of a frame can have its own, we draw into the first alone, and the game's
 * functions would change all of them. What it remembers of the two is true again at the end.
 */
final class GlScope implements AutoCloseable {
    static final int TEXTURES = 7;
    /** Samplers of their own came with OpenGL 3.3, and the game asks only for 3.2. */
    private static final boolean SAMPLERS = GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_sampler_objects;

    private final int readFrame = GL33C.glGetInteger(GL33C.GL_READ_FRAMEBUFFER_BINDING);
    private final int drawFrame = GL33C.glGetInteger(GL33C.GL_DRAW_FRAMEBUFFER_BINDING);
    private final int program = GL33C.glGetInteger(GL33C.GL_CURRENT_PROGRAM);
    private final int corners = GL33C.glGetInteger(GL33C.GL_VERTEX_ARRAY_BINDING);
    private final int active = GL33C.glGetInteger(GL33C.GL_ACTIVE_TEXTURE);
    private final int[] textures = new int[TEXTURES];
    private final int[] deepTextures = new int[TEXTURES];
    private final int[] samplers = new int[TEXTURES];
    /** How pictures are read from memory: from which buffer, and with which gaps. */
    private static final int[] READING = {GL33C.GL_UNPACK_ALIGNMENT, GL33C.GL_UNPACK_ROW_LENGTH, GL33C.GL_UNPACK_IMAGE_HEIGHT, GL33C.GL_UNPACK_SKIP_PIXELS, GL33C.GL_UNPACK_SKIP_ROWS, GL33C.GL_UNPACK_SKIP_IMAGES, GL33C.GL_UNPACK_SWAP_BYTES};
    private final int[] reading = new int[READING.length];
    private final int readBuffer = GL33C.glGetInteger(GL33C.GL_PIXEL_UNPACK_BUFFER_BINDING);
    private final int[] view = new int[4];
    private final boolean blends = GL33C.glIsEnabledi(GL33C.GL_BLEND, 0);
    private final int blendColour = GL33C.glGetInteger(GL33C.GL_BLEND_EQUATION_RGB);
    private final int blendAlpha = GL33C.glGetInteger(GL33C.GL_BLEND_EQUATION_ALPHA);
    private final boolean testsDepth = GL33C.glIsEnabled(GL33C.GL_DEPTH_TEST);
    private final boolean culls = GL33C.glIsEnabled(GL33C.GL_CULL_FACE);
    private final boolean cuts = GL33C.glIsEnabled(GL33C.GL_SCISSOR_TEST);
    private final boolean writesDepth = GL33C.glGetBoolean(GL33C.GL_DEPTH_WRITEMASK);
    private final boolean[] writes = new boolean[4];

    GlScope() {
        GL33C.glGetIntegerv(GL33C.GL_VIEWPORT, view);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer mask = stack.malloc(4);
            GL33C.glGetBooleanv(GL33C.GL_COLOR_WRITEMASK, mask);
            for (int i = 0; i < 4; i++) {
                writes[i] = mask.get(i) != 0;
            }
        }
        for (int i = 0; i < TEXTURES; i++) {
            RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + i);
            textures[i] = GL33C.glGetInteger(GL33C.GL_TEXTURE_BINDING_2D);
            deepTextures[i] = GL33C.glGetInteger(GL33C.GL_TEXTURE_BINDING_3D);
            samplers[i] = SAMPLERS ? GL33C.glGetInteger(GL33C.GL_SAMPLER_BINDING) : 0;
            sampler(i, 0); // one that another mod has left there would change how we read
        }
        for (int i = 0; i < READING.length; i++) {
            reading[i] = GL33C.glGetInteger(READING[i]);
            GL33C.glPixelStorei(READING[i], i == 0 ? 1 : 0);
        }
        GL33C.glBindBuffer(GL33C.GL_PIXEL_UNPACK_BUFFER, 0);
        BufferUploader.reset();
        GL33C.glDisablei(GL33C.GL_BLEND, 0);
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        RenderSystem.disableScissor(); // it would also cut the copy
        RenderSystem.depthMask(false);
        GL33C.glColorMaski(0, true, true, true, true);
    }

    private static void sampler(int unit, int sampler) {
        if (SAMPLERS) {
            GL33C.glBindSampler(unit, sampler);
        }
    }

    /** For the first picture alone, wherever each can have its own: from OpenGL 4 on. Before that there is only one for all. */
    static void blendEquation(int colour, int alpha) {
        if (GL.getCapabilities().OpenGL40) {
            GL40C.glBlendEquationSeparatei(0, colour, alpha);
        } else if (GL.getCapabilities().GL_ARB_draw_buffers_blend) {
            ARBDrawBuffersBlend.glBlendEquationSeparateiARB(0, colour, alpha);
        } else {
            GL33C.glBlendEquationSeparate(colour, alpha);
        }
    }

    @Override
    public void close() {
        for (int i = 0; i < TEXTURES; i++) {
            RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + i);
            GlStateManager._bindTexture(textures[i]);
            GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, deepTextures[i]);
            sampler(i, samplers[i]);
        }
        for (int i = 0; i < READING.length; i++) {
            GL33C.glPixelStorei(READING[i], reading[i]);
        }
        GL33C.glBindBuffer(GL33C.GL_PIXEL_UNPACK_BUFFER, readBuffer);
        RenderSystem.activeTexture(active);
        GlStateManager._glUseProgram(program);
        BufferUploader.reset();
        GlStateManager._glBindVertexArray(corners);
        GlStateManager._glBindFramebuffer(GL33C.GL_READ_FRAMEBUFFER, readFrame);
        GlStateManager._glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, drawFrame);
        GlStateManager._viewport(view[0], view[1], view[2], view[3]);
        GL33C.glColorMaski(0, writes[0], writes[1], writes[2], writes[3]);
        RenderSystem.depthMask(writesDepth);
        blendEquation(blendColour, blendAlpha);
        if (blends) {
            GL33C.glEnablei(GL33C.GL_BLEND, 0);
        }
        if (testsDepth) {
            RenderSystem.enableDepthTest();
        }
        if (culls) {
            RenderSystem.enableCull();
        }
        if (cuts) {
            GlStateManager._enableScissorTest();
        }
    }
}
