package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class StillWaterModelTest {
    /** Faint in the dark, never less in more light, and all of it in any room lit well enough to live in. */
    @Test
    void aPondFadesWhereNoLightFallsOnIt() {
        assertEquals(5, StillWaterModel.least(13, 0));
        for (int falls = 1; falls <= 15; falls++) {
            assertTrue(StillWaterModel.least(13, falls) >= StillWaterModel.least(13, falls - 1));
        }
        for (int falls = 8; falls <= 15; falls++) {
            assertEquals(13, StillWaterModel.least(13, falls));
        }
    }

    /** Strokes at one border end all over its room, not in a line. */
    @Test
    void strokesEndAtManyPlaces() {
        for (int room : new int[] {8, 16}) {
            for (int column = -40; column < 40; column++) {
                Set<Integer> ends = new HashSet<>();
                for (int row = -64; row < 64; row += 2) {
                    int end = StillWaterModel.end(column, row, room);
                    assertTrue(end >= 0 && end < room);
                    ends.add(end);
                }
                assertTrue(ends.size() > room / 2, "border " + column + " has its ends only at " + ends);
            }
        }
    }

    /** Water with more on it shows its upper rim on every side where a surface lies beside it, and only there. */
    @Test
    void aRimIsDrawnOnlyWhereWaterRisesAboveASurface() {
        BlockPos at = new BlockPos(3, 5, -7);
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos beside = at.relative(side);
            assertEquals(1 << side.ordinal(), StillWaterModel.steps(Set.of(at, at.above(), beside)::contains, at));
            assertEquals(0, StillWaterModel.steps(Set.of(at, at.above(), beside, beside.above())::contains, at), "both rise");
            assertEquals(0, StillWaterModel.steps(Set.of(at, beside)::contains, at), "neither rises");
            assertEquals(0, StillWaterModel.steps(Set.of(at, beside, beside.above())::contains, at), "only the other rises");
            assertEquals(0, StillWaterModel.steps(Set.of(at, at.above())::contains, at), "no water beside it");
        }
    }

    /** Two blocks that share a corner give it the same light, and a lamp in a space without water, such as another ship's, gives none. */
    @Test
    void cornersAgreeAndTakeNoLightFromOutsideThePond() {
        Random random = new Random(4);
        for (int round = 0; round < 200; round++) {
            Map<BlockPos, Integer> pond = new HashMap<>();
            for (int i = 0; i < 16; i++) {
                if (random.nextInt(4) > 0) {
                    pond.put(new BlockPos(i % 4, 0, i / 4), random.nextInt(8));
                }
            }
            Map<List<Integer>, Integer> corners = new HashMap<>();
            for (BlockPos at : pond.keySet()) {
                int[] falls = StillWaterModel.falls(p -> pond.getOrDefault(p, 15), pond::containsKey, at);
                for (int corner = 0; corner < 4; corner++) {
                    int x = at.getX() + corner % 2, z = at.getZ() + corner / 2;
                    int wanted = pond.entrySet().stream().filter(e -> x - e.getKey().getX() >= 0 && x - e.getKey().getX() <= 1 && z - e.getKey().getZ() >= 0 && z - e.getKey().getZ() <= 1).mapToInt(Map.Entry::getValue).max().orElseThrow();
                    assertEquals(wanted, falls[corner]);
                    assertEquals(falls[corner], corners.computeIfAbsent(List.of(x, z), k -> falls[Math.max(0, Math.min(3, k.get(0) - at.getX() + 2 * (k.get(1) - at.getZ())))]));
                }
            }
        }
    }
}
