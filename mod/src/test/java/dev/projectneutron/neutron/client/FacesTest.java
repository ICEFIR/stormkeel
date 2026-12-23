package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.client.model.pipeline.QuadBakingVertexConsumer;
import org.junit.jupiter.api.Test;

class FacesTest {
    private static BakedQuad face(int light) {
        QuadBakingVertexConsumer face = Faces.begin(null, Direction.UP, light);
        for (int i = 0; i < 4; i++) {
            face.addVertex(i / 2, 1, i % 3 == 0 ? 0 : 1).setColor(-1).setUv(0, 0).setLight(0).setNormal(0, 1, 0);
        }
        return face.bakeQuad();
    }

    @Test
    void onlyAFaceWithItsOwnLightGoesWithoutSmoothLight() {
        assertTrue(face(0).hasAmbientOcclusion() && face(0).isShade(), "a plain face");
        assertTrue(!face(15).hasAmbientOcclusion() && !face(15).isShade(), "a shining one");
    }
}
