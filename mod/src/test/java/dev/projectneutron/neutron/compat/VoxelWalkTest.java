package dev.projectneutron.neutron.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoxelWalkTest {
    private record Step(BlockPos at, double share) {}

    private static List<Step> walk(Vec3 from, Vec3 to) {
        List<Step> steps = new ArrayList<>();
        VoxelWalk.walk(from, to, (x, y, z, share) -> steps.add(new Step(new BlockPos(x, y, z), share)));
        return steps;
    }

    /** Against many small steps: every block they come to is walked, at that time, and each next one is a neighbour. */
    @Test
    void everyBlockOnTheWayInOrder() {
        Random random = new Random(5);
        for (int run = 0; run < 300; run++) {
            Vec3 from = new Vec3(random.nextDouble(-9.0, 9.0), random.nextDouble(-9.0, 9.0), random.nextDouble(-9.0, 9.0));
            Vec3 to = from.add(random.nextDouble(-7.0, 7.0), run % 3 == 0 ? 0.0 : random.nextDouble(-7.0, 7.0), random.nextDouble(-7.0, 7.0));
            List<Step> steps = walk(from, to);
            assertEquals(new Step(BlockPos.containing(from), 0.0), steps.getFirst());
            assertEquals(BlockPos.containing(to), steps.getLast().at);
            for (int i = 1; i < steps.size(); i++) {
                assertEquals(1, steps.get(i - 1).at.distManhattan(steps.get(i).at));
                assertTrue(steps.get(i - 1).share <= steps.get(i).share && steps.get(i).share <= 1.0);
            }
            int at = 0;
            for (int i = 0; i <= 2000; i++) {
                double share = i / 2000.0;
                BlockPos here = BlockPos.containing(from.lerp(to, share));
                while (!steps.get(at).at.equals(here)) {
                    at++;
                    assertTrue(at < steps.size(), "the walk misses " + here);
                }
                double leaves = at + 1 < steps.size() ? steps.get(at + 1).share : 1.0;
                assertTrue(steps.get(at).share <= share + 1.0e-9 && share <= leaves + 1.0e-9);
            }
        }
    }

    @Test
    void straightWaysAndNoWay() {
        assertEquals(4, walk(new Vec3(0.5, 0.5, 0.5), new Vec3(-2.5, 0.5, 0.5)).size());
        assertEquals(1, walk(new Vec3(0.5, 0.5, 0.5), new Vec3(0.5, 0.5, 0.5)).size());
        assertEquals(4, walk(new Vec3(1.0, 5.0, 1.0), new Vec3(4.0, 5.0, 1.0)).size(), "along an edge it is in one row of blocks");
        List<Step> stopped = new ArrayList<>();
        VoxelWalk.walk(Vec3.ZERO, new Vec3(9.0, 0.0, 0.0), (x, y, z, share) -> stopped.add(new Step(new BlockPos(x, y, z), share)) && x < 2);
        assertEquals(3, stopped.size());
    }
}
