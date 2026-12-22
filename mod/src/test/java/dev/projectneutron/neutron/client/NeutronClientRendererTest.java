package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NeutronClientRendererTest {
    /** At 12.5 million blocks a float steps by whole blocks, so the camera must be subtracted in double. */
    @Test
    void shieldKeepsItsSubBlockOffsetFarFromTheOrigin() {
        Vec3 cam = new Vec3(12_579_286.25, 80.0, -12_579_286.25);
        Vec3 center = cam.add(1.25, 0.5, -1.25);
        Bounds bounds = new Bounds();

        NeutronClientRenderer.drawHexShieldCage(bounds, new Matrix4f(), center, cam, 7.5f, new float[]{1f, 1f, 1f, 1f});

        assertEquals(1.25, bounds.center(0), 1.0e-3);
        assertEquals(0.5, bounds.center(1), 1.0e-3);
        assertEquals(-1.25, bounds.center(2), 1.0e-3);
    }

    /** Records vertex positions; the cage is symmetric, so its bounds are centred on the shield. */
    private static final class Bounds implements VertexConsumer {
        private final List<float[]> vertices = new ArrayList<>();

        double center(int axis) {
            double min = vertices.stream().mapToDouble(v -> v[axis]).min().orElseThrow();
            double max = vertices.stream().mapToDouble(v -> v[axis]).max().orElseThrow();
            return (min + max) / 2.0;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            vertices.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            return this;
        }
    }
}
