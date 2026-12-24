package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

class ShipMapTest {
    @Test
    void everyScaleShowsTheSameBlocks() {
        byte[] halves = new byte[4096];
        Random random = new Random(3);
        for (int i = 0; i < 60; i++) {
            halves[random.nextInt(4096)] = (byte) (1 + random.nextInt(255));
        }
        ShipMap.Column column = new ShipMap.Column() {
            @Override
            public Object chunk() {
                return halves;
            }

            @Override
            public long mark() {
                return 0;
            }

            @Override
            public boolean isEmpty(int sectionY) {
                return sectionY != -2;
            }

            @Override
            public void halves(int sectionY, byte[] into) {
                System.arraycopy(halves, 0, into, 0, into.length);
            }
        };
        for (int scale : new int[] {1, 2, 4, 8}) {
            FakeMapCard card = new FakeMapCard();
            ShipMap map = new ShipMap(card, new DrawnPart.Room(0), new BlockPos(-33, -40, 18), new BlockPos(-1, 3, 40), scale);
            map.refresh(Map.of(ChunkPos.asLong(-2, 1), column), List.of(), BlockPos.ZERO, BlockPos.ZERO);
            while (map.hasWork()) {
                map.work(true, 0);
            }
            FakeMapCard.Texture cells = card.held.get(map.cells), coarse = card.held.get(map.coarse);
            for (int x = 0; x < 48 * 2 / scale; x++) {
                for (int y = 0; y < 64 * 2 / scale; y++) {
                    for (int z = 0; z < 32 * 2 / scale; z++) {
                        boolean solid = false;
                        // half blocks from the lowest corner of the map; the section begins at -32, -32, 16
                        for (int i = 0; i < scale * scale * scale; i++) {
                            int hx = x * scale + i % scale - 2 * (-32 - map.zero.getX()), hy = y * scale + i / scale % scale - 2 * (-32 - map.zero.getY()), hz = z * scale + i / scale / scale - 2 * (16 - map.zero.getZ());
                            if (hx >= 0 && hy >= 0 && hz >= 0 && hx < 32 && hy < 32 && hz < 32) {
                                int block = halves[(hx >> 1) + 16 * ((hz >> 1) + 16 * (hy >> 1))] & 255;
                                solid |= scale == 1 ? (block >> (hx & 1) + 2 * (hy & 1) + 4 * (hz & 1) & 1) != 0 : block != 0;
                            }
                        }
                        assertEquals(solid, FakeMapCard.solid(cells, x, y, z), scale + ": " + x + " " + y + " " + z);
                        if (solid) {
                            assertNotEquals(0, coarse.at(x >> 3, y >> 3, z >> 3), "the coarse level knows");
                        }
                    }
                }
            }
        }
    }
}
