package dev.projectneutron.neutron.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.projectneutron.neutron.net.NeutronMachinesPayload.Arriving;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class NeutronMachinesPayloadTest {
    private static ResourceLocation id(String name) {
        return ResourceLocation.fromNamespaceAndPath("neutron", name);
    }

    private static NeutronMachinesPayload sent(NeutronMachinesPayload one) {
        FriendlyByteBuf wire = new FriendlyByteBuf(Unpooled.buffer());
        NeutronMachinesPayload.STREAM_CODEC.encode(wire, one);
        return NeutronMachinesPayload.STREAM_CODEC.decode(wire);
    }

    @Test
    void allMachinesArriveTogether() {
        Map<ResourceLocation, String> all = new TreeMap<>(Map.of(id("wheel"), "{}", id("turret"), "{\"parts\":[]}", id("large"), "x".repeat(NeutronMachinesPayload.MOST_LETTERS)));
        Arriving arriving = new Arriving();
        for (int round = 0; round < 2; round++) {   // again after a reload
            List<NeutronMachinesPayload> row = NeutronMachinesPayload.all(all);
            for (int i = 0; i < row.size(); i++) {
                Map<ResourceLocation, String> so = arriving.take(sent(row.get(i)));
                if (i < row.size() - 1) {
                    assertNull(so);
                } else {
                    assertEquals(all, so);
                }
            }
        }
        assertEquals(Map.of(), arriving.take(sent(NeutronMachinesPayload.all(Map.of()).getFirst())), "none is an answer too");
    }

    @Test
    void whatDoesNotFollowIsDropped() {
        Arriving arriving = new Arriving();
        assertNull(arriving.take(new NeutronMachinesPayload(1, 2, id("b"), "")), "the first is missing");
        assertNull(arriving.take(new NeutronMachinesPayload(0, 3, id("a"), "")));
        assertNull(arriving.take(new NeutronMachinesPayload(2, 3, id("c"), "")), "the second is missing");
        assertNull(arriving.take(new NeutronMachinesPayload(1, 3, id("b"), "")), "and it stays so until a new row");
        assertNull(arriving.take(new NeutronMachinesPayload(0, 1_000_000, id("a"), "")));
        assertNull(arriving.take(new NeutronMachinesPayload(0, -1, id("a"), "")));
        assertNull(arriving.take(new NeutronMachinesPayload(0, 3, id("a"), "")));
        assertNull(arriving.take(new NeutronMachinesPayload(1, 2, id("b"), "")), "another count is another row");
        assertNull(arriving.take(new NeutronMachinesPayload(0, 2, id("a"), "")));
        assertNull(arriving.take(new NeutronMachinesPayload(1, 2, id("a"), "")), "one machine twice");
        assertNull(arriving.take(new NeutronMachinesPayload(0, 2, id("a"), "")));
        arriving.clear();
        assertNull(arriving.take(new NeutronMachinesPayload(1, 2, id("b"), "")), "the player has left meanwhile");
        assertEquals(Map.of(id("a"), "{}"), arriving.take(new NeutronMachinesPayload(0, 1, id("a"), "{}")));
        assertThrows(RuntimeException.class, () -> sent(new NeutronMachinesPayload(0, 1, id("a"), "x".repeat(NeutronMachinesPayload.MOST_LETTERS + 1))));
    }
}
