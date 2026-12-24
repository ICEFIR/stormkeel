package dev.projectneutron.neutron.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.projectneutron.neutron.net.NeutronMachinesPayload.Arriving;
import dev.projectneutron.neutron.net.NeutronMachinesPayload.Files;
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

    private static Files files(String machine) {
        return new Files(machine, "", "");
    }

    private static NeutronMachinesPayload sent(NeutronMachinesPayload one) {
        FriendlyByteBuf wire = new FriendlyByteBuf(Unpooled.buffer());
        NeutronMachinesPayload.STREAM_CODEC.encode(wire, one);
        return NeutronMachinesPayload.STREAM_CODEC.decode(wire);
    }

    @Test
    void allMachinesArriveTogether() {
        Map<ResourceLocation, Files> all = new TreeMap<>(Map.of(id("wheel"), files("{}"), id("turret"), new Files("{\"parts\":[]}", "{\"format\":1}", "{\"zero\":[]}"), id("large"), new Files("x".repeat(NeutronMachinesPayload.MOST_LETTERS), "y".repeat(NeutronMachinesPayload.MOST_LETTERS_OF_MOVES), "z".repeat(NeutronMachinesPayload.MOST_LETTERS_OF_CRANE))));
        Arriving arriving = new Arriving();
        for (int round = 0; round < 2; round++) {   // again after a reload
            List<NeutronMachinesPayload> row = NeutronMachinesPayload.all(all);
            for (int i = 0; i < row.size(); i++) {
                Map<ResourceLocation, Files> so = arriving.take(sent(row.get(i)));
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
        assertNull(arriving.take(new NeutronMachinesPayload(1, 2, id("b"), files(""))), "the first is missing");
        assertNull(arriving.take(new NeutronMachinesPayload(0, 3, id("a"), files(""))));
        assertNull(arriving.take(new NeutronMachinesPayload(2, 3, id("c"), files(""))), "the second is missing");
        assertNull(arriving.take(new NeutronMachinesPayload(1, 3, id("b"), files(""))), "and it stays so until a new row");
        assertNull(arriving.take(new NeutronMachinesPayload(0, 1_000_000, id("a"), files(""))));
        assertNull(arriving.take(new NeutronMachinesPayload(0, -1, id("a"), files(""))));
        assertNull(arriving.take(new NeutronMachinesPayload(0, 3, id("a"), files(""))));
        assertNull(arriving.take(new NeutronMachinesPayload(1, 2, id("b"), files(""))), "another count is another row");
        assertNull(arriving.take(new NeutronMachinesPayload(0, 2, id("a"), files(""))));
        assertNull(arriving.take(new NeutronMachinesPayload(1, 2, id("a"), files(""))), "one machine twice");
        assertNull(arriving.take(new NeutronMachinesPayload(0, 2, id("a"), files(""))));
        arriving.clear();
        assertNull(arriving.take(new NeutronMachinesPayload(1, 2, id("b"), files(""))), "the player has left meanwhile");
        assertEquals(Map.of(id("a"), files("{}")), arriving.take(new NeutronMachinesPayload(0, 1, id("a"), files("{}"))));
        assertThrows(RuntimeException.class, () -> sent(new NeutronMachinesPayload(0, 1, id("a"), files("x".repeat(NeutronMachinesPayload.MOST_LETTERS + 1)))));
    }
}
