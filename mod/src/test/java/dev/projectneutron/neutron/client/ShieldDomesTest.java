package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldDomesTest {
    /** At 12.5 million blocks a float steps by whole blocks, so the camera must be subtracted in double. */
    @Test
    void shieldKeepsItsSubBlockOffsetFarFromTheOrigin() {
        Vec3 cam = new Vec3(12_579_286.25, 80.0, -12_579_286.25);
        Vec3 center = cam.add(1.25, 0.5, -1.25);
        Bounds bounds = new Bounds();

        Dome dome = new Dome(1, 0L, BlockPos.ZERO, 7.5f, 0, ShieldPeople.PLAIN, NeutronShieldsPayload.STRENGTH_STEPS);
        ShieldLook look = new ShieldLook(1, dome.step(), false, 0f);
        look.strength(NeutronShieldsPayload.STEP_BROKEN, 1f); // as it fails nearly every tile is lit
        ShieldDomes.draw(bounds, new Matrix4f(), look, 1f, dome, cam, center, new Vec3(0, 0, 1), new Vec3(0, 1, 0), new Vec3(-1, 0, 0), 1f);

        assertTrue(bounds.vertices.size() > 2000);
        assertEquals(15.0, bounds.size(1), 0.2);

        assertEquals(1.25, bounds.center(0), 1.0e-3);
        assertEquals(0.5, bounds.center(1), 1.0e-3);
        assertEquals(-1.25, bounds.center(2), 1.0e-3);
    }

    /** The whole way: through the message, then middle and axes as the renderer takes them. */
    @Test
    void aShieldFarFromTheOriginStaysRoundAndInItsPlace() {
        for (int far : new int[] {0, (1 << 22) + 1, (1 << 23) + 1, 1 << 24, (1 << 24) + 1, 29_999_983}) {
            for (int sign : new int[] {1, -1}) {
                BlockPos block = new BlockPos(sign * far, 70, -sign * far);
                FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                NeutronShieldsPayload.encode(buf, new NeutronShieldsPayload(true, List.of(), List.of(new Dome(1, 0L, block, 7.5f, 0, ShieldPeople.PLAIN, 32)), List.of(), List.of()));
                Dome dome = NeutronShieldsPayload.decode(buf).placed().getFirst();

                Vec3 middle = ShieldDomes.inWorld(null, dome, 0, 0, 0);
                assertEquals(new Vec3(sign * (double) far + 0.5, 70.5, -sign * (double) far + 0.5), middle);
                Vec3 eye = middle.subtract(20.25, -3.0, 4.5);
                ShieldLook look = new ShieldLook(1, dome.step(), false, 0f);
                look.strength(NeutronShieldsPayload.STEP_BROKEN, 1f);
                Bounds bounds = new Bounds();
                ShieldDomes.draw(bounds, new Matrix4f(), look, 1f, dome, eye, middle, ShieldDomes.inWorld(null, dome, 1, 0, 0).subtract(middle),
                    ShieldDomes.inWorld(null, dome, 0, 1, 0).subtract(middle), ShieldDomes.inWorld(null, dome, 0, 0, 1).subtract(middle), 1f);
                double[] at = {20.25, -3.0, 4.5};
                for (int axis = 0; axis < 3; axis++) {
                    assertEquals(15.0, bounds.size(axis), 0.2, "size along " + axis + " at " + block);
                    assertEquals(at[axis], bounds.center(axis), 1.0e-3, "place along " + axis + " at " + block);
                }
            }
        }
    }

    /** Records vertex positions; the ball is symmetric, so its bounds are centred on the shield. */
    private static final class Bounds implements VertexConsumer {
        private final List<float[]> vertices = new ArrayList<>();

        double size(int axis) {
            return vertices.stream().mapToDouble(v -> v[axis]).max().orElseThrow() - vertices.stream().mapToDouble(v -> v[axis]).min().orElseThrow();
        }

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
