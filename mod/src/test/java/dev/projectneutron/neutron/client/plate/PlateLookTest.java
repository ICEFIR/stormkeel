package dev.projectneutron.neutron.client.plate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.client.ShipLight;
import dev.projectneutron.neutron.module.Plate;
import dev.projectneutron.neutron.module.PlateMesh;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class PlateLookTest {
    /** A narrow plate that only one block holds, at one end; at the other the light of its rim is looked for two chunks on. It is dark all round, so nothing of it may be lit. */
    @Test
    void theFarEndOfANarrowPlateIsNotLitByASkyNobodyLookedFor() {
        Plate plate = new Plate(1, new Vector3d[] {new Vector3d(15.75, 1, 0.143), new Vector3d(31.6875, 1, 0.25), new Vector3d(31.6875, 1, 0.3125), new Vector3d(15.75, 1, 0.2055)}, 0.5, null);
        assertNull(plate.wrong(), "a plate that may stand");
        Set<BlockPos> bodies = plate.fills().keySet();
        ShipLight.Chunks all = new ShipLight.Chunks(true, new ChunkPos(0, 0), ChunkPos.rangeClosed(new ChunkPos(0, 0), 1).collect(Collectors.toSet()));
        boolean beyond = false;
        for (PlateMesh.Face face : PlateMesh.of(plate, List.of(), false)) {
            Vector3d middle = new Vector3d();
            for (Vector3d p : face.at()) {
                middle.add(p);
            }
            middle.div(face.at().length);
            BlockPos home = PlateMesh.home(bodies, middle, face.normal());
            List<BlockPos> places = PlateLook.before(middle, face.normal());
            beyond |= places.stream().anyMatch(at -> new ChunkPos(at).x > 1);
            assertEquals(0, all.brightest(at -> 0, places, home), "the face at " + middle);
        }
        assertTrue(beyond, "one of them must be looked for beyond the chunks that were taken down");
    }
}
