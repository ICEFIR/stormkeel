package dev.projectneutron.neutron.client.look;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL33C;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Our own shader on the graphics card, in plain OpenGL 3.2, which is all the game asks for: it takes the finished picture of the
 * world and its depths, and writes the picture anew. Only its very last draw touches the game's picture, and only once
 * everything before it is known to be sound. To be used inside a {@link GlScope}.
 */
final class LookCard implements AutoCloseable {
    /** What the last step is told about this frame. {@code gone}: in blocks, 0 where there is no sky. */
    record Frame(float wide, float high, float depthA, float depthB, Vector3f sunWay, Vector3f upWay, float low, float night, float open, float gone, float glow, boolean full, Level level, Vec3 eye, Matrix4f view) {}

    /** The unit of the first of the two maps of a ship. */
    private static final int CELLS = 5;
    /** Nanoseconds between two questions for a fault, as each makes the processor wait. */
    private static final long ASKS = 1_000_000_000L;

    private static final class Program {
        private static final String[] TEXTURES = {"picture", "depths", "near", "wide", "reached", "cells", "coarse"};
        final int id = GL33C.glCreateProgram();
        private final Map<String, Integer> places = new HashMap<>();

        Program(String... pieces) {
            try {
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
                for (int i = 0; i < TEXTURES.length; i++) {
                    GL33C.glUniform1i(at(TEXTURES[i]), i);
                }
            } catch (RuntimeException e) {
                GL33C.glDeleteProgram(id);
                throw e;
            }
        }

        private void attach(int kind, String text) {
            int shader = GL33C.glCreateShader(kind);
            try {
                GL33C.glShaderSource(shader, "#version 150 core\n" + text);
                GL33C.glCompileShader(shader);
                if (GL33C.glGetShaderi(shader, GL33C.GL_COMPILE_STATUS) == 0) {
                    throw new IllegalStateException(GL33C.glGetShaderInfoLog(shader));
                }
                GL33C.glAttachShader(id, shader);
            } finally {
                GL33C.glDeleteShader(shader); // a program that has it keeps it until it goes itself
            }
        }

        int at(String uniform) {
            return places.computeIfAbsent(uniform, name -> GL33C.glGetUniformLocation(id, name)); // -1 for one it does not need, and OpenGL ignores that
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
        }

        void delete() {
            GlStateManager._glDeleteFramebuffers(frame);
            GlStateManager._deleteTexture(texture);
        }
    }

    /** All pictures of our own for one size of the game's. */
    private static final class Pictures {
        private final List<Picture> made = new ArrayList<>();
        final Picture whole;
        /** What shines, at a third and at a twelfth of the size, each with a second one to blur by. */
        final Picture near;
        final Picture nearToo;
        final Picture wide;
        final Picture wideToo;
        /** Where the light of sun or moon arrives, at half the size. */
        final Picture reached;

        Pictures(int wideGame, int highGame) {
            while (GL33C.glGetError() != GL33C.GL_NO_ERROR) {
                // faults of others that nobody has asked for yet
            }
            try {
                whole = make(wideGame, highGame);
                near = make(wideGame / 3, highGame / 3);
                nearToo = make(wideGame / 3, highGame / 3);
                wide = make(wideGame / 12, highGame / 12);
                wideToo = make(wideGame / 12, highGame / 12);
                reached = make(wideGame / 2, highGame / 2);
            } catch (RuntimeException e) {
                delete();
                throw e;
            }
        }

        private Picture make(int wide, int high) {
            Picture picture = new Picture(wide, high);
            made.add(picture);
            sound("a picture of " + picture.wide + " x " + picture.high); // a card without room says so only here
            attach(picture.frame, picture.texture);
            return picture;
        }

        void delete() {
            made.forEach(Picture::delete);
            made.clear();
        }
    }

    static String text(String file) {
        try (InputStream in = LookCard.class.getResourceAsStream("/assets/neutron/shaders/look/" + file)) {
            if (in == null) {
                throw new IllegalStateException(file + " is missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void sound(String what) {
        int fault = GL33C.glGetError();
        if (fault != GL33C.GL_NO_ERROR) {
            throw new IllegalStateException(what + ": OpenGL reports fault " + fault);
        }
    }

    private static void attach(int frame, int texture) {
        GlStateManager._glBindFramebuffer(GL33C.GL_FRAMEBUFFER, frame);
        GlStateManager._glFramebufferTexture2D(GL33C.GL_FRAMEBUFFER, GL33C.GL_COLOR_ATTACHMENT0, GL33C.GL_TEXTURE_2D, texture, 0);
        int state = GL33C.glCheckFramebufferStatus(GL33C.GL_FRAMEBUFFER);
        if (state != GL33C.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("a picture cannot be drawn into, state " + state);
        }
    }

    private @Nullable Program lights;
    private @Nullable Program soft;
    private @Nullable Program shadow;
    private @Nullable Program last;
    /** Whatever goes wrong with the shadows, the rest of the light stays. */
    private final Fuse shadows = new Fuse("The shadows of ships");
    private @Nullable GlMapCard mapCard;
    private @Nullable ShipMaps ships;
    private long asked = System.nanoTime() - ASKS;
    /** It draws no corners of its own, but OpenGL wants one of these bound. */
    private final int nothing = GL33C.glGenVertexArrays();
    /** The game's picture without its depths: these are read while it is written, and may not hang on the same frame. */
    private final int out = GL33C.glGenFramebuffers();
    private @Nullable Pictures pictures;

    /** @throws IllegalStateException if this card or its driver cannot do it; then nothing of it is left behind */
    LookCard() {
        try {
            lights = new Program("common.glsl", "lights.fsh");
            soft = new Program("soft.fsh");
            last = new Program("common.glsl", "sun.glsl", "last.fsh");
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    /** @throws IllegalStateException if it cannot be done; the game's picture is then as it was */
    void draw(RenderTarget game, Frame frame) {
        if (game.width <= 0 || game.height <= 0) {
            return; // the window is hidden
        }
        boolean fresh = pictures == null || pictures.whole.wide != game.width || pictures.whole.high != game.height;
        if (fresh) {
            forget();
            pictures = new Pictures(game.width, game.height);
        }
        Picture whole = pictures.whole, near = pictures.near, wide = pictures.wide;
        GlStateManager._glBindFramebuffer(GL33C.GL_READ_FRAMEBUFFER, game.frameBufferId);
        GlStateManager._glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, whole.frame);
        GL33C.glBlitFramebuffer(0, 0, game.width, game.height, 0, 0, game.width, game.height, GL33C.GL_COLOR_BUFFER_BIT, GL33C.GL_NEAREST);
        GlStateManager._glBindVertexArray(nothing);

        GlStateManager._glUseProgram(lights.id);
        GL33C.glUniform2f(lights.at("pixel"), 1.0f / near.wide, 1.0f / near.high);
        pass(near.frame, near.wide, near.high, whole.texture, game.getDepthTextureId());
        GlStateManager._glUseProgram(soft.id);
        blur(near, pictures.nearToo, near);
        blur(near, pictures.wideToo, wide);
        blur(wide, pictures.wideToo, wide);

        cast(game, frame);

        GlStateManager._glUseProgram(last.id);
        GL33C.glUniform2f(last.at("pixel"), 1.0f / game.width, 1.0f / game.height);
        GL33C.glUniform4f(last.at("lens"), frame.wide, frame.high, frame.depthA, frame.depthB);
        GL33C.glUniform3f(last.at("sunWay"), frame.sunWay.x, frame.sunWay.y, frame.sunWay.z);
        GL33C.glUniform3f(last.at("upWay"), frame.upWay.x, frame.upWay.y, frame.upWay.z);
        GL33C.glUniform1f(last.at("low"), frame.low);
        GL33C.glUniform1f(last.at("night"), frame.night);
        GL33C.glUniform1f(last.at("open"), frame.open);
        GL33C.glUniform1f(last.at("gone"), frame.gone);
        GL33C.glUniform1f(last.at("glow"), frame.glow);
        GL33C.glUniform1i(last.at("full"), frame.full ? 1 : 0);
        // The game may make its picture anew at any time, so it hangs on our frame only for this one draw.
        attach(out, game.getColorTextureId());
        try {
            if (fresh) {
                sound("the first picture of this size"); // asked once a size, as asking makes the processor wait
            }
            pass(out, game.width, game.height, whole.texture, game.getDepthTextureId(), near.texture, wide.texture, pictures.reached.texture);
        } finally {
            GlStateManager._glBindFramebuffer(GL33C.GL_FRAMEBUFFER, out);
            GlStateManager._glFramebufferTexture2D(GL33C.GL_FRAMEBUFFER, GL33C.GL_COLOR_ATTACHMENT0, GL33C.GL_TEXTURE_2D, 0, 0);
        }
    }

    /** The shadows of the ships: first light everywhere, then each ship takes hers away. */
    private void cast(RenderTarget game, Frame frame) {
        Picture reached = pictures.reached;
        GlStateManager._glBindFramebuffer(GL33C.GL_FRAMEBUFFER, reached.frame);
        GL33C.glClearBufferfv(GL33C.GL_COLOR, 0, new float[] {1.0f, 1.0f, 1.0f, 1.0f});
        if (ships != null) {
            ships.at(frame.full ? frame.level : null);
        }
        if (frame.full && frame.open > 0.0f && !shadows.run(() -> castEach(game, frame, reached), this::endShadows)) {
            GlStateManager._glBindFramebuffer(GL33C.GL_FRAMEBUFFER, reached.frame);
            GL33C.glClearBufferfv(GL33C.GL_COLOR, 0, new float[] {1.0f, 1.0f, 1.0f, 1.0f}); // half a shadow is worse than none
        }
    }

    private void castEach(RenderTarget game, Frame frame, Picture reached) {
        if (ships == null) {
            shadow = new Program("shadow.fsh");
            mapCard = new GlMapCard();
            ships = new ShipMaps(mapCard, GlMapCard.widest(), System::nanoTime);
            ships.at(frame.level);
        }
        boolean asks = System.nanoTime() - asked >= ASKS;
        if (asks) {
            asked = System.nanoTime();
            mapCard.listen();
        }
        RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + CELLS);
        List<ShipMaps.Seen> seen = ships.look(() -> ShipChunks.of(frame.level), frame.eye, frame.view);
        GlStateManager._glUseProgram(shadow.id);
        GL33C.glUniform2f(shadow.at("pixel"), 1.0f / game.width, 1.0f / game.height);
        GL33C.glUniform4f(shadow.at("lens"), frame.wide, frame.high, frame.depthA, frame.depthB);
        GL33C.glUniform3f(shadow.at("sunWay"), frame.sunWay.x, frame.sunWay.y, frame.sunWay.z);
        GL33C.glEnablei(GL33C.GL_BLEND, 0);
        GL33C.glBlendEquation(GL33C.GL_MIN); // the darkest shadow wins, whichever ship comes first
        try {
            seen.forEach(ship -> castOne(game, reached, ship));
        } finally {
            GL33C.glDisablei(GL33C.GL_BLEND, 0);
        }
        if (asks) {
            mapCard.check("the shadows of ships");
        }
    }

    private void castOne(RenderTarget game, Picture reached, ShipMaps.Seen ship) {
        RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + CELLS);
        GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, ship.cells());
        RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + CELLS + 1);
        GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, ship.coarse());
        GL33C.glUniform3f(shadow.at("size"), ship.size().x, ship.size().y, ship.size().z);
        GL33C.glUniformMatrix4fv(shadow.at("toCells"), false, ship.toCells().get(new float[16]));
        pass(reached.frame, reached.wide, reached.high, pictures.whole.texture, game.getDepthTextureId());
    }

    private void endShadows() {
        if (ships != null) {
            ships.release();
            ships = null;
        }
        if (mapCard != null) {
            mapCard.close();
            mapCard = null;
        }
        if (shadow != null) {
            GL33C.glDeleteProgram(shadow.id);
            shadow = null;
        }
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
        }
        GlStateManager._glBindFramebuffer(GL33C.GL_FRAMEBUFFER, frame);
        GlStateManager._viewport(0, 0, wide, high);
        GL33C.glDrawArrays(GL33C.GL_TRIANGLES, 0, 3);
    }

    /** Gives back the memory of its pictures while nobody needs them. The next draw makes them anew. */
    void release() {
        forget();
        if (ships != null) {
            ships.release();
        }
    }

    private void forget() {
        if (pictures != null) {
            pictures.delete();
            pictures = null;
        }
    }

    @Override
    public void close() {
        release();
        for (Program program : new Program[] {lights, soft, last}) {
            if (program != null) {
                GL33C.glDeleteProgram(program.id);
            }
        }
        endShadows();
        GL33C.glDeleteVertexArrays(nothing);
        GlStateManager._glDeleteFramebuffers(out);
    }
}
