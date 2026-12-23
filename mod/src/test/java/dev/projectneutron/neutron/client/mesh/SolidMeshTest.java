package dev.projectneutron.neutron.client.mesh;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.util.Random;
import net.minecraft.client.renderer.LightTexture;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** What the game's shader works out for a kept corner must be what it works out for one that is sent anew, where it is and how far off. */
class SolidMeshTest {
    @Test
    void placeAndDistanceAreTheSameAsForFreshCorners() {
        Random random = new Random(1);
        for (int i = 0; i < 1000; i++) {
            Vector3f corner = new Vector3f(random.nextFloat() * 20 - 10, random.nextFloat() * 20 - 10, random.nextFloat() * 20 - 10);
            float heading = random.nextFloat() * 6, tilt = i % 2 == 0 ? 0 : 0.17f;
            Matrix4f pose = new Matrix4f().translate(random.nextFloat() * 400 - 200, random.nextFloat() * 100 - 50, random.nextFloat() * 400 - 200).rotateY(heading).rotateX(tilt);
            Vector3f fresh = pose.transformPosition(new Vector3f(corner));

            Matrix4f turn = new Matrix4f(pose);
            Vector3f shifted = new Vector3f(corner).add(SolidMesh.offset(turn));
            assertEquals(0, turn.transformPosition(new Vector3f(shifted)).distance(fresh), 1e-3, "place");
            assertEquals(fresh.length(), shifted.length(), 1e-3, "distance, fog as a ball");
            if (tilt == 0) {
                assertEquals(Math.hypot(fresh.x, fresh.z), Math.hypot(shifted.x, shifted.z), 1e-3, "distance, fog as a cylinder");
                assertEquals(fresh.y, shifted.y, 1e-3, "height");
            }
        }
    }

    /** As the shader has it: far away, or high above or below. */
    private static double cylinder(Vector3f at) {
        return Math.max(Math.hypot(at.x, at.z), Math.abs(at.y));
    }

    private static double fog(double far, double start, double end) {
        return Math.clamp((far - start) / (end - start), 0, 1);
    }

    /** Wherever kept faces are used, the same fog falls on every corner as on fresh ones, however a ship is tilted. */
    @Test
    void keptFacesAreOnlyUsedWhereTheirFogIsRight() {
        Random random = new Random(2);
        int tilted = 0, refused = 0;
        double wrong = 0;
        for (int i = 0; i < 20_000; i++) {
            float start = 57.6f, end = 64, reach = 10;
            Matrix4f pose = new Matrix4f().translate(random.nextFloat() * 160 - 80, random.nextFloat() * 160 - 80, random.nextFloat() * 160 - 80).rotateY(random.nextFloat() * 6);
            if (i % 4 != 0) {
                pose.rotateX(random.nextFloat() * 0.6f - 0.3f).rotateZ(random.nextFloat() * 0.6f - 0.3f);
            }
            Vector3f corner = new Vector3f(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f).normalize(random.nextFloat() * reach);
            Vector3f fresh = pose.transformPosition(new Vector3f(corner)), kept = new Vector3f(corner).add(SolidMesh.offset(new Matrix4f(pose)));
            double off = Math.abs(fog(cylinder(fresh), start, end) - fog(cylinder(kept), start, end));
            if (SolidMesh.fogIsRight(pose, reach, FogShape.CYLINDER, start)) {
                assertEquals(0, off, 1e-2, "fog at " + fresh);
                tilted += i % 4 != 0 ? 1 : 0;
            } else {
                assertTrue(i % 4 != 0, "level it can always be kept");
                refused++;
                wrong = Math.max(wrong, off);
            }
            assertTrue(SolidMesh.fogIsRight(pose, reach, FogShape.SPHERE, start), "fog like a ball is always right");
        }
        assertTrue(tilted > 1000 && refused > 1000 && wrong > 0.99, tilted + " kept though tilted, " + refused + " sent anew, fog off by up to " + wrong);
    }

    @Test
    void aMeshReachesToItsFarthestCorner() {
        try (ByteBufferBuilder memory = new ByteBufferBuilder(1024)) {
            BufferBuilder out = new BufferBuilder(memory, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            for (float[] at : new float[][] {{1, 0, 0}, {0, 2, 0}, {-2, -3, 6}, {0, 0, 1}, {4, 0, 0}, {0, -5, 0}, {1, 1, 1}, {0, 0, 0}}) {
                out.addVertex(at[0], at[1], at[2]).setColor(-1).setUv(9, 9).setLight(LightTexture.FULL_BRIGHT).setNormal(0, 1, 0);
            }
            try (MeshData mesh = out.buildOrThrow()) {
                assertEquals(7, SolidMesh.reach(mesh), 1e-6);
            }
        }
    }

    /** What is sent anew must be as dark as the kept faces, which the shader darkens. Every way to write a corner goes through it. */
    @Test
    void facesSentAnewCanBeDarkerToo() {
        try (ByteBufferBuilder memory = new ByteBufferBuilder(1024)) {
            BufferBuilder out = new BufferBuilder(memory, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            VertexConsumer darker = new KeptFaces.Darker(out, 0.5f);
            darker.addVertex(1, 2, 3).setColor(200, 100, 50, 255).setUv(0, 0).setLight(0).setNormal(0, 1, 0);
            darker.addVertex(1, 2, 3).setColor(0xFFC86432).setUv(0, 0).setLight(0).setNormal(0, 1, 0);
            darker.addVertex(1, 2, 3).setColor(200 / 255f, 100 / 255f, 50 / 255f, 1f).setUv(0, 0).setLight(0).setNormal(0, 1, 0);
            darker.addVertex(1, 2, 3, 0xFFC86432, 0, 0, 0, 0, 0, 1, 0);
            try (MeshData mesh = out.buildOrThrow()) {
                for (int i = 0; i < 4; i++) {
                    int at = i * DefaultVertexFormat.BLOCK.getVertexSize() + DefaultVertexFormat.BLOCK.getOffset(VertexFormatElement.COLOR);
                    int[] seen = {mesh.vertexBuffer().get(at) & 255, mesh.vertexBuffer().get(at + 1) & 255, mesh.vertexBuffer().get(at + 2) & 255, mesh.vertexBuffer().get(at + 3) & 255};
                    assertArrayEquals(new int[] {100, 50, 25, 255}, seen, "corner " + i);
                }
            }
        }
    }

    /** The case that was found: ten degrees of pitch, a drum far below. Fresh it is clear, kept it would be gone. */
    @Test
    void aDrumFarBelowATiltedDeckIsNotLostInFog() {
        Matrix4f turn = new Matrix4f().rotateX((float) Math.toRadians(10));
        Vector3f fresh = new Vector3f(0, -48, 57.5f), kept = turn.invert(new Matrix4f()).transformPosition(new Vector3f(fresh));
        assertTrue(cylinder(fresh) < 57.6 && cylinder(kept) > 64, "clear at " + cylinder(fresh) + ", gone at " + cylinder(kept));
        Matrix4f pose = new Matrix4f().translate(fresh).mul(turn);
        assertTrue(!SolidMesh.fogIsRight(pose, 0, FogShape.CYLINDER, 57.6f), "it must be sent anew");
        assertTrue(SolidMesh.fogIsRight(pose, 10, FogShape.CYLINDER, 90), "but not where no fog is near");
    }
}
