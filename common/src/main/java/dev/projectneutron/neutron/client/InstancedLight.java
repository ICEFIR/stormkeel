package dev.projectneutron.neutron.client;

import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL33C;

import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Consumer;

/** One shape, drawn many times in one draw with our own shaders. Plain OpenGL 3.3. The caller sees to blending and depth, and turns culling off. */
final class InstancedLight {
    private final int program = GL33C.glCreateProgram();
    private final int toScreen;
    private final int day;
    private final int told = GL33C.glGenBuffers();
    private final int shape = GL33C.glGenVertexArrays();
    private final int corners;
    private final int floats;
    private FloatBuffer data;

    /**
     * @param name    of its two shaders
     * @param corners three floats for each corner of its triangles, the first input of the vertex shader
     * @param inputs  how many floats each further input takes; those are told for each copy
     * @throws IllegalStateException if this card or its driver cannot do it
     */
    InstancedLight(String name, FloatBuffer corners, int... inputs) {
        this.corners = corners.position() / 3;
        floats = Arrays.stream(inputs).sum();
        data = BufferUtils.createFloatBuffer(64 * floats);
        attach(GL33C.GL_VERTEX_SHADER, withWave(name + ".vsh"));
        attach(GL33C.GL_FRAGMENT_SHADER, withWave(name + ".fsh"));
        GL33C.glLinkProgram(program);
        if (GL33C.glGetProgrami(program, GL33C.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException(GL33C.glGetProgramInfoLog(program));
        }
        toScreen = GL33C.glGetUniformLocation(program, "toScreen");
        day = GL33C.glGetUniformLocation(program, "day");
        GL33C.glBindVertexArray(shape);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, GL33C.glGenBuffers());
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, corners.flip(), GL33C.GL_STATIC_DRAW);
        GL33C.glEnableVertexAttribArray(0);
        GL33C.glVertexAttribPointer(0, 3, GL33C.GL_FLOAT, false, 12, 0L);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, told);
        for (int i = 0, from = 0; i < inputs.length; from += inputs[i++]) {
            GL33C.glEnableVertexAttribArray(i + 1);
            GL33C.glVertexAttribPointer(i + 1, inputs[i], GL33C.GL_FLOAT, false, 4 * floats, 4L * from);
            GL33C.glVertexAttribDivisor(i + 1, 1);
        }
        GL33C.glBindVertexArray(0);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, 0);
    }

    /** All of them know the wave that a hit makes. It comes after the first line, which has to say the version. */
    static String withWave(String file) {
        String[] parts = text(file).split("\n", 2);
        return parts[0] + "\n" + text("wave.glsl") + parts[1];
    }

    static String text(String file) {
        try (InputStream in = InstancedLight.class.getResourceAsStream("/assets/neutron/shaders/shield/" + file)) {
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

    /** @param light of the day, from 0 to 1; @param tell puts the inputs of each copy, in the order in which they lie over each other */
    void draw(Matrix4f matrix, float light, int copies, Consumer<FloatBuffer> tell) {
        if (data.capacity() < floats * copies) {
            data = BufferUtils.createFloatBuffer(2 * floats * copies);
        }
        tell.accept(data.clear());
        GL33C.glUseProgram(program);
        GL33C.glUniformMatrix4fv(toScreen, false, matrix.get(new float[16]));
        GL33C.glUniform1f(day, light);
        GL33C.glBindVertexArray(shape);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, told);
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, data.flip(), GL33C.GL_STREAM_DRAW);
        GL33C.glDrawArraysInstanced(GL33C.GL_TRIANGLES, 0, corners, copies);
        GL33C.glBindVertexArray(0);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, 0);
        GL33C.glUseProgram(0);
    }
}
