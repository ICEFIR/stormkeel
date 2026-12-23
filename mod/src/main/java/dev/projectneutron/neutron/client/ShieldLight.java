package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.client.ShieldDomes.Placed;
import dev.projectneutron.neutron.sim.ShieldBody;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL33C;

import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Draws all shields of a frame on the graphics card: one draw for all ovals, and one for each kind of stone. Plain OpenGL 3.3.
 * The caller sees to blending and depth, and turns culling off.
 */
final class ShieldLight {
    private static final int MOST_FACES = ShieldBody.SIDES + ShieldBody.MOST_CUTS;
    private static final int ROUND = 64;
    private static final int ALONG = 32;
    /** What is told of each shield: how many floats each input of the vertex shader takes, from its second on. */
    private static final int[] TOLD = {3, 3, 3, 3, 3, 3, 3, 3, 3, 4, 4, 4, 4};
    private static final int FLOATS = Arrays.stream(TOLD).sum();

    /** @param planes and `signs` as the shader takes them; empty for the oval */
    private record Mesh(int vertexArray, int corners, int count, float[] planes, float[] signs) {}

    private final int program = GL33C.glCreateProgram();
    private final int toScreen;
    private final int day;
    private final int faces;
    private final int planes;
    private final int signs;
    private final int told = GL33C.glGenBuffers();
    private final Mesh oval;
    private final Map<ShieldBody, Mesh> stones = new HashMap<>();
    private FloatBuffer data = BufferUtils.createFloatBuffer(64 * FLOATS);

    /** @throws IllegalStateException if this card or its driver cannot do it */
    ShieldLight() {
        String head = "#version 330 core\nconst int MOST_FACES = " + MOST_FACES + ";\n" + ShieldSigns.glsl();
        attach(GL33C.GL_VERTEX_SHADER, head + text("shield.vsh"));
        attach(GL33C.GL_FRAGMENT_SHADER, head + text("shield.fsh"));
        GL33C.glLinkProgram(program);
        if (GL33C.glGetProgrami(program, GL33C.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException(GL33C.glGetProgramInfoLog(program));
        }
        toScreen = GL33C.glGetUniformLocation(program, "toScreen");
        day = GL33C.glGetUniformLocation(program, "day");
        faces = GL33C.glGetUniformLocation(program, "faces");
        planes = GL33C.glGetUniformLocation(program, "planes");
        signs = GL33C.glGetUniformLocation(program, "signs");
        oval = mesh(oval(), new float[0], new float[0]);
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

    /** @param shields in the order in which they lie over each other, the ovals first; @param light of the day, from 0 to 1 */
    void draw(Matrix4f matrix, List<Placed> shields, float light, float now) {
        GL33C.glUseProgram(program);
        GL33C.glUniformMatrix4fv(toScreen, false, matrix.get(new float[16]));
        GL33C.glUniform1f(day, light);
        for (int from = 0, to; from < shields.size(); from = to) {
            ShieldBody body = shields.get(from).body();
            for (to = from + 1; to < shields.size() && sameMesh(body, shields.get(to).body()); ) {
                to++;
            }
            draw(body.isStone() ? stones.computeIfAbsent(body, this::stone) : oval, shields.subList(from, to), now);
        }
        GL33C.glBindVertexArray(0);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, 0);
        GL33C.glUseProgram(0);
    }

    static boolean sameMesh(ShieldBody one, ShieldBody other) {
        return one.isStone() ? one.equals(other) : !other.isStone();
    }

    private void draw(Mesh mesh, List<Placed> shields, float now) {
        if (data.capacity() < FLOATS * shields.size()) {
            data = BufferUtils.createFloatBuffer(2 * FLOATS * shields.size());
        }
        data.clear();
        shields.forEach(shield -> tell(shield, now));
        GL33C.glUniform1i(faces, mesh.planes.length / 4);
        if (mesh.planes.length > 0) {
            GL33C.glUniform4fv(planes, mesh.planes);
            GL33C.glUniform4fv(signs, mesh.signs);
        }
        GL33C.glBindVertexArray(mesh.vertexArray);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, told);
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, data.flip(), GL33C.GL_STREAM_DRAW);
        GL33C.glDrawArraysInstanced(GL33C.GL_TRIANGLES, 0, mesh.count, shields.size());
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
        data.put(style.rest()).put(style.rim()).put(shield.showsSigns() ? 1.0f : 0.0f).put(style.rimAtNight());
        data.put(look.woken(style, now)).put(look.strength()).put(look.light(now)).put(look.broken(style, now));
        for (int i = 0; i < ShieldLook.HITS; i++) {
            put(shield.hit(i));
            data.put(look.age(i, now));
        }
    }

    private void put(Vec3 v) {
        data.put((float) v.x).put((float) v.y).put((float) v.z);
    }

    /** Lets go of the stones that no shield has any more. */
    void keepOnly(Set<ShieldBody> bodies) {
        for (ShieldBody gone : new HashSet<>(stones.keySet())) {
            if (!bodies.contains(gone)) {
                Mesh mesh = stones.remove(gone);
                GL33C.glDeleteVertexArrays(mesh.vertexArray);
                GL33C.glDeleteBuffers(mesh.corners);
            }
        }
    }

    /** Triangles of a ball of size 1, counter-clockwise from outside. */
    private static List<Vector3f> oval() {
        List<Vector3f> corners = new ArrayList<>(ROUND * ALONG * 6);
        for (int i = 0; i < ALONG; i++) {
            for (int k = 0; k < ROUND; k++) {
                Vector3f a = onBall(i, k);
                Vector3f b = onBall(i, k + 1);
                Vector3f c = onBall(i + 1, k + 1);
                Vector3f d = onBall(i + 1, k);
                corners.addAll(List.of(a, c, b, a, d, c));
            }
        }
        return corners;
    }

    private static Vector3f onBall(int along, int round) {
        double tilt = Math.PI * along / ALONG;
        double turn = 2.0 * Math.PI * round / ROUND;
        return new Vector3f((float) (Math.sin(tilt) * Math.sin(turn)), (float) Math.cos(tilt), (float) (Math.sin(tilt) * Math.cos(turn)));
    }

    private Mesh stone(ShieldBody body) {
        List<List<Vec3>> corners = body.corners();
        FloatBuffer planes = FloatBuffer.allocate(4 * corners.size());
        FloatBuffer signs = FloatBuffer.allocate(12 * corners.size());
        for (ShieldBody.Face face : body.faces()) {
            put(planes, face.outward(), face.distance());
        }
        for (ShieldSigns.Place place : ShieldSigns.places(body, corners)) {
            put(signs, place.middle(), place.size());
            put(signs, place.right(), place.sign());
            put(signs, place.up(), place.turn());
        }
        List<Vector3f> triangles = new ArrayList<>();
        List<Integer> faces = new ArrayList<>();
        for (int i = 0; i < corners.size(); i++) {
            List<Vec3> face = corners.get(i);
            for (int k = 1; k + 1 < face.size(); k++) {
                triangles.addAll(List.of(face.get(0).toVector3f(), face.get(k).toVector3f(), face.get(k + 1).toVector3f()));
                faces.addAll(List.of(i, i, i));
            }
        }
        return mesh(triangles, planes.array(), signs.array(), faces);
    }

    private static void put(FloatBuffer to, Vec3 v, double more) {
        to.put((float) v.x).put((float) v.y).put((float) v.z).put((float) more);
    }

    private Mesh mesh(List<Vector3f> corners, float[] planes, float[] signs) {
        return mesh(corners, planes, signs, List.of());
    }

    private Mesh mesh(List<Vector3f> corners, float[] planes, float[] signs, List<Integer> faces) {
        FloatBuffer all = BufferUtils.createFloatBuffer(4 * corners.size());
        for (int i = 0; i < corners.size(); i++) {
            Vector3f c = corners.get(i);
            all.put(c.x).put(c.y).put(c.z).put(faces.isEmpty() ? 0.0f : faces.get(i));
        }
        int vertexArray = GL33C.glGenVertexArrays();
        int buffer = GL33C.glGenBuffers();
        GL33C.glBindVertexArray(vertexArray);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, buffer);
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, all.flip(), GL33C.GL_STATIC_DRAW);
        GL33C.glEnableVertexAttribArray(0);
        GL33C.glVertexAttribPointer(0, 4, GL33C.GL_FLOAT, false, 16, 0L);
        GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, told);
        for (int i = 0, from = 0; i < TOLD.length; from += TOLD[i++]) {
            GL33C.glEnableVertexAttribArray(i + 1);
            GL33C.glVertexAttribPointer(i + 1, TOLD[i], GL33C.GL_FLOAT, false, 4 * FLOATS, 4L * from);
            GL33C.glVertexAttribDivisor(i + 1, 1);
        }
        GL33C.glBindVertexArray(0);
        return new Mesh(vertexArray, buffer, corners.size(), planes, signs);
    }
}
