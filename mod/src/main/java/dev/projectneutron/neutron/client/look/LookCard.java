package dev.projectneutron.neutron.client.look;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.projectneutron.neutron.life.Scope;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL33C;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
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
    record Frame(float wide, float high, float depthA, float depthB, Vector3f sunWay, Vector3f upWay, Vector3f eastWay, float low, float night, float open, float gone, float glow, float daylight, boolean full, SkyNow sky, Level level, Vec3 eye, Matrix4f view) {}

    /** The unit of the first of the two maps of a ship. */
    private static final int CELLS = 5;
    /** That of the light of lamps, in the last step. */
    private static final int LAMPS = 5;
    /** So long, in nanoseconds, until the eye has got used to most of a new place. */
    private static final double SETTLES = 4e8;
    /** From this share of the view distance on land fades, as in {@code gone.glsl}. */
    private static final float FADES = 0.85f;
    private static final Faults FAULTS = new Faults(GL33C::glGetError);

    private static final class Program {
        private static final String[] TEXTURES = {"picture", "depths", "near", "wide", "reached", "cells", "coarse"};
        final int id = GL33C.glCreateProgram();
        private final Map<String, Integer> places = new HashMap<>();

        Program(String... pieces) {
            this(List.of(), pieces);
        }

        /** @param fixed lines before the pieces: what never changes for this program, so that the driver can leave out the rest */
        Program(List<String> fixed, String... pieces) {
            try {
                attach(GL33C.GL_VERTEX_SHADER, text("screen.vsh"));
                StringBuilder all = new StringBuilder();
                fixed.forEach(line -> all.append(line).append('\n'));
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

    /** The graphics card for the pictures. A card without room says so only when it is asked. */
    private static final class GlPictureCard implements LookStore.PictureCard {
        @Override
        public LookStore.Picture make(int wide, int high) {
            LookStore.Picture picture = new LookStore.Picture(wide, high, GlStateManager._genTexture(), GL33C.glGenFramebuffers());
            try {
                GlStateManager._bindTexture(picture.texture);
                GL33C.glTexImage2D(GL33C.GL_TEXTURE_2D, 0, GL33C.GL_RGBA8, wide, high, 0, GL33C.GL_RGBA, GL33C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                for (int kind : new int[] {GL33C.GL_TEXTURE_MIN_FILTER, GL33C.GL_TEXTURE_MAG_FILTER}) {
                    GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, kind, GL33C.GL_LINEAR);
                }
                for (int side : new int[] {GL33C.GL_TEXTURE_WRAP_S, GL33C.GL_TEXTURE_WRAP_T}) {
                    GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, side, GL33C.GL_CLAMP_TO_EDGE);
                }
                FAULTS.check("a picture of " + wide + " x " + high);
                attach(picture.frame, picture.texture);
                return picture;
            } catch (RuntimeException e) {
                drop(picture);
                throw e;
            }
        }

        @Override
        public void drop(LookStore.Picture picture) {
            GlStateManager._glDeleteFramebuffers(picture.frame);
            GlStateManager._deleteTexture(picture.texture);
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

    private static void attach(int frame, int texture) {
        GlStateManager._glBindFramebuffer(GL33C.GL_FRAMEBUFFER, frame);
        GlStateManager._glFramebufferTexture2D(GL33C.GL_FRAMEBUFFER, GL33C.GL_COLOR_ATTACHMENT0, GL33C.GL_TEXTURE_2D, texture, 0);
        int state = GL33C.glCheckFramebufferStatus(GL33C.GL_FRAMEBUFFER);
        if (state != GL33C.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("a picture cannot be drawn into, state " + state);
        }
    }

    private @Nullable Program lights;
    /** The blur, and that between pictures of two sizes. */
    private @Nullable Program soft;
    private @Nullable Program smaller;
    private @Nullable Program shadow;
    private @Nullable Program edges;
    /**
     * The last step for "light" and for "full", each made when it is first needed. As one program for both it is so large that small chips
     * work out only eight points at a time, for "light" too.
     */
    private final Program[] lasts = new Program[2];
    private @Nullable Program sky;
    /** The game's own sky stays where ours cannot be drawn. */
    private final Fuse skies = new Fuse("Our own sky");
    /** Whether it stands behind the land of this frame. */
    private boolean painted;
    /** Whatever goes wrong with the shadows, the rest of the light stays. */
    private final Fuse shadows = new Fuse("The shadows of ships");
    /** Without it lamps shine as the game has them. */
    private final Fuse lampLight = new Fuse("The maps of the light of lamps");
    private @Nullable GlMapCard mapCard;
    /** All that belongs to the world that is drawn. */
    private final LookStore store = new LookStore(new GlPictureCard());
    /** It draws no corners of its own, but OpenGL wants one of these bound. */
    private final int nothing = GL33C.glGenVertexArrays();
    /** The game's picture without its depths: these are read while it is written, and may not hang on the same frame. */
    private final int out = GL33C.glGenFramebuffers();
    /** Whether the watcher stands in a room of a ship: a doorway is no switch. */
    private float indoors;
    private long lastCast;
    /** Of the ships that reach beyond the land in this frame. */
    private List<Matrix4f> boxes = List.of();
    private float lampsThere;
    private float lampsReach;
    private boolean onLand;
    private final Matrix4f toLamps = new Matrix4f();
    /** Where the light arrives in this frame: with soft edges, unless there is no ship. */
    private @Nullable LookStore.Picture arrives;

    /** @throws IllegalStateException if this card or its driver cannot do it; then nothing of it is left behind */
    LookCard() {
        try {
            lights = new Program("common.glsl", "haze.glsl", "gone.glsl", "lights.fsh");
            soft = new Program(List.of("const bool even = true;"), "soft.fsh");
            smaller = new Program(List.of("const bool even = false;"), "soft.fsh");
            last(LookOption.chosen() == LookOption.FULL);
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    /** @throws IllegalStateException if it cannot be done; the game's picture is then as it was */
    void draw(RenderTarget game, Frame frame) {
        if (game.width <= 0 || game.height <= 0) {
            store.begin(frame.full ? frame.level : null, false);
            return; // the window is hidden
        }
        boolean fresh = !store.fits(game.width, game.height);
        boolean casts = frame.full && frame.open > 0.0f && !shadows.isBlown();
        if (!casts) {
            indoors = 0.0f; // nobody looks after it
        }
        store.begin(frame.full ? frame.level : null, casts);
        boolean maps = casts && (store.ships == null || store.ships.asks()), asks = fresh || maps;   // settled here for the whole frame
        FAULTS.frame(asks, () -> prepare(game, frame, fresh), () -> {
            cast(game, frame, casts, asks);
            lamps(frame);
        }, () -> finish(game, frame, fresh));
    }

    /** Whether the watcher stands in a room of a ship, from 0 to 1. */
    float indoors() {
        return indoors;
    }

    /**
     * Paints the sky into the picture that is being drawn. To be called while the game draws its own.
     *
     * @param below only over what lies below the horizon, else over all
     */
    void sky(SkyNow now, Matrix4f projection, Matrix4f view, boolean below) {
        if (skies.isBlown() || below && !painted) {
            return;
        }
        boolean first = sky == null;
        if (first) {
            FAULTS.clear();
        }
        painted = FAULTS.apart(skies, () -> {
            if (first) {
                sky = new Program("dome.glsl", "sky.fsh");
            }
            GlStateManager._glUseProgram(sky.id);
            tell(sky, now);
            Lens lens = Lens.of(projection);
            GL33C.glUniform4f(sky.at("lens"), lens.wide(), lens.high(), 0.0f, 0.0f);
            GL33C.glUniformMatrix3fv(sky.at("toWorld"), false, lens.sways().mul(view, new Matrix4f()).get3x3(new Matrix3f()).invert().get(new float[9]));
            GL33C.glUniform1i(sky.at("below"), below ? 1 : 0);
            GlStateManager._glBindVertexArray(nothing);
            if (below) {
                GL33C.glEnablei(GL33C.GL_BLEND, 0);
                GL33C.glColorMaski(0, true, true, true, false);
            }
            try {
                GL33C.glDrawArrays(GL33C.GL_TRIANGLES, 0, 3);
            } finally {
                GL33C.glDisablei(GL33C.GL_BLEND, 0);
            }
            if (first) {
                FAULTS.check("the sky");
            }
        }, () -> {
            if (sky != null) {
                GL33C.glDeleteProgram(sky.id);
                sky = null;
            }
        });
    }

    private static void tell(Program program, SkyNow now) {
        GL33C.glUniform3f(program.at("sun"), now.sun().x, now.sun().y, now.sun().z);
        SkyTable clear = now.clear();
        GL33C.glUniform3f(program.at("skyHigh"), clear.high().x, clear.high().y, clear.high().z);
        GL33C.glUniform3f(program.at("skyTowards"), clear.towards().x, clear.towards().y, clear.towards().z);
        GL33C.glUniform3f(program.at("skyOpposite"), clear.opposite().x, clear.opposite().y, clear.opposite().z);
        GL33C.glUniform1f(program.at("skyReaches"), clear.reaches());
        GL33C.glUniform1f(program.at("skyBelt"), clear.belt());
        GL33C.glUniform1f(program.at("rain"), now.rain());
        GL33C.glUniform3f(program.at("above"), now.above().x, now.above().y, now.above().z);
        GL33C.glUniform3f(program.at("around"), now.around().x, now.around().y, now.around().z);
    }

    /** Whether the maps of the light of lamps have failed. */
    boolean plainLamps() {
        return lampLight.isBlown();
    }

    /** The light round the watcher, and the way from the camera's space into it. */
    private void lamps(Frame frame) {
        lampsThere = 0.0f;
        if (lampLight.isBlown()) {
            return;
        }
        FAULTS.apart(lampLight, () -> {
            if (store.lamps == null) {
                store.lamps = new LampMap(new GlLampCard(FAULTS), Scope.CLIENT_WORLD, System::nanoTime);
            }
            LampBlocks.Home home = store.lampBlocks.home(frame.level, frame.eye, System.nanoTime());
            Vec3 eye = home.eye();
            RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + LAMPS);
            store.lamps.look(home.self(), store.lampBlocks, eye.x, eye.y, eye.z);
            // The map repeats, so whole maps are left out before the place becomes a float: ships are stored millions of blocks away.
            double wide = LampMap.WIDE * LampMap.PART, high = LampMap.HIGH * LampMap.PART;
            toLamps.translation((float) (eye.x - wide * Math.floor(eye.x / wide)), (float) (eye.y - high * Math.floor(eye.y / high)), (float) (eye.z - wide * Math.floor(eye.z / wide)))
                .mul(home.turned()).mul(new Matrix4f(frame.view).invert());
            lampsThere = store.lamps.there();
            lampsReach = store.lamps.reach();
            onLand = home.self() == frame.level;
        }, store::endLamps);
    }

    /** The light in this part of the level is another one now. */
    void lightChanged(int partX, int partY, int partZ) {
        if (store.lamps != null) {
            store.lamps.changed(partX, partY, partZ);
        }
    }

    /** The copy of the game's picture, and the glow from it. */
    private void prepare(RenderTarget game, Frame frame, boolean fresh) {
        if (fresh) {
            store.renew(game.width, game.height);
        }
        LookStore.Pictures pictures = store.pictures;
        LookStore.Picture whole = pictures.whole, near = pictures.near, wide = pictures.wide;
        GlStateManager._glBindFramebuffer(GL33C.GL_READ_FRAMEBUFFER, game.frameBufferId);
        GlStateManager._glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, whole.frame);
        GL33C.glBlitFramebuffer(0, 0, game.width, game.height, 0, 0, game.width, game.height, GL33C.GL_COLOR_BUFFER_BIT, GL33C.GL_NEAREST);
        GlStateManager._glBindVertexArray(nothing);

        GlStateManager._glUseProgram(lights.id);
        GL33C.glUniform2f(lights.at("pixel"), 1.0f / near.wide, 1.0f / near.high);
        GL33C.glUniform4f(lights.at("lens"), frame.wide, frame.high, frame.depthA, frame.depthB);
        GL33C.glUniform3f(lights.at("upWay"), frame.upWay.x, frame.upWay.y, frame.upWay.z);
        boxes = frame.gone == 0.0f ? List.of() : ShipBoxes.beyond(store.lampBlocks.ships(frame.level, System.nanoTime()), frame.eye, frame.view, FADES * frame.gone);
        tellGone(lights, frame, boxes);
        pass(near.frame, near.wide, near.high, whole.texture, game.getDepthTextureId());
        blur(near, pictures.nearToo, near);
        blur(near, pictures.wideToo, wide);
        blur(wide, pictures.wideToo, wide);
    }

    /** What {@code gone.glsl} has to know. */
    private static void tellGone(Program program, Frame frame, List<Matrix4f> boxes) {
        GL33C.glUniform1f(program.at("gone"), frame.gone);
        GL33C.glUniform1i(program.at("ships"), boxes.size());
        for (int i = 0; i < boxes.size(); i++) {
            GL33C.glUniformMatrix4fv(program.at("shipBoxes[" + i + "]"), false, boxes.get(i).get(new float[16]));
        }
    }

    private Program last(boolean full) {
        int which = full ? 1 : 0;
        if (lasts[which] == null) {
            lasts[which] = new Program(List.of("const bool full = " + full + ";"), "common.glsl", "sun.glsl", "dome.glsl", "haze.glsl", "gone.glsl", "lamps.glsl", "last.fsh");
            GL33C.glUniform1i(lasts[which].at("lamps"), LAMPS);
        }
        return lasts[which];
    }

    private void finish(RenderTarget game, Frame frame, boolean fresh) {
        LookStore.Pictures pictures = store.pictures;
        Program last = last(frame.full);
        GlStateManager._glUseProgram(last.id);
        GL33C.glUniform2f(last.at("pixel"), 1.0f / game.width, 1.0f / game.height);
        GL33C.glUniform4f(last.at("lens"), frame.wide, frame.high, frame.depthA, frame.depthB);
        GL33C.glUniform3f(last.at("sunWay"), frame.sunWay.x, frame.sunWay.y, frame.sunWay.z);
        GL33C.glUniform3f(last.at("upWay"), frame.upWay.x, frame.upWay.y, frame.upWay.z);
        GL33C.glUniform3f(last.at("eastWay"), frame.eastWay.x, frame.eastWay.y, frame.eastWay.z);
        GL33C.glUniform1f(last.at("low"), frame.low);
        GL33C.glUniform1f(last.at("night"), frame.night);
        GL33C.glUniform1f(last.at("open"), frame.open);
        GL33C.glUniform1f(last.at("glow"), frame.glow);
        GL33C.glUniform1i(last.at("ownSky"), painted ? 1 : 0);
        tell(last, frame.sky);
        painted = false;
        tellGone(last, frame, boxes);
        GL33C.glUniform1f(last.at("lampsThere"), lampsThere);
        GL33C.glUniform1f(last.at("lampsReach"), lampsReach);
        GL33C.glUniform1f(last.at("daylight"), frame.daylight);
        GL33C.glUniform1i(last.at("onLand"), onLand ? 1 : 0);
        GL33C.glUniformMatrix4fv(last.at("toLamps"), false, toLamps.get(new float[16]));
        if (store.lamps != null && lampsThere > 0.0f) {
            RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + LAMPS);
            GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, store.lamps.texture());
        }
        // The game may make its picture anew at any time, so it hangs on our frame only for this one draw.
        attach(out, game.getColorTextureId());
        try {
            if (fresh) {
                FAULTS.check("the first picture of this size"); // asked once a size, as asking makes the processor wait
            }
            pass(out, game.width, game.height, pictures.whole.texture, game.getDepthTextureId(), pictures.near.texture, pictures.wide.texture, arrives.texture);
        } finally {
            GlStateManager._glBindFramebuffer(GL33C.GL_FRAMEBUFFER, out);
            GlStateManager._glFramebufferTexture2D(GL33C.GL_FRAMEBUFFER, GL33C.GL_COLOR_ATTACHMENT0, GL33C.GL_TEXTURE_2D, 0, 0);
        }
    }

    /** The shadows of the ships: first light everywhere, then each ship takes hers away. */
    private void cast(RenderTarget game, Frame frame, boolean casts, boolean asks) {
        LookStore.Picture reached = store.pictures.reached;
        arrives = reached;
        GlStateManager._glBindFramebuffer(GL33C.GL_FRAMEBUFFER, reached.frame);
        GL33C.glClearBufferfv(GL33C.GL_COLOR, 0, new float[] {1.0f, 1.0f, 1.0f, 1.0f});
        if (casts && !FAULTS.apart(shadows, () -> castEach(game, frame, reached, asks), this::endShadows)) {
            GlStateManager._glBindFramebuffer(GL33C.GL_FRAMEBUFFER, reached.frame);
            GL33C.glClearBufferfv(GL33C.GL_COLOR, 0, new float[] {1.0f, 1.0f, 1.0f, 1.0f}); // half a shadow is worse than none
            arrives = reached;
        }
    }

    private void castEach(RenderTarget game, Frame frame, LookStore.Picture reached, boolean asks) {
        if (store.ships == null) {
            shadow = new Program("shadow.fsh");
            edges = new Program("edges.fsh");
            mapCard = new GlMapCard(FAULTS);
            store.ships = new ShipMaps(mapCard, GlMapCard.widest(), System::nanoTime);
            store.ships.at(frame.level);
            store.ships.asks();
        }
        RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + CELLS);
        List<ShipMaps.Seen> seen = store.ships.look(() -> ShipChunks.of(frame.level), frame.eye, frame.view);
        GlStateManager._glUseProgram(shadow.id);
        GL33C.glUniform2f(shadow.at("pixel"), 1.0f / game.width, 1.0f / game.height);
        GL33C.glUniform4f(shadow.at("lens"), frame.wide, frame.high, frame.depthA, frame.depthB);
        GL33C.glUniform3f(shadow.at("sunWay"), frame.sunWay.x, frame.sunWay.y, frame.sunWay.z);
        GL33C.glUniform3f(shadow.at("upWay"), frame.upWay.x, frame.upWay.y, frame.upWay.z);
        GL33C.glEnablei(GL33C.GL_BLEND, 0);
        GlScope.blendEquation(GL33C.GL_MIN, GL33C.GL_MIN); // the darkest shadow wins, whichever ship comes first
        try {
            float now = (float) seen.stream().mapToDouble(ShipMaps.Seen::indoors).max().orElse(0.0);
            indoors += (now - indoors) * (float) (1.0 - Math.exp((lastCast - System.nanoTime()) / SETTLES));
            lastCast = System.nanoTime();
            seen.forEach(ship -> castOne(game, reached, ship));
        } finally {
            GL33C.glDisablei(GL33C.GL_BLEND, 0);
        }
        if (!seen.isEmpty()) {
            GlStateManager._glUseProgram(edges.id);
            GL33C.glUniform2f(edges.at("pixel"), 1.0f / reached.wide, 1.0f / reached.high);
            GL33C.glUniform4f(edges.at("lens"), frame.wide, frame.high, frame.depthA, frame.depthB);
            pass(store.pictures.reachedSoft.frame, reached.wide, reached.high, reached.texture, game.getDepthTextureId());
            arrives = store.pictures.reachedSoft;
        }
        if (asks) {
            mapCard.check("the shadows of ships");
        }
    }

    private void castOne(RenderTarget game, LookStore.Picture reached, ShipMaps.Seen ship) {
        RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + CELLS);
        GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, ship.cells());
        RenderSystem.activeTexture(GL33C.GL_TEXTURE0 + CELLS + 1);
        GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, ship.coarse());
        GL33C.glUniform3f(shadow.at("size"), ship.size().x, ship.size().y, ship.size().z);
        GL33C.glUniform1f(shadow.at("indoors"), indoors);
        GL33C.glUniformMatrix4fv(shadow.at("toCells"), false, ship.toCells().get(new float[16]));
        pass(reached.frame, reached.wide, reached.high, store.pictures.whole.texture, game.getDepthTextureId());
    }

    private void endShadows() {
        store.endShips();
        if (mapCard != null) {
            mapCard.close();
            mapCard = null;
        }
        if (shadow != null) {
            GL33C.glDeleteProgram(shadow.id);
            shadow = null;
        }
        if (edges != null) {
            GL33C.glDeleteProgram(edges.id);
            edges = null;
        }
    }

    /** First across, then upwards; {@code to} may be the same as {@code from}. */
    private void blur(LookStore.Picture from, LookStore.Picture between, LookStore.Picture to) {
        Program across = from.wide == between.wide ? soft : smaller;
        GlStateManager._glUseProgram(across.id);
        GL33C.glUniform2f(across.at("way"), 1.0f / between.wide, 0.0f);
        pass(between.frame, between.wide, between.high, from.texture);
        GlStateManager._glUseProgram(soft.id);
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

    /** Gives back all it holds for the world while nobody needs it. The next draw makes it anew. */
    void release() {
        store.release();
        arrives = null;
    }

    @Override
    public void close() {
        release();
        for (Program program : new Program[] {lights, soft, smaller, lasts[0], lasts[1], sky}) {
            if (program != null) {
                GL33C.glDeleteProgram(program.id);
            }
        }
        endShadows();
        GL33C.glDeleteVertexArrays(nothing);
        GlStateManager._glDeleteFramebuffers(out);
    }
}
