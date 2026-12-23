package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldSyncTest {
    private static final int BROKEN = NeutronShieldsPayload.STEP_BROKEN;

    private final Map<Integer, Dome> server = new HashMap<>();
    /** What a client makes of the messages, after a trip through the codec. */
    private final Map<Integer, Dome> client = new HashMap<>();
    private final ShieldSync sync = new ShieldSync();
    private NeutronShieldsPayload last;

    private void shields(int count, int step) {
        for (int id = 1; id <= count; id++) {
            server.put(id, new Dome(id, 0L, new BlockPos(id, 64, -id), 7.5f, id % 5, ShieldPeople.of(id % 4), step));
        }
    }

    private void step(int id, int step) {
        server.computeIfPresent(id, (i, d) -> d.withStep(step));
        sync.changed(id);
    }

    /** One tick with room for so many bytes. */
    private boolean tick(int bytes) {
        last = sync.next(bytes, server::get);
        if (last == null) {
            return false;
        }
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronShieldsPayload.encode(buf, last);
        assertTrue(buf.readableBytes() <= last.wireBytes() && last.wireBytes() <= bytes, last.wireBytes() + " bytes are more than " + bytes);
        NeutronShieldsPayload got = NeutronShieldsPayload.decode(buf);
        assertEquals(last, got);
        if (got.reset()) {
            client.clear();
        }
        got.gone().forEach(client::remove);
        got.placed().forEach(d -> client.put(d.id(), d));
        got.told().forEach(s -> client.computeIfPresent(s.id(), (id, d) -> d.withStep(s.step())));
        return true;
    }

    @Test
    void whoJoinsGetsEveryShieldInPiecesWhileTheyChange() {
        shields(NeutronShieldsPayload.MAX_SHIELDS, 32);
        sync.see(new ArrayList<>(server.values()));
        int ticks = 0;
        while (tick(3072)) {
            ticks++;
            int id = ticks * 37 % 4096 + 1;
            if (ticks < 35) {
                step(id, ticks % 7 == 0 ? BROKEN : ticks % 32);
            }
        }
        assertEquals(server, client);
        assertTrue(ticks >= 4096 * 30 / 3072 && ticks < 60, ticks + " ticks");
    }

    @Test
    void manyChangesInOneTickAreToldOnceAndBreaksFirst() {
        shields(2000, 32);
        sync.see(new ArrayList<>(server.values()));
        while (tick(1 << 20)) { }
        for (int round = 0; round < 9; round++) { // nine explosions, each at all of them
            for (int id = 1; id <= 2000; id++) {
                step(id, id > 1900 && round == 8 ? BROKEN : 31 - round);
            }
        }
        assertTrue(tick(1000));
        assertEquals(197, last.told().size());
        assertEquals(IntStream.rangeClosed(1901, 2000).boxed().toList(), last.told().stream().filter(s -> s.step() == BROKEN).map(NeutronShieldsPayload.Strength::id).toList());
        assertTrue(last.told().subList(0, 100).stream().allMatch(s -> s.step() == BROKEN), "breaks go first");
        int ticks = 1;
        while (tick(1000)) {
            ticks++;
        }
        assertEquals(11, ticks);
        assertEquals(server, client);
    }

    @Test
    void whatComesBackToItsOldStepIsNotWorthAWord() {
        shields(3, 20);
        sync.see(new ArrayList<>(server.values()));
        tick(1000);
        step(2, 19);
        step(2, 20);
        assertNull(sync.next(1000, server::get));
        assertNull(sync.next(1000, server::get));
    }

    @Test
    void shieldsThatGoComeOrChangeTheirCrystalFollow() {
        shields(5, 20);
        sync.see(new ArrayList<>(server.values()));
        tick(1000);
        server.remove(4);
        server.put(9, new Dome(9, 7L, new BlockPos(1, 2, 3), 7.5f, 2, ShieldPeople.DWARF, 5));
        server.computeIfPresent(1, (id, d) -> new Dome(1, 0L, d.block(), 7.5f, 4, ShieldPeople.FAE, 11));
        sync.see(new ArrayList<>(server.values()));
        tick(1000);
        assertEquals(List.of(4), last.gone());
        assertEquals(server, client);

        sync.forgetAll();
        server.clear();
        sync.see(List.of());
        assertTrue(tick(1000) && last.reset());
        assertTrue(client.isEmpty());
        assertNull(sync.next(1000, server::get));
    }

    @Test
    void hitsComeLastAndAreNeverLate() {
        shields(3, 20);
        sync.hit(Hit.of(2, new Vec3(1, 0, 0)), 5); // nobody knows this shield yet
        sync.see(new ArrayList<>(server.values()));
        tick(1000);
        assertEquals(List.of(), last.hits());
        step(1, 19);
        for (int i = 0; i < 5; i++) {
            sync.hit(Hit.of(2, new Vec3(0, -3.0 * i, 4)), 5);
        }
        assertTrue(tick(NeutronShieldsPayload.HEADER_BYTES + NeutronShieldsPayload.STRENGTH_BYTES + 2 * NeutronShieldsPayload.HIT_BYTES + 1));
        assertEquals(1, last.told().size());
        assertEquals(List.of(Hit.of(2, new Vec3(0, 0, 9)), Hit.of(2, new Vec3(0, -0.6, 0.8))), last.hits());
        assertNull(sync.next(1000, server::get), "what found no room is forgotten");
        for (int i = 0; i < 1000; i++) {
            sync.hit(Hit.of(3, new Vec3(-1, 1, 0)), 5);
        }
        assertTrue(tick(100_000));
        assertEquals(NeutronShieldsPayload.MAX_HITS, last.hits().size());
    }

    /** Eight far shields that take eight hits each would fill the message before the first hit on the player's own ship. */
    @Test
    void theNearestHitsAreToldFirst() {
        shields(12, 20);
        sync.see(new ArrayList<>(server.values()));
        tick(1000);
        Vec3 way = new Vec3(0, 0, 1);
        for (int id = 1; id <= 8; id++) {
            for (int i = 0; i < 8; i++) {
                sync.hit(Hit.of(id, way), 200 + id);
            }
        }
        sync.hit(Hit.of(9, way), 30);
        sync.hit(Hit.of(10, way), -4);
        sync.hit(Hit.of(11, way), NeutronShieldsPayload.SEEN_FROM + 1);
        assertTrue(tick(100_000));
        assertEquals(NeutronShieldsPayload.MAX_HITS, last.hits().size());
        assertEquals(List.of(10, 9, 1), last.hits().stream().map(Hit::id).distinct().limit(3).toList());
        assertTrue(last.hits().stream().noneMatch(hit -> hit.id() == 11), "nobody sees that far");
    }

    @Test
    void anotherMakerAndABreakInOneTick() {
        shields(1, 20);
        sync.see(new ArrayList<>(server.values()));
        tick(1000);
        server.computeIfPresent(1, (id, d) -> new Dome(1, 0L, d.block(), 7.5f, d.shieldType(), ShieldPeople.DWARF, d.step()));
        sync.see(new ArrayList<>(server.values()));
        step(1, BROKEN);
        assertTrue(tick(1000));
        assertEquals(server, client);
    }

    /** Whoever changes these bytes must raise the version as well: another version is refused before anything is read. */
    @Test
    void theBytesBelongToThisNetworkVersion() {
        assertEquals("8", NeutronNetworking.PROTOCOL_VERSION);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronShieldsPayload.encode(buf, new NeutronShieldsPayload(true, List.of(3), List.of(new Dome(5, 6L, new BlockPos(1, -2, 16_777_217), 7.5f, 2, ShieldPeople.DWARF, 32)),
            List.of(new NeutronShieldsPayload.Strength(4, BROKEN)), List.of(Hit.of(5, new Vec3(0, -2, 0)))));
        assertEquals("01" + "0100000003" + "01000000050000000000000006" + "00000001fffffffe01000001" + "40f00000" + "3220" + "0100000004ff" + "0100000005008100", ByteBufUtil.hexDump(buf));

        // What version 7 sent for a player without news of hits. It ends before the number of hits.
        FriendlyByteBuf old = new FriendlyByteBuf(Unpooled.wrappedBuffer(ByteBufUtil.decodeHexDump("01000000")));
        assertThrows(IndexOutOfBoundsException.class, () -> NeutronShieldsPayload.decode(old));
    }

    @Test
    void hostileCountsAreRefused() {
        FriendlyByteBuf hostile = new FriendlyByteBuf(Unpooled.buffer());
        hostile.writeBoolean(false);
        hostile.writeVarInt(NeutronShieldsPayload.MAX_SHIELDS + 1);
        assertThrows(IllegalArgumentException.class, () -> NeutronShieldsPayload.decode(hostile));
    }
}
