package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class TurbinesTest {
    @Test
    void aPlayerIsToldOnlyWhenSomethingChanges() {
        Turbines.Told told = new Turbines.Told();
        assertTrue(told.isStale(Level.OVERWORLD, 0, 0), "who has just joined knows nothing");
        assertFalse(told.isStale(Level.OVERWORLD, 0, 0));
        assertTrue(told.isStale(Level.OVERWORLD, 1, 0), "another turbine");
        assertTrue(told.isStale(Level.OVERWORLD, 1, 1), "another ship in sight");
        assertTrue(told.isStale(Level.NETHER, 1, 1), "another dimension");
        assertFalse(told.isStale(Level.NETHER, 1, 1));

        var holo = new NeutronBattleSnapshotPayload.DrydockHoloDto(0L, 1f, 2f, 3f, 0.5f, 1);
        assertFalse(told.change(List.of()), "nothing to begin with");
        assertTrue(told.change(List.of(holo)));
        assertFalse(told.change(List.of(holo)));
        assertTrue(told.change(List.of()));
    }

    @Test
    void theBudgetCoversTheEncodedSize() {
        var snapshot = new NeutronBattleSnapshotPayload(1L, true, List.of(new NeutronBattleSnapshotPayload.DrydockHoloDto(0L, 1f, 2f, 3f, 0.5f, 1)));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronBattleSnapshotPayload.encode(buf, snapshot);
        assertTrue(buf.readableBytes() <= snapshot.wireBytes());
    }
}
