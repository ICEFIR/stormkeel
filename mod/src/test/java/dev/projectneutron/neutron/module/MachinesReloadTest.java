package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.crane.CraneField;
import dev.projectneutron.neutron.crane.CraneWork;
import dev.projectneutron.neutron.net.NeutronMachinesPayload;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A server runs, a crane is in the middle of a trip, and new files come: through the real reader, from the bytes on. */
class MachinesReloadTest {
    private static final ResourceLocation ID = id("crane");
    private static final String PLAIN = "{\"foot\": [0, 0, 0], \"parts\": [{\"name\": \"base\", \"parent\": null, \"mesh\": \"base\", \"hinge\": [0, 0, 0]}]}";

    /** By folder and name; null is a file that cannot be read from the disk. */
    private final Map<String, String> files = new LinkedHashMap<>();
    private final CraneSeat seat = new CraneSeat();
    private final CraneField deck = new CraneField(-10, -20, 30, 20);

    private static ResourceLocation id(String name) {
        return ResourceLocation.fromNamespaceAndPath("reload", name);
    }

    private static Machines.Whole check(Map<String, String> files) {
        return Machines.check(folder -> {
            Map<ResourceLocation, Resource> out = new HashMap<>();
            files.forEach((path, text) -> {
                if (path.startsWith(folder + "/")) {
                    out.put(id(path + ".json"), new Resource(null, () -> {
                        if (text == null) {
                            throw new IOException("the disk is broken");
                        }
                        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
                    }));
                }
            });
            return out;
        });
    }

    @BeforeEach
    void aTripRuns() {
        files.put("machines/crane", MachineCraneTest.MACHINE);
        files.put("machine_moves/crane", MachineCraneTest.MOVES);
        files.put("machine_cranes/crane", MachineCraneTest.FILE);
        files.put("machines/other", PLAIN);
        Machines.Whole whole = check(files);
        assertEquals(List.of(), whole.faults());
        assertTrue(Machines.exchange(whole, false));
        CraneWork crane = work(0);
        crane.put("iron", 12, -4, 1);
        crane.put("iron", 9, 4, 1);
        assertTrue(crane.next(deck, true, 0));
    }

    private CraneWork work(long now) {
        return seat.of(Machines.craneOfServer(ID), now, false);
    }

    /** Every kind of fault in every kind of file. */
    private Map<String, Map<String, String>> bad() {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        for (String folder : List.of("machines", "machine_moves", "machine_cranes", "machine_guns", "machine_drives")) {
            for (var text : Map.of("open", "{", "empty", "", "number", "7", "list", "[]", "nothing in it", "{}", "deep", "[".repeat(20_000), "bad letter", "{\"\\uZZZZ\": 1}", "long", "{\"a\": \"" + "x".repeat(1 << 20) + "\"}").entrySet()) {
                out.put(folder + " " + text.getKey(), Map.of(folder + "/crane", text.getValue()));
            }
            Map<String, String> broken = new HashMap<>();
            broken.put(folder + "/crane", null);
            out.put(folder + " unreadable", broken);
            if (!folder.equals("machines")) {
                out.put(folder + " of no machine", Map.of(folder + "/nobody", folder.equals("machine_moves") ? MachineCraneTest.MOVES : folder.equals("machine_cranes") ? MachineCraneTest.FILE : "{\"loop\": \"ram\"}"));
            }
        }
        out.remove("machine_guns nothing in it");       // that is a machine without guns
        out.put("another machine", Map.of("machines/other", "{"));
        out.put("a new machine", Map.of("machines/new", PLAIN.replace("hinge", "hing")));
        out.put("the crane's joint", Map.of("machine_cranes/crane", MachineCraneTest.FILE.replace("\"yoke\"", "\"yoke 7\"")));
        out.put("the crane's trays", Map.of("machine_cranes/crane", MachineCraneTest.FILE.replace("\"places\": [0]", "\"places\": [0, 4]")));
        out.put("the crane's speed", Map.of("machine_cranes/crane", MachineCraneTest.FILE.replace("\"roll\": 0.5", "\"roll\": 0")));
        out.put("a longer crane's file", Map.of("machine_cranes/crane", MachineCraneTest.FILE.replace("{\"zero\"", "{\"a\": \"" + "x".repeat(NeutronMachinesPayload.MOST_LETTERS_OF_CRANE) + "\", \"zero\"")));
        out.put("a joint that is gone", Map.of("machines/crane", MachineCraneTest.MACHINE.replace("\"yoke\"", "\"hook\"")));
        out.put("a mark that is gone", Map.of("machine_moves/crane", MachineCraneTest.MOVES.replace("\"taken\"", "\"given\"")));
        Map<String, String> many = new HashMap<>();
        for (int i = 0; i < NeutronMachinesPayload.MOST - 1; i++) {
            many.put("machines/m" + i, PLAIN);
        }
        out.put("one machine too many", many);
        return out;
    }

    /** After a server has stopped nothing of its machines is kept, also after a reload that was refused. The next world begins with its own files. */
    @Test
    void aServerThatStopsTakesItsMachinesWithIt() {
        files.put("machine_drives/crane", "{\"loop\": \"nothing\"}");      // refused when a world is opened, and that is remembered
        assertTrue(Machines.exchange(check(files), false));
        MachineGuns.FILES.learn(id("other"), "{");
        assertTrue(MachineDrive.FILES.refuses(ID) && MachineGuns.FILES.refuses(id("other")));
        assertFalse(Machines.exchange(check(Map.of("machines/crane", "{")), true));
        Machines.forgetServer();
        Machines.Whole now = Machines.inForce();
        assertEquals(Map.of(), now.files());
        assertNull(Machines.ofServer(ID));
        assertNull(Machines.movesOfServer(ID));
        assertNull(Machines.craneOfServer(ID));
        assertEquals(ServerFiles.Checked.nothing(), now.guns());
        assertEquals(ServerFiles.Checked.nothing(), now.drives());
        files.remove("machine_drives/crane");
        assertTrue(Machines.exchange(check(files), false));
        assertNotNull(Machines.craneOfServer(ID));
    }

    @Test
    void aBadSetChangesNothingAtAll() {
        long now = 11;
        Machines.Whole before = Machines.inForce();
        List<NeutronMachinesPayload> sent = NeutronMachinesPayload.all(before.files());
        CraneWork crane = work(now);
        CompoundTag saved = seat.save(now), told = crane.tell();
        assertTrue(crane.busy());
        for (var fault : bad().entrySet()) {
            Map<String, String> next = new LinkedHashMap<>(files);
            next.putAll(fault.getValue());
            Machines.Whole whole = check(next);
            assertFalse(whole.good(), fault.getKey());
            assertFalse(Machines.exchange(whole, true), fault.getKey());
            Machines.Whole after = Machines.inForce();
            assertTrue(after.known() == before.known() && after.guns() == before.guns() && after.drives() == before.drives(), fault.getKey());
            assertEquals(sent, NeutronMachinesPayload.all(after.files()), fault.getKey());
            assertSame(crane, work(now), fault.getKey());
            assertEquals(saved, seat.save(now), fault.getKey());
            assertEquals(told, crane.tell(), fault.getKey());
        }
    }

    /** Nor does a reload that brings the same files again, or another machine. */
    @Test
    void theSameFilesStopNothing() {
        CraneWork crane = work(11);
        files.put("machines/new", PLAIN);
        assertTrue(Machines.exchange(check(files), true));
        assertNotNull(Machines.ofServer(id("new")));
        assertSame(crane, work(11));
        assertTrue(crane.busy());
    }

    @Test
    void anotherGoodFileLosesNothing() {
        files.put("machine_cranes/crane", MachineCraneTest.FILE.replace("\"long\": 1,", "\"long\": 1.3,"));
        var place = work(11).at(11);
        assertTrue(Machines.exchange(check(files), true));
        assertEquals(2, work(11).seen(11).size());
        assertEquals(place, work(11).at(11));
        files.keySet().removeIf(path -> path.endsWith("/crane"));
        assertTrue(Machines.exchange(check(files), true), "whoever takes the machine away means it");
        assertNull(work(12));
        assertNull(Machines.ofServer(ID));
        aTripReturns();
    }

    private void aTripReturns() {
        files.put("machines/crane", MachineCraneTest.MACHINE);
        files.put("machine_moves/crane", MachineCraneTest.MOVES);
        files.put("machine_cranes/crane", MachineCraneTest.FILE);
        assertTrue(Machines.exchange(check(files), true));
        assertEquals(2, work(13).seen(13).size(), "its shells have waited for it");
    }

    /** As many as may be sent arrive; one more is refused, see above. When a world is opened, the first ones are used. */
    @Test
    void asManyAsAPlayerCanBeTold() {
        for (int i = 0; i < NeutronMachinesPayload.MOST - 2; i++) {
            files.put("machines/m" + i, PLAIN);
        }
        assertTrue(Machines.exchange(check(files), true));
        arrives();
        files.put("machines/one_more", PLAIN);
        assertFalse(Machines.exchange(check(files), true));
        arrives();
        assertTrue(Machines.exchange(check(files), false));
        arrives();
    }

    private static void arrives() {
        Map<ResourceLocation, NeutronMachinesPayload.Files> all = Machines.inForce().files(), so = null;
        assertEquals(NeutronMachinesPayload.MOST, all.size());
        NeutronMachinesPayload.Arriving arriving = new NeutronMachinesPayload.Arriving();
        for (NeutronMachinesPayload one : NeutronMachinesPayload.all(all)) {
            so = arriving.take(one);
        }
        assertEquals(all, so);
    }

    /** When a world is opened there is nothing to go back to: the crane is refused, whatever is wrong with its file, and its machine knows that. */
    @Test
    void aCraneThatIsBadFromTheStartIsRefused() {
        bad().forEach((fault, change) -> {
            if (change.containsKey("machine_cranes/crane") || change.containsKey("machine_moves/crane")) {
                Map<String, String> next = new LinkedHashMap<>(files);
                next.putAll(change);
                assertTrue(Machines.exchange(check(next), false), fault);
                assertTrue(Machines.refusesCrane(ID) && Machines.craneOfServer(ID) == null && Machines.ofServer(ID) != null, fault);
            }
        });
    }
}
