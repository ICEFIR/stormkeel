package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import dev.projectneutron.neutron.sim.ShieldBody;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.negotiation.NegotiableNetworkComponent;
import net.neoforged.neoforge.network.negotiation.NetworkComponentNegotiator;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
            server.put(id, new Dome(id, 0L, new BlockPos(id, 64, -id), ShieldBody.ball(7.5), id % 5, ShieldPeople.of(id % 4), step));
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
        server.put(9, new Dome(9, 7L, new BlockPos(1, 2, 3), ShieldBody.ball(7.5), 2, ShieldPeople.DWARF, 5));
        server.computeIfPresent(1, (id, d) -> new Dome(1, 0L, d.block(), ShieldBody.ball(7.5), 4, ShieldPeople.FAE, 11));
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
        sync.hit(Hit.of(2, new Vec3(1, 0, 0), 0.4f), 5); // nobody knows this shield yet
        sync.see(new ArrayList<>(server.values()));
        tick(1000);
        assertEquals(List.of(), last.hits());
        step(1, 19);
        for (int i = 0; i < 5; i++) {
            sync.hit(Hit.of(2, new Vec3(0, -3.0 * i, 4), 0.4f), 5);
        }
        assertTrue(tick(NeutronShieldsPayload.HEADER_BYTES + NeutronShieldsPayload.STRENGTH_BYTES + 2 * NeutronShieldsPayload.HIT_BYTES + 1));
        assertEquals(1, last.told().size());
        assertEquals(List.of(Hit.of(2, new Vec3(0, 0, 9), 0.4f), Hit.of(2, new Vec3(0, -0.6, 0.8), 0.4f)), last.hits());
        assertNull(sync.next(1000, server::get), "what found no room is forgotten");
        for (int i = 0; i < 1000; i++) {
            sync.hit(Hit.of(3, new Vec3(-1, 1, 0), 0.4f), 5);
        }
        assertTrue(tick(100_000));
        assertEquals(NeutronShieldsPayload.MAX_HITS, last.hits().size());
    }

    /** A shield that got another body is told whole, and a hit on it means nothing before that. */
    @Test
    void noHitIsToldBeforeTheBodyItIsOn() {
        shields(2, 20);
        sync.see(new ArrayList<>(server.values()));
        tick(1000);
        server.computeIfPresent(1, (id, d) -> new Dome(1, 0L, d.block(), new ShieldBody(Vec3.ZERO, new Vec3(40, 9, 12)), d.shieldType(), d.people(), 19));
        sync.see(new ArrayList<>(server.values()));
        sync.changed(1);
        for (int id = 1; id <= 2; id++) {
            sync.hit(Hit.of(id, new Vec3(1, 0, 0), 0.4f), 5);
        }
        assertTrue(tick(NeutronShieldsPayload.HEADER_BYTES + NeutronShieldsPayload.STRENGTH_BYTES + 2 * NeutronShieldsPayload.HIT_BYTES));
        assertEquals(List.of(2), last.hits().stream().map(Hit::id).toList());
        sync.hit(Hit.of(1, new Vec3(1, 0, 0), 0.4f), 5);
        assertTrue(tick(1000));
        assertEquals(1, last.hits().size(), "with its body it is told");
        assertEquals(server, client);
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
                sync.hit(Hit.of(id, way, 0.4f), 200 + id);
            }
        }
        sync.hit(Hit.of(9, way, 0.4f), 30);
        sync.hit(Hit.of(9, way, 0.2f), 30);
        sync.hit(Hit.of(9, way, 1.0f), 30);
        sync.hit(Hit.of(10, way, 0.4f), -4);
        sync.hit(Hit.of(11, way, 0.4f), NeutronShieldsPayload.SEEN_FROM);
        assertTrue(tick(100_000));
        assertEquals(NeutronShieldsPayload.MAX_HITS, last.hits().size());
        assertEquals(List.of(10, 9, 1), last.hits().stream().map(Hit::id).distinct().limit(3).toList());
        assertTrue(last.hits().stream().noneMatch(hit -> hit.id() == 11), "nobody sees that far");
        assertEquals(List.of(1.0f, 0.4f, 0.2f), last.hits().stream().filter(hit -> hit.id() == 9).map(hit -> Math.round(hit.blow() * 10.0f) / 10.0f).toList(), "and of one shield the heaviest");
    }

    @Test
    void anotherMakerAndABreakInOneTick() {
        shields(1, 20);
        sync.see(new ArrayList<>(server.values()));
        tick(1000);
        server.computeIfPresent(1, (id, d) -> new Dome(1, 0L, d.block(), ShieldBody.ball(7.5), d.shieldType(), ShieldPeople.DWARF, d.step()));
        sync.see(new ArrayList<>(server.values()));
        step(1, BROKEN);
        assertTrue(tick(1000));
        assertEquals(server, client);
    }

    /** Whoever changes these bytes must raise the version as well: another version is refused before anything is read. */
    @Test
    void theBytesBelongToThisNetworkVersion() {
        assertEquals("20", CombatNetworking.PROTOCOL_VERSION);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronShieldsPayload.encode(buf, new NeutronShieldsPayload(true, List.of(3), List.of(new Dome(5, 6L, new BlockPos(1, -2, 16_777_217), ShieldBody.ball(7.5), 2, ShieldPeople.DWARF, 32)),
            List.of(new NeutronShieldsPayload.Strength(4, BROKEN)), List.of(Hit.of(5, new Vec3(0, -2, 0), 0.4f).taking(0.7f))));
        assertEquals("01" + "0100000003" + "01000000050000000000000006" + "00000001fffffffe01000001" + "0140f00000" + "3220" + "0100000004ff" + "0100000005008100" + "66b3", ByteBufUtil.hexDump(buf));

        // What version 7 sent for a player without news of hits. It ends before the number of hits.
        FriendlyByteBuf old = new FriendlyByteBuf(Unpooled.wrappedBuffer(ByteBufUtil.decodeHexDump("01000000")));
        assertThrows(IndexOutOfBoundsException.class, () -> NeutronShieldsPayload.decode(old));
    }

    /** The bytes of version 18 can be read as a hit of this one, so they must never get that far: whoever has another version cannot join. */
    @Test
    void anotherVersionCannotJoin() {
        List<NegotiableNetworkComponent> ours = new ArrayList<>();
        CombatNetworking.registerPayloads(new RegisterPayloadHandlersEvent() {
            @Override
            public PayloadRegistrar registrar(String version) {
                return new PayloadRegistrar(version) {
                    @Override
                    public PayloadRegistrar optional() {
                        throw new AssertionError("then another version could join");
                    }

                    @Override
                    public <T extends CustomPacketPayload> PayloadRegistrar playToClient(CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec, IPayloadHandler<T> handler) {
                        ours.add(new NegotiableNetworkComponent(type.id(), version, Optional.of(PacketFlow.CLIENTBOUND), false));
                        return this;
                    }

                    @Override
                    public <T extends CustomPacketPayload> PayloadRegistrar playToServer(CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec, IPayloadHandler<T> handler) {
                        ours.add(new NegotiableNetworkComponent(type.id(), version, Optional.of(PacketFlow.SERVERBOUND), false));
                        return this;
                    }
                };
            }
        });
        assertTrue(ours.stream().anyMatch(one -> one.id().equals(NeutronShieldsPayload.TYPE.id())));
        assertTrue(NetworkComponentNegotiator.negotiate(ours, ours).success());
        List<NegotiableNetworkComponent> before = ours.stream().map(one -> new NegotiableNetworkComponent(one.id(), "18", one.flow(), false)).toList();
        for (var result : List.of(NetworkComponentNegotiator.negotiate(ours, before), NetworkComponentNegotiator.negotiate(before, ours))) {
            assertFalse(result.success());
            assertTrue(result.failureReasons().containsKey(NeutronShieldsPayload.TYPE.id()));
        }
    }

    @Test
    void hostileCountsAreRefused() {
        FriendlyByteBuf hostile = new FriendlyByteBuf(Unpooled.buffer());
        hostile.writeBoolean(false);
        hostile.writeVarInt(NeutronShieldsPayload.MAX_SHIELDS + 1);
        assertThrows(IllegalArgumentException.class, () -> NeutronShieldsPayload.decode(hostile));
    }

    /** The body of a ship's shield comes over as it was, also one that looks like a ball, and its size counts for how much fits. */
    @Test
    void everyKindOfBodyArrives() {
        ShieldBody oval = new ShieldBody(new Vec3(12.5, -3.0, 0.5), new Vec3(200.0, 50.5, 100.5));
        ShieldBody other = new ShieldBody(new Vec3(1.0, 2.0, 3.0), new Vec3(86.0, 26.5, 39.0));
        List<Dome> domes = List.of(new Dome(1, 7L, BlockPos.ZERO, oval, 0, ShieldPeople.FAE, 32), new Dome(2, 8L, BlockPos.ZERO, other, 0, ShieldPeople.DWARF, 32), new Dome(3, 0L, BlockPos.ZERO, ShieldBody.ball(7.5), 0, ShieldPeople.PLAIN, 32),
            new Dome(4, 9L, BlockPos.ZERO, new ShieldBody(Vec3.ZERO, new Vec3(9, 9, 9)), 0, ShieldPeople.PLAIN, 32),
            new Dome(5, 9L, BlockPos.ZERO, ShieldBody.ofSheets(Vec3.ZERO, new Vec3(112, 35.25, 43.5)), 0, ShieldPeople.DWARF, 32));
        NeutronShieldsPayload payload = new NeutronShieldsPayload(true, List.of(), domes, List.of(), List.of());
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronShieldsPayload.encode(buf, payload);
        assertTrue(buf.readableBytes() <= payload.wireBytes());
        assertEquals(domes, NeutronShieldsPayload.decode(buf).placed());

        ShieldSync sync = new ShieldSync();
        sync.forgetAll();
        sync.see(domes);
        int room = NeutronShieldsPayload.HEADER_BYTES + domes.get(0).wireBytes() + domes.get(1).wireBytes() - 1;
        assertEquals(List.of(domes.get(0)), sync.next(room, id -> domes.get(id - 1)).placed());
        assertEquals(domes.subList(1, 5), sync.next(4000, id -> domes.get(id - 1)).placed());
    }
}
