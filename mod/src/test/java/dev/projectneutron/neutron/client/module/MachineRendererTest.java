package dev.projectneutron.neutron.client.module;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class MachineRendererTest {
    @Test
    void aPartKeepsItsLightUntilItHasGoneOnOrAWhileHasPassed() {
        MachineRenderer.Seen seen = new MachineRenderer.Seen(BlockPos.ZERO, 7, 100);
        assertTrue(seen.holds(BlockPos.ZERO, 99 + MachineRenderer.LIGHT_AGAIN));
        assertFalse(seen.holds(BlockPos.ZERO, 100 + MachineRenderer.LIGHT_AGAIN));
        assertFalse(seen.holds(BlockPos.ZERO.above(), 101));
        assertFalse(seen.holds(BlockPos.ZERO, 99));   // another world, or time was set back
    }
}
