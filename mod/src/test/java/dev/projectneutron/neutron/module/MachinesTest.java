package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.junit.jupiter.api.Test;

class MachinesTest {
    private static ResourceLocation id(String name) {
        return ResourceLocation.fromNamespaceAndPath("test", name);
    }

    /** Whatever one file does, the next one is read. */
    @Test
    void aBadFileStopsNoOther() {
        String good = "{\"foot\": [0, 0, 0], \"parts\": [{\"name\": \"base\", \"parent\": null, \"mesh\": \"base\", \"hinge\": [0, 0, 0]}]}";
        Map<String, String> files = new LinkedHashMap<>();
        files.put("deep", "[".repeat(20_000) + "0" + "]".repeat(20_000));
        files.put("deep_behind_a_comment", "# \"\n" + "[".repeat(20_000) + "0" + "]".repeat(20_000));
        files.put("deep_and_open", "{\"parts\": " + "[".repeat(20_000));
        files.put("blank", " ".repeat(2_000_000) + good);
        files.put("empty", "");
        files.put("number", "7");
        files.put("bad_letter", "{\"bad\": \"\\uZZZZ\"}");
        files.put("bad_letter_in_a_name", "{\"\\uZZZZ\": 1}");
        files.put("good", good);
        Map<ResourceLocation, Resource> resources = new LinkedHashMap<>();
        files.forEach((name, text) -> resources.put(id("machines/" + name + ".json"), new Resource(null, () -> new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))));
        Map<ResourceLocation, Resource> moves = new LinkedHashMap<>();
        files.forEach((name, text) -> moves.put(id("machine_moves/" + name + ".json"), new Resource(null, () -> new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))));
        Machines.Whole whole = Machines.check(folder -> folder.equals("machines") ? resources : folder.equals("machine_moves") ? moves : Map.of());
        assertEquals(Set.of(id("good")), whole.files().keySet());
        assertEquals("", whole.files().get(id("good")).moves(), "its moves are no good, but it is here");
        assertFalse(whole.good());
    }
}
