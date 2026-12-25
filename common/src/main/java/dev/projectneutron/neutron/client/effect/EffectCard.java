package dev.projectneutron.neutron.client.effect;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.projectneutron.neutron.life.Full;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.LimitedMap;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Draws all pieces of a frame on the graphics card. Plain OpenGL 3.2, which is all the game asks for. By itself it draws them with our own light. A
 * shader pack has pictures of its own that we do not know, so there the card only writes the finished corners, and the pack's shader for particles
 * draws them.
 */
final class EffectCard {
    private static final int CORNERS = 6, STEPS = 7, ROWS = STEPS + 1, SIZE = 64;
    /** Of the game's format for particles, in bytes. */
    private static final int CORNER = DefaultVertexFormat.PARTICLE.getVertexSize();
    /** Texture units: two of the game's for pictures, and three high ones that it does not use. */
    private static final int SHAPE_UNIT = 0, DEPTH_UNIT = 1, FIRST_TABLE = 8;
    private static final String[] TABLES = {"handfuls", "shown", "kinds"};
    private static final int KINDS = 2;

    /** What the light of the hour does to a puff; {@code fog}: its colour, and where it begins and ends. */
    record Light(Vector3f sunWay, Vector3f sun, Vector3f sky, Vector3f ground, float[] fog, float fogBegins, float fogEnds) {}

    /** A flash that lights smoke, places counted from the origin of the handfuls. */
    record Flash(Vector3f at, float reach, float bright, float born) {}

    record Frame(Matrix4f pose, Matrix4f lens, Camera camera, float now, Light light, List<Flash> flashes, boolean soft) {}

    private static final class Program {
        final int id;
        private final LimitedMap<String, Integer> places;

        Program(Lifetime life, boolean finished) {
            id = life.keep(GL32C.glCreateProgram(), GL32C::glDeleteProgram);
            places = new LimitedMap<>(life, 64, Full.refuseNew());
            attach(life, GL32C.GL_VERTEX_SHADER, (finished ? "#define FINISHED\n" : "") + text("pieces.vsh"));
            if (finished) {
                GL32C.glTransformFeedbackVaryings(id, new CharSequence[] {"cornerPlace", "cornerUv", "cornerColour", "cornerLight"}, GL32C.GL_INTERLEAVED_ATTRIBS);
            } else {
                attach(life, GL32C.GL_FRAGMENT_SHADER, text("pieces.fsh"));
            }
            GL32C.glLinkProgram(id);
            if (GL32C.glGetProgrami(id, GL32C.GL_LINK_STATUS) == 0) {
                throw new IllegalStateException(GL32C.glGetProgramInfoLog(id));
            }
        }

        private static String text(String file) {
            try (InputStream in = open("shaders/effect/" + file)) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        private void attach(Lifetime life, int kind, String text) {
            try (Lifetime whileLinked = life.within("a shader", 1)) {
                int shader = whileLinked.keep(GL32C.glCreateShader(kind), GL32C::glDeleteShader);
                GL32C.glShaderSource(shader, "#version 150 core\n" + text);
                GL32C.glCompileShader(shader);
                if (GL32C.glGetShaderi(shader, GL32C.GL_COMPILE_STATUS) == 0) {
                    throw new IllegalStateException(GL32C.glGetShaderInfoLog(shader));
                }
                GL32C.glAttachShader(id, shader);
            }
        }

        int at(String uniform) {
            Integer known = places.get(uniform);
            if (known == null) {
                known = GL32C.glGetUniformLocation(id, uniform);
                places.put(uniform, known);
            }
            return known;
        }

        void tell(String uniform, Vector3f v) {
            GL32C.glUniform3f(at(uniform), v.x, v.y, v.z);
        }
    }

    private static InputStream open(String file) throws IOException {
        InputStream in = EffectCard.class.getResourceAsStream("/assets/neutron/" + file);
        if (in == null) {
            throw new IOException("there is no " + file);
        }
        return in;
    }

    private final int[] buffers = new int[TABLES.length];
    private final int[] tables = new int[TABLES.length];
    private final Program own;
    private final Program finishing;
    private final int empty;
    private final int finished;
    private final int corners;
    /** The shapes as drawn, and for a pack's shader the same with all steps of falling apart below each other, and crystals in the last row. */
    private final int shapes;
    private final int steps;
    private final int depths;
    private final int depthFrame;
    private int wide;
    private int high;
    private int depthKind;
    private int room;
    private final FloatBuffer one;
    private final FloatBuffer list;

    /**
     * To be used inside a {@link Scope}, like all else here.
     *
     * @param life  frees all it has on the card when it ends
     * @param kinds all kinds of pieces, as {@link Recipe.Piece#numbers} lists them
     */
    EffectCard(Lifetime life, float[] kinds) {
        one = life.keep(MemoryUtil.memAllocFloat(Handfuls.FLOATS), MemoryUtil::memFree);
        list = life.keep(MemoryUtil.memAllocFloat(4 * Handfuls.MOST), MemoryUtil::memFree);
        own = new Program(life, false);
        finishing = new Program(life, true);
        empty = life.keep(GL32C.glGenVertexArrays(), GL32C::glDeleteVertexArrays);
        finished = life.keep(GL32C.glGenVertexArrays(), GL32C::glDeleteVertexArrays);
        corners = life.keep(GL32C.glGenBuffers(), GL32C::glDeleteBuffers);
        shapes = life.keep(GlStateManager._genTexture(), GlStateManager::_deleteTexture);
        steps = life.keep(GlStateManager._genTexture(), GlStateManager::_deleteTexture);
        depths = life.keep(GlStateManager._genTexture(), GlStateManager::_deleteTexture);
        depthFrame = life.keep(GL32C.glGenFramebuffers(), GL32C::glDeleteFramebuffers);
        for (int i = 0; i < TABLES.length; i++) {
            buffers[i] = life.keep(GL32C.glGenBuffers(), GL32C::glDeleteBuffers);
            tables[i] = life.keep(GL32C.glGenTextures(), GL32C::glDeleteTextures);
            GL32C.glBindBuffer(GL32C.GL_TEXTURE_BUFFER, buffers[i]);
            GL32C.glBufferData(GL32C.GL_TEXTURE_BUFFER, i == 0 ? 4L * Handfuls.FLOATS * Handfuls.MOST : 16L, i == 1 ? GL32C.GL_STREAM_DRAW : GL32C.GL_DYNAMIC_DRAW);
            RenderSystem.activeTexture(GL32C.GL_TEXTURE0 + FIRST_TABLE);
            GL32C.glBindTexture(GL32C.GL_TEXTURE_BUFFER, tables[i]);
            GL32C.glTexBuffer(GL32C.GL_TEXTURE_BUFFER, GL32C.GL_RGBA32F, buffers[i]);
        }
        GL32C.glBindTexture(GL32C.GL_TEXTURE_BUFFER, 0);
        RenderSystem.activeTexture(GL32C.GL_TEXTURE0 + SHAPE_UNIT);
        GL32C.glBindBuffer(GL32C.GL_TEXTURE_BUFFER, buffers[KINDS]);
        GL32C.glBufferData(GL32C.GL_TEXTURE_BUFFER, kinds, GL32C.GL_STATIC_DRAW);
        draw(life);
        GlStateManager._glBindVertexArray(finished);
        GlStateManager._glBindBuffer(GL32C.GL_ARRAY_BUFFER, corners);
        DefaultVertexFormat.PARTICLE.setupBufferState();
        GlStateManager._glBindVertexArray(0);
        GlStateManager._glBindBuffer(GL32C.GL_ARRAY_BUFFER, 0);
    }

    private void draw(Lifetime life) {
        try (InputStream in = open("textures/effect/puffs.png"); NativeImage drawn = NativeImage.read(in); Lifetime untilGiven = life.within("the shapes", 2)) {
            NativeImage whole = untilGiven.keep(new NativeImage(SIZE, SIZE, false), NativeImage::close);
            NativeImage apart = untilGiven.keep(new NativeImage(SIZE, SIZE * ROWS, false), NativeImage::close);
            if (drawn.getWidth() != SIZE || drawn.getHeight() != SIZE) {
                throw new IOException("puffs.png has another size");
            }
            for (int x = 0; x < SIZE; x++) {
                for (int y = 0; y < SIZE; y++) {
                    int pixel = drawn.getPixelRGBA(x, SIZE - 1 - y), light = pixel & 0xFF, goes = pixel >> 8 & 0xFF;      // OpenGL counts from below
                    whole.setPixelRGBA(x, y, pixel);
                    for (int step = 0; step < STEPS; step++) {
                        boolean there = light > 0 && goes >= 0.94 * 255.0 * step / (STEPS - 1);
                        apart.setPixelRGBA(x, y + step * SIZE, (there ? 0xFF000000 : 0) | light << 16 | light << 8 | light);
                    }
                    int crystal = crystal(x, y);
                    apart.setPixelRGBA(x, y + STEPS * SIZE, (crystal > 0 ? 0xFF000000 : 0) | crystal << 16 | crystal << 8 | crystal);
                }
            }
            for (boolean all : new boolean[] {true, false}) {
                GlStateManager._bindTexture(all ? shapes : steps);
                GlStateManager._texImage2D(GL32C.GL_TEXTURE_2D, 0, GL32C.GL_RGBA8, SIZE, all ? SIZE : SIZE * ROWS, 0, GL32C.GL_RGBA, GL32C.GL_UNSIGNED_BYTE, null);
                (all ? whole : apart).upload(0, 0, 0, false);
                exact();
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The last row for a pack's shader, as {@code finish} in {@code pieces.vsh} counts it: a splinter with an edge down the middle, plain light, and the core of a band, which has gaps. */
    private static int crystal(int x, int y) {
        if (y < SIZE / 2) {
            double u = (x / 4 + 0.5) / 4.0 - 1.0, v = (y / 4 + 0.5) / 4.0 - 1.0;
            return x >= SIZE / 2 ? 255 : Math.abs(u) + Math.abs(v) > 1.0 ? 0 : u > 0.0 ? 255 : 178;
        }
        int across = x / 4, along = y / 4;
        boolean edge = across == 0 || across == 7;
        return across < 8 && Handfuls.seed(across, along, 0) >= (edge ? 0.45 : 0.12) * 0x1000000 ? 255 : 0;
    }

    private static void exact() {
        GlStateManager._texParameter(GL32C.GL_TEXTURE_2D, GL32C.GL_TEXTURE_MIN_FILTER, GL32C.GL_NEAREST);
        GlStateManager._texParameter(GL32C.GL_TEXTURE_2D, GL32C.GL_TEXTURE_MAG_FILTER, GL32C.GL_NEAREST);
    }

    void write(Handfuls all) {
        BitSet changed = all.changed();
        GL32C.glBindBuffer(GL32C.GL_TEXTURE_BUFFER, buffers[0]);
        for (int i = changed.nextSetBit(0); i >= 0; i = changed.nextSetBit(i + 1)) {
            one.clear();
            all.write(i, one);
            GL32C.glBufferSubData(GL32C.GL_TEXTURE_BUFFER, 4L * Handfuls.FLOATS * i, one.flip());
        }
    }

    /** @return so many corners they have */
    private int list(List<Handfuls.Shown> shown) {
        list.clear();
        for (Handfuls.Shown each : shown) {
            list.put(each.at()).put(each.pieces()).put(each.grown()).put(each.clear());
        }
        GL32C.glBindBuffer(GL32C.GL_TEXTURE_BUFFER, buffers[1]);
        GL32C.glBufferData(GL32C.GL_TEXTURE_BUFFER, list.flip(), GL32C.GL_STREAM_DRAW);
        return shown.stream().mapToInt(each -> each.group().each * CORNERS).sum();
    }

    private void tell(Program program, Frame frame, Vec3 origin) {
        Camera camera = frame.camera;
        Vector3f eye = camera.getPosition().subtract(origin).toVector3f();
        GlStateManager._glUseProgram(program.id);
        program.tell("eye", eye);
        program.tell("right", new Vector3f(camera.getLeftVector()).negate());
        program.tell("up", new Vector3f(camera.getUpVector()));
        GL32C.glUniform1f(program.at("now"), frame.now);
        for (int i = 0; i < Effects.FLASHES; i++) {
            Flash flash = i < frame.flashes.size() ? frame.flashes.get(i) : null;
            GL32C.glUniform2f(program.at("glowing[" + i + "]"), flash == null ? 0.0f : flash.bright, flash == null ? 0.0f : flash.born);
            if (flash != null) {
                GL32C.glUniform4f(program.at("glows[" + i + "]"), flash.at.x, flash.at.y, flash.at.z, flash.reach);
            }
        }
        for (int i = 0; i < TABLES.length; i++) {
            RenderSystem.activeTexture(GL32C.GL_TEXTURE0 + FIRST_TABLE + i);
            GL32C.glBindTexture(GL32C.GL_TEXTURE_BUFFER, tables[i]);
            GL32C.glUniform1i(program.at(TABLES[i]), FIRST_TABLE + i);
        }
        if (program == own) {
            // From the camera on: the origin may be a thousand blocks away.
            GL32C.glUniformMatrix4fv(program.at("toScreen"), false, new Matrix4f(frame.lens).mul(frame.pose).translate(-eye.x, -eye.y, -eye.z).get(new float[16]));
            Light light = frame.light;
            program.tell("sunWay", light.sunWay);
            program.tell("sunColour", light.sun);
            program.tell("skyColour", light.sky);
            program.tell("groundColour", light.ground);
            GL32C.glUniform4f(program.at("fog"), light.fog[0], light.fog[1], light.fog[2], light.fogEnds);
            GL32C.glUniform1f(program.at("fogBegins"), light.fogBegins);
            GL32C.glUniform2f(program.at("lens"), frame.lens.m22(), frame.lens.m32());
            GL32C.glUniform1i(program.at("soft"), frame.soft ? 1 : 0);
            GL32C.glUniform1i(program.at("shapes"), SHAPE_UNIT);
            GL32C.glUniform1i(program.at("depths"), DEPTH_UNIT);
        }
    }

    /** With our own light, into the picture that is bound. */
    void draw(List<Handfuls.Shown> shown, Frame frame, Vec3 origin) {
        list(shown);
        if (frame.soft) {
            copyDepths(Minecraft.getInstance().getMainRenderTarget());
        }
        tell(own, frame, origin);
        RenderSystem.activeTexture(GL32C.GL_TEXTURE0 + DEPTH_UNIT);
        GlStateManager._bindTexture(frame.soft ? depths : shapes);
        RenderSystem.activeTexture(GL32C.GL_TEXTURE0 + SHAPE_UNIT);
        GlStateManager._bindTexture(shapes);
        GlStateManager._glBindVertexArray(empty);
        for (Handfuls.Group group : Handfuls.Group.values()) {
            if (group.isClear()) {
                RenderSystem.enableBlend();
                RenderSystem.blendFuncSeparate(GL32C.GL_SRC_ALPHA, GL32C.GL_ONE_MINUS_SRC_ALPHA, GL32C.GL_ZERO, GL32C.GL_ONE);      // the alpha of the picture stays
            }
            RenderSystem.depthMask(group != Handfuls.Group.CLEAR);
            draw(own, shown, group);
        }
    }

    /** All of one group, which lie side by side in the list. */
    private static void draw(Program program, List<Handfuls.Shown> shown, Handfuls.Group group) {
        int first = 0, many = 0;
        for (Handfuls.Shown one : shown) {
            first += one.group().compareTo(group) < 0 ? 1 : 0;
            many += one.group() == group ? 1 : 0;
        }
        if (many > 0) {
            GL32C.glUniform1i(program.at("each"), group.each);
            GL32C.glUniform1i(program.at("first"), first);
            GL32C.glDrawArrays(GL32C.GL_TRIANGLES, 0, many * group.each * CORNERS);
        }
    }

    /** Hands finished pieces to whatever draws particles now: that of the shader pack. */
    void handOver(List<Handfuls.Shown> shown, Frame frame, Vec3 origin) {
        int many = list(shown);
        tell(finishing, frame, origin);
        GlStateManager._glBindVertexArray(empty);
        GL32C.glBindBuffer(GL32C.GL_TRANSFORM_FEEDBACK_BUFFER, corners);
        if (many > room) {
            room = many + many / 2;
        }
        GL32C.glBufferData(GL32C.GL_TRANSFORM_FEEDBACK_BUFFER, (long) CORNER * room, GL32C.GL_STREAM_COPY);     // new room each frame: the card may still read the last one
        GL32C.glBindBufferBase(GL32C.GL_TRANSFORM_FEEDBACK_BUFFER, 0, corners);
        GL32C.glEnable(GL32C.GL_RASTERIZER_DISCARD);
        GL32C.glBeginTransformFeedback(GL32C.GL_TRIANGLES);
        try {
            for (Handfuls.Group group : Handfuls.Group.values()) {
                draw(finishing, shown, group);
            }
        } finally {      // or nothing at all would be drawn from now on, and nothing could be put back
            GL32C.glEndTransformFeedback();
            GL32C.glDisable(GL32C.GL_RASTERIZER_DISCARD);
        }
        GL32C.glBindBufferBase(GL32C.GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0);
        GlStateManager._glUseProgram(0);
        RenderSystem.activeTexture(GL32C.GL_TEXTURE0 + SHAPE_UNIT);      // the lamps bind their picture on whichever unit is active
        Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer();
        RenderSystem.setShader(GameRenderer::getParticleShader);
        RenderSystem.setShaderTexture(0, steps);
        ShaderInstance shader = RenderSystem.getShader();
        GlStateManager._glBindVertexArray(finished);
        shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, frame.pose, frame.lens, Minecraft.getInstance().getWindow());
        try {
            shader.apply();
            GL32C.glDrawArrays(GL32C.GL_TRIANGLES, 0, many);
        } finally {
            shader.clear();
        }
    }

    /** One may not read the depths one is just writing, so the pieces look at a copy. It has to be of the very same kind. */
    private void copyDepths(RenderTarget main) {
        int drawn = GL32C.glGetInteger(GL32C.GL_DRAW_FRAMEBUFFER_BINDING), read = GL32C.glGetInteger(GL32C.GL_READ_FRAMEBUFFER_BINDING);
        RenderSystem.activeTexture(GL32C.GL_TEXTURE0 + DEPTH_UNIT);
        if (wide != main.width || high != main.height) {
            GlStateManager._bindTexture(main.getDepthTextureId());
            depthKind = GL32C.glGetTexLevelParameteri(GL32C.GL_TEXTURE_2D, 0, GL32C.GL_TEXTURE_INTERNAL_FORMAT);
            boolean stencil = main.isStencilEnabled();
            GlStateManager._bindTexture(depths);
            GL32C.glTexImage2D(GL32C.GL_TEXTURE_2D, 0, depthKind, main.width, main.height, 0, stencil ? GL32C.GL_DEPTH_STENCIL : GL32C.GL_DEPTH_COMPONENT,
                !stencil ? GL32C.GL_FLOAT : depthKind == GL32C.GL_DEPTH32F_STENCIL8 ? GL32C.GL_FLOAT_32_UNSIGNED_INT_24_8_REV : GL32C.GL_UNSIGNED_INT_24_8, (ByteBuffer) null);
            exact();
            GlStateManager._glBindFramebuffer(GL32C.GL_FRAMEBUFFER, depthFrame);
            GL32C.glFramebufferTexture2D(GL32C.GL_FRAMEBUFFER, stencil ? GL32C.GL_DEPTH_STENCIL_ATTACHMENT : GL32C.GL_DEPTH_ATTACHMENT, GL32C.GL_TEXTURE_2D, depths, 0);
            GL32C.glDrawBuffer(GL32C.GL_NONE);
            GL32C.glReadBuffer(GL32C.GL_NONE);
            boolean sound = GL32C.glCheckFramebufferStatus(GL32C.GL_FRAMEBUFFER) == GL32C.GL_FRAMEBUFFER_COMPLETE;
            wide = main.width;
            high = main.height;
            if (!sound) {
                GlStateManager._glBindFramebuffer(GL32C.GL_READ_FRAMEBUFFER, read);
                GlStateManager._glBindFramebuffer(GL32C.GL_DRAW_FRAMEBUFFER, drawn);
                throw new IllegalStateException("the depths cannot be copied");
            }
        }
        GlStateManager._glBindFramebuffer(GL32C.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GlStateManager._glBindFramebuffer(GL32C.GL_DRAW_FRAMEBUFFER, depthFrame);
        GL32C.glBlitFramebuffer(0, 0, wide, high, 0, 0, wide, high, GL32C.GL_DEPTH_BUFFER_BIT, GL32C.GL_NEAREST);
        GlStateManager._glBindFramebuffer(GL32C.GL_READ_FRAMEBUFFER, read);
        GlStateManager._glBindFramebuffer(GL32C.GL_DRAW_FRAMEBUFFER, drawn);
    }

    /** What we change in OpenGL, as it was before, and put back at the end whatever happens in between. */
    static final class Scope implements AutoCloseable {
        /** All that we, and the game's shader for particles, may bind a picture to. */
        private static final int UNITS = FIRST_TABLE + TABLES.length;
        /** The shader's own pictures that we change: the one it draws with, and the light of lamps. */
        private static final int DRAWN = 0, LAMPS = 2;
        /** How pictures are read as they are sent to the card. */
        private static final int[] UNPACK = {GL32C.GL_UNPACK_ALIGNMENT, GL32C.GL_UNPACK_ROW_LENGTH, GL32C.GL_UNPACK_SKIP_ROWS, GL32C.GL_UNPACK_SKIP_PIXELS};
        /** OpenGL 3.2 promises so many pictures to draw into at once. Each can have its own blending, and shader packs use that. */
        private static final int TARGETS = 8;
        private final int active = GL32C.glGetInteger(GL32C.GL_ACTIVE_TEXTURE);
        private final int program = GL32C.glGetInteger(GL32C.GL_CURRENT_PROGRAM);
        private final boolean blends = GL32C.glIsEnabled(GL32C.GL_BLEND);
        /** How it blends: for colours what is drawn and what is there, then the same for alpha. */
        private final int[] blending = IntStream.of(GL32C.GL_BLEND_SRC_RGB, GL32C.GL_BLEND_DST_RGB, GL32C.GL_BLEND_SRC_ALPHA, GL32C.GL_BLEND_DST_ALPHA).map(GL32C::glGetInteger).toArray();
        private final boolean tests = GL32C.glIsEnabled(GL32C.GL_DEPTH_TEST);
        private final boolean culls = GL32C.glIsEnabled(GL32C.GL_CULL_FACE);
        private final boolean writes = GL32C.glGetBoolean(GL32C.GL_DEPTH_WRITEMASK);
        private final int compares = GL32C.glGetInteger(GL32C.GL_DEPTH_FUNC);
        private final int corners = GL32C.glGetInteger(GL32C.GL_VERTEX_ARRAY_BINDING);
        private final ShaderInstance shader = RenderSystem.getShader();
        private final int drawn = RenderSystem.getShaderTexture(DRAWN);
        private final int lamps = RenderSystem.getShaderTexture(LAMPS);
        private final int[] pictures = new int[UNITS];
        private final int[] before = new int[TABLES.length];
        private final int[] unpack = Arrays.stream(UNPACK).map(GL32C::glGetInteger).toArray();
        private final boolean[] blendsInto = new boolean[TARGETS];
        private final int arrays = GL32C.glGetInteger(GL32C.GL_ARRAY_BUFFER_BINDING);
        private final int table = GL32C.glGetInteger(GL32C.GL_TEXTURE_BUFFER);
        private final boolean discards = GL32C.glIsEnabled(GL32C.GL_RASTERIZER_DISCARD);
        /** What the card would write finished corners into: the general place, and the first of those that are used, with the part of it. */
        private final int feedback = GL32C.glGetInteger(GL32C.GL_TRANSFORM_FEEDBACK_BUFFER_BINDING);
        private final int feedbackFirst = GL32C.glGetIntegeri(GL32C.GL_TRANSFORM_FEEDBACK_BUFFER_BINDING, 0);
        private final long feedbackFrom = GL32C.glGetInteger64i(GL32C.GL_TRANSFORM_FEEDBACK_BUFFER_START, 0);
        private final long feedbackSize = GL32C.glGetInteger64i(GL32C.GL_TRANSFORM_FEEDBACK_BUFFER_SIZE, 0);

        Scope() {
            BufferUploader.reset();
            for (int i = 0; i < UNITS; i++) {
                RenderSystem.activeTexture(GL32C.GL_TEXTURE0 + i);
                pictures[i] = GL32C.glGetInteger(GL32C.GL_TEXTURE_BINDING_2D);
            }
            for (int i = 0; i < before.length; i++) {
                RenderSystem.activeTexture(GL32C.GL_TEXTURE0 + FIRST_TABLE + i);
                before[i] = GL32C.glGetInteger(GL32C.GL_TEXTURE_BINDING_BUFFER);
            }
            for (int i = 0; i < TARGETS; i++) {
                blendsInto[i] = GL32C.glIsEnabledi(GL32C.GL_BLEND, i);
            }
            GL32C.glDisable(GL32C.GL_RASTERIZER_DISCARD);
            RenderSystem.disableBlend();
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL32C.GL_LEQUAL);
            RenderSystem.depthMask(true);
        }

        @Override
        public void close() {
            BufferUploader.reset();      // unbinds the corners, so it comes first
            for (int i = 0; i < before.length; i++) {
                RenderSystem.activeTexture(GL32C.GL_TEXTURE0 + FIRST_TABLE + i);
                GL32C.glBindTexture(GL32C.GL_TEXTURE_BUFFER, before[i]);
            }
            GL32C.glBindBuffer(GL32C.GL_TEXTURE_BUFFER, table);
            // before the pictures: with Iris there, naming a picture for slot 0 also binds it at once
            RenderSystem.setShaderTexture(DRAWN, drawn);
            RenderSystem.setShaderTexture(LAMPS, lamps);
            for (int i = 0; i < UNITS; i++) {
                RenderSystem.activeTexture(GL32C.GL_TEXTURE0 + i);
                GlStateManager._bindTexture(pictures[i]);
            }
            RenderSystem.activeTexture(active);
            RenderSystem.setShader(() -> shader);
            GlStateManager._glUseProgram(program);
            GlStateManager._glBindVertexArray(corners);
            GlStateManager._glBindBuffer(GL32C.GL_ARRAY_BUFFER, arrays);
            if (feedbackSize > 0) {
                GL32C.glBindBufferRange(GL32C.GL_TRANSFORM_FEEDBACK_BUFFER, 0, feedbackFirst, feedbackFrom, feedbackSize);
            } else {
                GL32C.glBindBufferBase(GL32C.GL_TRANSFORM_FEEDBACK_BUFFER, 0, feedbackFirst);
            }
            GL32C.glBindBuffer(GL32C.GL_TRANSFORM_FEEDBACK_BUFFER, feedback);      // behind the other, which changes it too
            if (discards) {
                GL32C.glEnable(GL32C.GL_RASTERIZER_DISCARD);
            } else {
                GL32C.glDisable(GL32C.GL_RASTERIZER_DISCARD);
            }
            for (int i = 0; i < UNPACK.length; i++) {
                GlStateManager._pixelStore(UNPACK[i], unpack[i]);
            }
            RenderSystem.depthMask(writes);
            RenderSystem.depthFunc(compares);
            RenderSystem.blendFuncSeparate(blending[0], blending[1], blending[2], blending[3]);
            if (blends) {
                RenderSystem.enableBlend();
            } else {
                RenderSystem.disableBlend();
            }
            for (int i = 0; i < TARGETS; i++) {
                if (blendsInto[i] != blends) {
                    if (blendsInto[i]) {
                        GL32C.glEnablei(GL32C.GL_BLEND, i);
                    } else {
                        GL32C.glDisablei(GL32C.GL_BLEND, i);
                    }
                }
            }
            if (!tests) {
                RenderSystem.disableDepthTest();
            }
            if (culls) {
                RenderSystem.enableCull();
            }
        }
    }
}
