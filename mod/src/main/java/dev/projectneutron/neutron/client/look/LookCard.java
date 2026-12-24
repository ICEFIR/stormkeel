package dev.projectneutron.neutron.client.look;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL33C;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Our own shader on the graphics card, in plain OpenGL 3.3: it takes the finished picture of the world and its depths, and
 * writes the picture anew. Binds go through the game's own functions, as those remember what is bound.
 */
final class LookCard {
    /** What the last step is told about this frame. {@code gone}: in blocks, 0 where there is no sky. */
    record Frame(float wide, float high, float depthA, float depthB, Vector3f sunWay, float low, float night, float open, float gone, float glow, boolean full) {}

    private static final class Program {
        final int id = GL33C.glCreateProgram();

        Program(String... pieces) {
            attach(GL33C.GL_VERTEX_SHADER, text("screen.vsh"));
            StringBuilder all = new StringBuilder();
            for (String piece : pieces) {
                all.append(text(piece)).append('\n');
            }
            attach(GL33C.GL_FRAGMENT_SHADER, all.toString());
            GL33C.glLinkProgram(id);
            if (GL33C.glGetProgrami(id, GL33C.GL_LINK_STATUS) == 0) {
                throw new IllegalStateException(GL33C.glGetProgramInfoLog(id));
            }
            GlStateManager._glUseProgram(id);
            String[] textures = {"picture", "depths", "near", "wide"};
            for (int i = 0; i < textures.length; i++) {
                GL33C.glUniform1i(at(textures[i]), i);
            }
        }

        private void attach(int kind, String text) {
            int shader = GL33C.glCreateShader(kind);
            GL33C.glShaderSource(shader, "#version 330 core\n" + text);
            GL33C.glCompileShader(shader);
            if (GL33C.glGetShaderi(shader, GL33C.GL_COMPILE_STATUS) == 0) {
                throw new IllegalStateException(GL33C.glGetShaderInfoLog(shader));
            }
            GL33C.glAttachShader(id, shader);
            GL33C.glDeleteShader(shader);
        }

        int at(String uniform) {
            return GL33C.glGetUniformLocation(id, uniform); // -1 for one it does not need, and OpenGL ignores that
        }
    }

    /** A picture that can be drawn into and read. */
    private static final class Picture {
        final int wide;
        final int high;
        final int texture = GlStateManager._genTexture();
        final int frame = GL33C.glGenFramebuffers();

        Picture(int wide, int high) {
            this.wide = Math.max(1, wide);
            this.high = Math.max(1, high);
            GlStateManager._bindTexture(texture);
            GL33C.glTexImage2D(GL33C.GL_TEXTURE_2D, 0, GL33C.GL_RGBA8, this.wide, this.high, 0, GL33C.GL_RGBA, GL33C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            for (int kind : new int[] {GL33C.GL_TEXTURE_MIN_FILTER, GL33C.GL_TEXTURE_MAG_FILTER}) {
                GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, kind, GL33C.GL_LINEAR);
            }
            for (int side : new int[] {GL33C.GL_TEXTURE_WRAP_S, GL33C.GL_TEXTURE_WRAP_T}) {
                GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, side, GL33C.GL_CLAMP_TO_EDGE);
            }
            into(frame, texture);
        }

        void delete() {
            GlStateManager._deleteTexture(texture);
            GlStateManager._glDeleteFramebuffers(frame);
        }
    }

    static String text(String file) {
        try (InputStream in = LookCard.class.getResourceAsStream("/assets/neutron/shaders/look/" + file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void into(int frame, int texture) {
        GlStateManager._glBindFramebuffer(GL33C.GL_FRAMEBUFFER, frame);
        GlStateManager._glFramebufferTexture2D(GL33C.GL_FRAMEBUFFER, GL33C.GL_COLOR_ATTACHMENT0, GL33C.GL_TEXTURE_2D, texture, 0);
    }

    private final Program lights = new Program("common.glsl", "lights.fsh");
    private final Program soft = new Program("soft.fsh");
    private final Program last = new Program("common.glsl", "sun.glsl", "last.fsh");
    /** It draws no corners of its own, but OpenGL wants one of these bound. */
    private final int nothing = GL33C.glGenVertexArrays();
    /** The game's picture without its depths: these are read while it is written, and may not hang on the same frame. */
    private final int out = GL33C.glGenFramebuffers();
    private int outTexture;
    /** The finished picture as it was; then what shines, at a third and at a twelfth of its size, each with a second one to blur by. */
    private Picture whole;
    private Picture near;
    private Picture nearToo;
    private Picture wide;
    private Picture wideToo;

    /** @throws IllegalStateException if this card or its driver cannot do it */
    LookCard() {}

    void draw(RenderTarget game, Frame frame) {
        BufferUploader.reset();
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.activeTexture(GL33C.GL_TEXTURE0);
        fit(game);
        GlStateManager._glBindFramebuffer(GL33C.GL_READ_FRAMEBUFFER, game.frameBufferId);
        GlStateManager._glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, whole.frame);
        GL33C.glBlitFramebuffer(0, 0, game.width, game.height, 0, 0, game.width, game.height, GL33C.GL_COLOR_BUFFER_BIT, GL33C.GL_NEAREST);
        GlStateManager._glBindVertexArray(nothing);

        GlStateManager._glUseProgram(lights.id);
        GL33C.glUniform2f(lights.at("pixel"), 1.0f / near.wide, 1.0f / near.high);
        pass(near.frame, near.wide, near.high, whole.texture, game.getDepthTextureId());
        GlStateManager._glUseProgram(soft.id);
        blur(near, nearToo, near);
        blur(near, wideToo, wide);
        blur(wide, wideToo, wide);

        GlStateManager._glUseProgram(last.id);
        GL33C.glUniform2f(last.at("pixel"), 1.0f / game.width, 1.0f / game.height);
        GL33C.glUniform4f(last.at("lens"), frame.wide, frame.high, frame.depthA, frame.depthB);
        GL33C.glUniform3f(last.at("sunWay"), frame.sunWay.x, frame.sunWay.y, frame.sunWay.z);
        GL33C.glUniform1f(last.at("low"), frame.low);
        GL33C.glUniform1f(last.at("night"), frame.night);
        GL33C.glUniform1f(last.at("open"), frame.open);
        GL33C.glUniform1f(last.at("gone"), frame.gone);
        GL33C.glUniform1f(last.at("glow"), frame.glow);
        GL33C.glUniform1i(last.at("full"), frame.full ? 1 : 0);
        pass(out, game.width, game.height, whole.texture, game.getDepthTextureId(), near.texture, wide.texture);

        for (int i = 3; i >= 0; i--) {
            RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + i);
            GlStateManager._bindTexture(0);
        }
        GlStateManager._glUseProgram(0);
        GlStateManager._glBindVertexArray(0);
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.enableDepthTest();
        game.bindWrite(true);
        BufferUploader.reset();
    }

    /** First across, then upwards; {@code to} may be the same as {@code from}. */
    private void blur(Picture from, Picture between, Picture to) {
        GL33C.glUniform2f(soft.at("way"), 1.0f / between.wide, 0.0f);
        pass(between.frame, between.wide, between.high, from.texture);
        GL33C.glUniform2f(soft.at("way"), 0.0f, 1.0f / to.high);
        pass(to.frame, to.wide, to.high, between.texture);
    }

    private static void pass(int frame, int wide, int high, int... textures) {
        for (int i = 0; i < textures.length; i++) {
            RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + i);
            GlStateManager._bindTexture(textures[i]);
            GL33C.glBindSampler(i, 0); // other mods may have left one there
        }
        GlStateManager._glBindFramebuffer(GL33C.GL_FRAMEBUFFER, frame);
        GlStateManager._viewport(0, 0, wide, high);
        GL33C.glDrawArrays(GL33C.GL_TRIANGLES, 0, 3);
    }

    private void fit(RenderTarget game) {
        if (whole == null || whole.wide != game.width || whole.high != game.height) {
            if (whole != null) {
                for (Picture old : new Picture[] {whole, near, nearToo, wide, wideToo}) {
                    old.delete();
                }
            }
            whole = new Picture(game.width, game.height);
            near = new Picture(game.width / 3, game.height / 3);
            nearToo = new Picture(near.wide, near.high);
            wide = new Picture(game.width / 12, game.height / 12);
            wideToo = new Picture(wide.wide, wide.high);
            outTexture = 0;
        }
        if (outTexture != game.getColorTextureId()) {
            outTexture = game.getColorTextureId();
            into(out, outTexture);
        }
    }
}
