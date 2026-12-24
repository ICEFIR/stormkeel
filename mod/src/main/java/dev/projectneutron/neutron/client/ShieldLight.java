package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.client.ShieldDomes.Placed;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL33C;

import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * Draws all shields of a frame on the graphics card: one draw for all. Plain OpenGL 3.3.
 * The caller sees to blending and depth, and turns culling off.
 */
final class ShieldLight {
    private static final int ROUND = 64;
    private static final int ALONG = 32;
    private static final int CORNERS = 6 * ROUND * ALONG;
    /** What is told of each shield: how many floats each input of the vertex shader takes, from its second on. */
    private static final int[] TOLD = {3, 3, 3, 3, 3, 3, 3, 3, 3, 4, 4, 4, 4};
    private static final int FLOATS = Arrays.stream(TOLD).sum();

    private final int program = GL33C.glCreateProgram();
    private final int toScreen;
    private final int day;
    private final int told = GL33C.glGenBuffers();
    private final int oval;
    private FloatBuffer data = BufferUtils.createFloatBuffer(64 * FLOATS);

    /** @throws IllegalStateException if this card or its driver cannot do it */
    ShieldLight() {
        attach(GL33C.GL_VERTEX_SHADER, text("shield.vsh"));
        attach(GL33C.GL_FRAGMENT_SHADER, text("shield.fsh"));
        GL33C.glLinkProgram(program);
        if (GL33C.glGetProgrami(program, GL33C.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException(GL33C.glGetProgramInfoLog(program));
        }
        toScreen = GL33C.glGetUniformLocation(program, "toScreen");
        day = GL33C.glGetUniformLocation(program, "day");
        oval = oval();
    }

    private static String text(String file) {
        try (InputStream in = ShieldLight.class.getResourceAsStream("/assets/neutron/shaders/shield/" + file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void attach(int kind, String text) {
        int shader = GL33C.glCreateShader(kind);
        GL33C.glShaderSource(shader, text);
        GL33C.glCompileShader(shader);
        if (GL33C.glGetShaderi(shader, GL33C.GL_COMPILE_STATUS) == 0) {
            throw new IllegalStateException(GL33C.glGetShaderInfoLog(shader));
        }
        GL33C.glAttachShader(program, shader);
        GL33C.glDeleteShader(shader);
    }

    /** @param shields in the order in which they lie over each other; @param light of the day, from 0 to 1 */
    void draw(Matrix4f matrix, List<Placed> shields, float light, float now) {
        if (data.capacity() < FLOATS * shields.size()) {
            data = BufferUtils.createFloatBuffer(2 * FLOATS * shields.size());
        }
        data.clear();
        shields.forEach(shield -> tell(shield, now));
        GL33C.glUseProgram(program);
        GL33C.glUniformMatrix4fv(toScreen, false, matrix.get(new float[16]));
        GL33C.glUniform1f(day, light);
        GL33C.glBindVertexArray(oval);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, told);
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, data.flip(), GL33C.GL_STREAM_DRAW);
        GL33C.glDrawArraysInstanced(GL33C.GL_TRIANGLES, 0, CORNERS, shields.size());
        GL33C.glBindVertexArray(0);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, 0);
        GL33C.glUseProgram(0);
    }

    private void tell(Placed shield, float now) {
        ShieldLook look = shield.look();
        ShieldStyle style = shield.style();
        put(shield.away());
        put(shield.x());
        put(shield.y());
        put(shield.z());
        put(shield.body().half());
        put(shield.eye());
        data.put(style.colour()).put(style.pale()).put(style.cold());
        data.put(style.rest()).put(style.rim()).put(style.rimAtNight()).put(style.waves() ? 1.0f : 0.0f);
        data.put(look.woken(style, now)).put(look.strength()).put(look.light(now)).put(look.broken(style, now));
        for (int i = 0; i < ShieldLook.HITS; i++) {
            put(shield.hit(i));
            data.put(look.age(style, i, now));
        }
    }

    private void put(Vec3 v) {
        data.put((float) v.x).put((float) v.y).put((float) v.z);
    }

    /** Triangles of a ball of size 1, counter-clockwise from outside, and where the shader finds what it is told of each shield. */
    private int oval() {
        FloatBuffer corners = BufferUtils.createFloatBuffer(3 * CORNERS);
        for (int i = 0; i < ALONG; i++) {
            for (int k = 0; k < ROUND; k++) {
                for (int[] at : new int[][] {{i, k}, {i + 1, k + 1}, {i, k + 1}, {i, k}, {i + 1, k}, {i + 1, k + 1}}) {
                    double tilt = Math.PI * at[0] / ALONG;
                    double turn = 2.0 * Math.PI * at[1] / ROUND;
                    corners.put((float) (Math.sin(tilt) * Math.sin(turn))).put((float) Math.cos(tilt)).put((float) (Math.sin(tilt) * Math.cos(turn)));
                }
            }
        }
        int vertexArray = GL33C.glGenVertexArrays();
        GL33C.glBindVertexArray(vertexArray);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, GL33C.glGenBuffers());
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, corners.flip(), GL33C.GL_STATIC_DRAW);
        GL33C.glEnableVertexAttribArray(0);
        GL33C.glVertexAttribPointer(0, 3, GL33C.GL_FLOAT, false, 12, 0L);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, told);
        for (int i = 0, from = 0; i < TOLD.length; from += TOLD[i++]) {
            GL33C.glEnableVertexAttribArray(i + 1);
            GL33C.glVertexAttribPointer(i + 1, TOLD[i], GL33C.GL_FLOAT, false, 4 * FLOATS, 4L * from);
            GL33C.glVertexAttribDivisor(i + 1, 1);
        }
        GL33C.glBindVertexArray(0);
        return vertexArray;
    }
}
