package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class PictureModelTest {
    /** The light of a lamp that falls by one with every block. */
    private static int lamp(BlockPos at) {
        return LightTexture.pack(Math.max(0, 14 - at.distManhattan(new BlockPos(3, 2, 1))), Math.clamp(at.getY(), 0, 15));
    }

    /** Where two wedges of a diagonal wall meet, beside or above each other, both have the same light. */
    @Test
    void wedgesOfOneWallShareTheLightOfTheirEdge() {
        for (int x = -6; x < 6; x++) {
            for (int step : new int[] {1, -1}) {
                for (int y = 0; y < 5; y++) {
                    BlockPos pos = new BlockPos(x, y, step * x);
                    int[] own = PictureModel.lights(PictureModelTest::lamp, pos), beside = PictureModel.lights(PictureModelTest::lamp, pos.offset(1, 0, step)), above = PictureModel.lights(PictureModelTest::lamp, pos.above());
                    int far = step > 0 ? 3 : 1, near = 3 - far;   // the corners to the east and to the west on this line
                    for (int height = 0; height < 3; height++) {
                        assertEquals(own[far + 4 * height], beside[near + 4 * height], "beside " + pos + " at height " + height);
                    }
                    assertEquals(own[far + 8], above[far], "above " + pos);
                    assertEquals(own[near + 8], above[near], "above " + pos);
                }
            }
        }
    }
}
