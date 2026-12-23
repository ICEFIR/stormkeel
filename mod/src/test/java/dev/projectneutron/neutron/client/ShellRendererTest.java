package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronFlightsPayload.Hit;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class ShellRendererTest {
    @Test
    void whoLeavesTakesNoHitsAlong() {
        Impacts.add(List.of(new Hit(NeutronFlightsPayload.STUCK, Vec3.ZERO, new Vec3(1.0, 0.0, 0.0), 1)));
        assertEquals(1, Impacts.waiting());
        ShellRenderer.onClientLoggingOut(null);
        assertEquals(0, Impacts.waiting(), "they would show up in the next world");
    }
}
