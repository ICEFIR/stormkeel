package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.client.ShieldDomes.Placed;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL33C;

import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Draws all shields of a frame on the graphics card. The pieces of a shape lie there once, and for each shield it is only told
 * what `ShieldLook.tell` writes; the shaders do the rest. Plain OpenGL 3.3. The caller sees to blending, depth and culling.
 */
final class ShieldCard {
    /** Three times four floats for its place, then what its look tells. */
    private static final int FLOATS = 12 + ShieldLook.TOLD;
    /** The longest crack has no more. */
    private static final int CRACK_STEPS = 22;

    private record Mesh(int vertexArray, int indices) {}

    private static final class Program {
        final int id = GL33C.glCreateProgram();
        final int toScreen;
        final int first;
        final int[] paint;
        final int ownPaint;
        final int[] style;
        @Nullable ShieldStyle has;

        Program(String name) {
            String head = "#version 330 core\nconst int RAYS = " + ShieldLook.RAYS + ", TOLD = " + ShieldLook.TOLD + ", SORE_PLACES = " + ShieldLook.SORE_PLACES
                + ";\nconst float NOTHING = " + ShieldLook.NOTHING + ", LINE = " + ShieldLook.LINE + ";\n" + ShieldStyle.glsl();
            attach(GL33C.GL_VERTEX_SHADER, head + text("shield.glsl") + text(name));
            attach(GL33C.GL_FRAGMENT_SHADER, "#version 330 core\n" + text("shield.fsh"));
            GL33C.glLinkProgram(id);
            if (GL33C.glGetProgrami(id, GL33C.GL_LINK_STATUS) == 0) {
                throw new IllegalStateException(name + ": " + GL33C.glGetProgramInfoLog(id));
            }
            toScreen = at("toScreen");
            first = at("first");
            paint = IntStream.range(0, 3).map(i -> at("paint[" + i + "]")).toArray(); // each asked for: they need not follow each other
            ownPaint = at("ownPaint");
            style = ShieldStyle.names().stream().mapToInt(number -> at("style." + number)).toArray();
        }

        void take(ShieldStyle row) {
            float[] numbers = row.numbers();
            for (int i = 0; i < numbers.length; i++) {
                GL33C.glUniform1f(style[i], numbers[i]);
            }
            GL33C.glUniform1i(ownPaint, row.paint() == null ? 0 : 1);
            for (int i = 0; row.paint() != null && i < paint.length; i++) {
                GL33C.glUniform3fv(paint[i], row.paint()[i]);
            }
            has = row;
        }

        private int at(String uniform) {
            return GL33C.glGetUniformLocation(id, uniform); // -1 for a number this program does not need, and OpenGL ignores that
        }

        private void attach(int kind, String text) {
            int shader = GL33C.glCreateShader(kind);
            GL33C.glShaderSource(shader, text);
            GL33C.glCompileShader(shader);
            if (GL33C.glGetShaderi(shader, GL33C.GL_COMPILE_STATUS) == 0) {
                throw new IllegalStateException(GL33C.glGetShaderInfoLog(shader));
            }
            GL33C.glAttachShader(id, shader);
            GL33C.glDeleteShader(shader);
        }
    }

    static String text(String file) {
        try (InputStream in = ShieldCard.class.getResourceAsStream("/assets/neutron/shaders/shield/" + file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One draw: the pieces, or the cracks, of shields that follow each other and share them. */
    record Draw(boolean cracks, ShieldShape shape, ShieldStyle style, List<Placed> shields) {}

    /** The pieces of all, then the cracks of all, so that no split into draws changes what lies over what. */
    static List<Draw> plan(List<Placed> shields) {
        List<Draw> draws = new ArrayList<>();
        for (boolean cracks : new boolean[] {false, true}) {
            List<Placed> all = cracks ? shields.stream().filter(shield -> shield.look().hasCracks()).toList() : shields;
            for (int from = 0, to; from < all.size(); from = to) {
                Placed one = all.get(from);
                for (to = from + 1; to < all.size() && all.get(to).style() == one.style() && (cracks || all.get(to).shape() == one.shape()); ) {
                    to++;
                }
                draws.add(new Draw(cracks, one.shape(), one.style(), all.subList(from, to)));
            }
        }
        return draws;
    }

    private final Program pieces = new Program("pieces.vsh");
    private final Program cracks = new Program("cracks.vsh");
    private final Map<Integer, Mesh> meshes = new HashMap<>();
    private final Mesh crackPieces = crackPieces();
    private final int buffer = GL33C.glGenBuffers();
    private final int texture = GL33C.glGenTextures();
    private FloatBuffer told = BufferUtils.createFloatBuffer(64 * FLOATS);

    /** @throws IllegalStateException if this card or its driver cannot do it */
    ShieldCard() {}

    /** @param shields in the order in which they lie over each other, at least one */
    void draw(Matrix4f toScreen, List<Placed> shields, float rest, float now) {
        List<Draw> draws = plan(shields);
        told.clear();
        draws.forEach(draw -> tell(draw.shields, rest, now));
        GL33C.glBindBuffer(GL33C.GL_TEXTURE_BUFFER, buffer);
        GL33C.glBufferData(GL33C.GL_TEXTURE_BUFFER, told.flip(), GL33C.GL_STREAM_DRAW);
        GL33C.glBindTexture(GL33C.GL_TEXTURE_BUFFER, texture);
        GL33C.glTexBuffer(GL33C.GL_TEXTURE_BUFFER, GL33C.GL_RGBA32F, buffer);
        float[] matrix = toScreen.get(new float[16]);
        int first = 0;
        for (Draw draw : draws) {
            Program program = draw.cracks ? cracks : pieces;
            Mesh mesh = draw.cracks ? crackPieces : meshes.computeIfAbsent(draw.shape.number(), number -> mesh(draw.shape));
            int count = draw.shields.size();
            GL33C.glUseProgram(program.id);
            GL33C.glUniformMatrix4fv(program.toScreen, false, matrix);
            GL33C.glUniform1i(program.first, first);
            if (program.has != draw.style) {
                program.take(draw.style);
            }
            GL33C.glBindVertexArray(mesh.vertexArray);
            GL33C.glDrawElementsInstanced(GL33C.GL_TRIANGLES, mesh.indices, GL33C.GL_UNSIGNED_INT, 0L, draw.cracks ? count : 2 * count);
            first += count;
        }
        GL33C.glBindVertexArray(0);
        GL33C.glUseProgram(0);
        GL33C.glBindTexture(GL33C.GL_TEXTURE_BUFFER, 0);
        GL33C.glBindBuffer(GL33C.GL_TEXTURE_BUFFER, 0);
    }

    private void tell(List<Placed> shields, float rest, float now) {
        if (told.remaining() < FLOATS * shields.size()) {
            told = BufferUtils.createFloatBuffer(2 * (told.position() + FLOATS * shields.size())).put(told.flip());
        }
        for (Placed shield : shields) {
            put(told, shield.x()).put((float) shield.away().x);
            put(told, shield.y()).put((float) shield.away().y);
            put(told, shield.z()).put((float) shield.away().z);
            shield.look().tell(told, shield.eye(), rest, shield.crystal(), now);
        }
    }

    private static Mesh mesh(ShieldShape shape) {
        int count = shape.plates().stream().mapToInt(plate -> plate.patches().size()).sum();
        FloatBuffer data = BufferUtils.createFloatBuffer(count * 4 * 18);
        for (ShieldShape.Plate plate : shape.plates()) {
            for (ShieldShape.Patch patch : plate.patches()) {
                for (Vector3f corner : patch.corners()) {
                    put(data, corner).put(patch.number());
                    put(data, patch.middle()).put(patch.kind().ordinal());
                    put(data, patch.out()).put(plate.way());
                    put(data, plate.axis() == null ? new Vector3f() : plate.axis());
                    put(data, plate.middle());
                }
            }
        }
        return mesh(data.flip(), 4, 4, 4, 3, 3);
    }

    private static Mesh crackPieces() {
        FloatBuffer data = BufferUtils.createFloatBuffer(ShieldLook.SORE_PLACES * ShieldLook.RAYS * CRACK_STEPS * 2 * 4 * 5);
        for (int sore = 0; sore < ShieldLook.SORE_PLACES; sore++) {
            for (int ray = 0; ray < ShieldLook.RAYS; ray++) {
                for (int i = 0; i < CRACK_STEPS * 2 * 4; i++) {
                    data.put(sore).put(ray).put(i / 8).put(i / 4 % 2).put(i % 4);
                }
            }
        }
        return mesh(data.flip(), 4, 1);
    }

    private static FloatBuffer put(FloatBuffer data, Vector3f v) {
        return data.put(v.x).put(v.y).put(v.z);
    }

    /** @param sizes how many floats each input of the shader takes; four corners are one piece */
    private static Mesh mesh(FloatBuffer data, int... sizes) {
        int corner = 0;
        for (int size : sizes) {
            corner += size;
        }
        int pieces = data.limit() / corner / 4;
        IntBuffer indices = BufferUtils.createIntBuffer(6 * pieces);
        for (int i = 0; i < 4 * pieces; i += 4) {
            indices.put(i).put(i + 1).put(i + 2).put(i + 2).put(i + 3).put(i);
        }
        int vertexArray = GL33C.glGenVertexArrays();
        GL33C.glBindVertexArray(vertexArray);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, GL33C.glGenBuffers());
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, data, GL33C.GL_STATIC_DRAW);
        for (int i = 0, from = 0; i < sizes.length; from += sizes[i++]) {
            GL33C.glEnableVertexAttribArray(i);
            GL33C.glVertexAttribPointer(i, sizes[i], GL33C.GL_FLOAT, false, 4 * corner, 4L * from);
        }
        GL33C.glBindBuffer(GL33C.GL_ELEMENT_ARRAY_BUFFER, GL33C.glGenBuffers());
        GL33C.glBufferData(GL33C.GL_ELEMENT_ARRAY_BUFFER, indices.flip(), GL33C.GL_STATIC_DRAW);
        GL33C.glBindVertexArray(0);
        return new Mesh(vertexArray, 6 * pieces);
    }
}
