package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.life.Alone;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.net.NeutronCloudsPayload;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class CloudsTest {
    private static final Vec3 FAR = new Vec3(3000.0, 0.0, 0.0);
    private final UUID near = UUID.randomUUID(), late = UUID.randomUUID();
    private final Lifetime life = Alone.life();
    private final Clouds clouds = new Clouds(life);

    private static NeutronFlightsPayload.Round shot(int id) {
        return new NeutronFlightsPayload.Round(id, NeutronFlightsPayload.LAUNCHED, Vec3.ZERO, new Vec3(0.0, 0.0, 9.0), GunTuning.GREAT_GUN.id());
    }

    private List<NeutronCloudsPayload.Cloud> told(UUID player, Vec3 eye) {
        return clouds.newsFor(player, Level.OVERWORLD, eye, NeutronCloudsPayload.MOST);
    }

    /** So many ticks go by, in which nobody is told of anything. */
    private void pass(int ticks) {
        for (int i = 0; i < ticks; i++) {
            clouds.endSync(true);
        }
    }

    @Test
    void whoSeesTheShotIsNotToldOfItsSmokeAgainAndWhoComesLateIsToldOnce() {
        clouds.add(Level.OVERWORLD, shot(7));
        clouds.sent(near, List.of(shot(7)));
        assertTrue(told(near, Vec3.ZERO).isEmpty() && told(late, FAR).isEmpty());
        pass(40);
        assertTrue(told(near, Vec3.ZERO).isEmpty());
        assertEquals(List.of(new NeutronCloudsPayload.Cloud(new Vec3(0.0, 0.0, 1.6), new Vec3(0.0, 0.0, 1.0), GunTuning.GREAT_GUN.id(), 7, 40)), told(late, Vec3.ZERO));
        assertTrue(told(late, Vec3.ZERO).isEmpty());
    }

    @Test
    void ofAShotForWhichThereWasNoRoomOneHearsInTheNextTick() {
        List<NeutronFlightsPayload.Round> salvo = IntStream.range(0, 73).mapToObj(CloudsTest::shot).toList();
        salvo.forEach(shot -> clouds.add(Level.OVERWORLD, shot));
        List<NeutronFlightsPayload.Round> sent = new NeutronFlightsPayload(salvo, List.of(), List.of()).within(3072, Vec3.ZERO).rounds();
        assertTrue(sent.size() < salvo.size(), "not all fit");
        clouds.sent(near, sent);
        assertTrue(told(near, Vec3.ZERO).isEmpty(), "not in this tick: its own news come first");
        pass(1);
        assertEquals(salvo.size() - sent.size(), told(near, Vec3.ZERO).size());
        assertTrue(told(near, Vec3.ZERO).isEmpty());
    }

    @Test
    void inAFrozenGameSmokeDoesNotGetOlder() {
        clouds.add(Level.OVERWORLD, shot(1));
        pass(3);
        for (int i = 0; i < 1000; i++) {
            clouds.endSync(false);
        }
        assertEquals(3, told(late, Vec3.ZERO).getFirst().age());
    }

    @Test
    void whoWasAwayIsToldAgain() {
        clouds.add(Level.OVERWORLD, shot(1));
        clouds.sent(near, List.of(shot(1)));
        pass(1);
        assertTrue(told(near, Vec3.ZERO).isEmpty());
        assertTrue(clouds.newsFor(near, Level.NETHER, Vec3.ZERO, 64).isEmpty());
        assertEquals(1, told(near, Vec3.ZERO).size(), "back from another dimension");
        clouds.forget(near);
        assertEquals(1, told(near, Vec3.ZERO).size(), "back on the server, or from another dimension within one tick");
    }

    @Test
    void whatDoesNotFitIsToldNextTimeAndOldSmokeIsForgotten() {
        for (int i = 0; i < Clouds.MOST + 5; i++) {
            clouds.add(Level.OVERWORLD, shot(i));
        }
        pass(1);
        assertEquals(5, clouds.newsFor(late, Level.OVERWORLD, Vec3.ZERO, 64).getFirst().seed(), "the oldest have made room");
        int more = 0;
        for (int size; (size = told(late, Vec3.ZERO).size()) > 0; more += size) {
            assertTrue(size <= NeutronCloudsPayload.MOST);
        }
        assertEquals(Clouds.MOST - 64, more);
        pass(NeutronCloudsPayload.LASTS);
        assertTrue(told(near, Vec3.ZERO).isEmpty());
    }

    @Test
    void aLongBattleWithManyGuestsLeavesNothing() {
        for (int tick = 0; tick < 5000; tick++) {
            clouds.add(Level.OVERWORLD, shot(tick));
            UUID guest = new UUID(0L, tick);
            clouds.sent(guest, List.of(shot(tick)));
            assertTrue(told(guest, Vec3.ZERO).size() <= NeutronCloudsPayload.MOST);
            assertTrue(clouds.players() <= 1, "each leaves before the next one comes");
            pass(1);
            clouds.forget(guest);
        }
        told(late, Vec3.ZERO);
        life.close();
        assertEquals(0, clouds.players());
        assertEquals(List.of(), life.left());
    }

    @Test
    void whatNoSmokeCanBeIsRefused() {
        NeutronCloudsPayload.Cloud good = new NeutronCloudsPayload.Cloud(Vec3.ZERO, new Vec3(0.6, 0.0, 0.8), 1, 1, 1);
        for (NeutronCloudsPayload.Cloud wrong : List.of(
            new NeutronCloudsPayload.Cloud(good.at(), new Vec3(100.0, 0.0, 0.0), 1, 1, 1), new NeutronCloudsPayload.Cloud(good.at(), Vec3.ZERO, 1, 1, 1),
            new NeutronCloudsPayload.Cloud(good.at(), good.way(), 1, 1, 0), new NeutronCloudsPayload.Cloud(good.at(), good.way(), 1, 1, NeutronCloudsPayload.LASTS + 1)
        )) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            NeutronCloudsPayload.STREAM_CODEC.encode(buf, new NeutronCloudsPayload(List.of(good, wrong)));
            assertThrows(RuntimeException.class, () -> NeutronCloudsPayload.STREAM_CODEC.decode(buf), wrong.toString());
        }
    }

    @Test
    void theWireKeepsItAndTakesNoMoreThanItMay() {
        NeutronCloudsPayload.Cloud one = new NeutronCloudsPayload.Cloud(new Vec3(1.5, 70.0, -3.0e6), new Vec3(0.0, 1.0, 0.0), 3, -9, 299);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NeutronCloudsPayload.STREAM_CODEC.encode(buf, new NeutronCloudsPayload(List.of(one)));
        assertEquals(new NeutronCloudsPayload(List.of(one)).wireBytes(), buf.readableBytes());
        assertEquals(0, NeutronCloudsPayload.fitting(NeutronCloudsPayload.CLOUD_BYTES), "the byte with their number is missing");
        assertEquals(1, NeutronCloudsPayload.fitting(NeutronCloudsPayload.CLOUD_BYTES + 1));
        assertEquals(0, NeutronCloudsPayload.fitting(0));
        assertEquals(List.of(one), NeutronCloudsPayload.STREAM_CODEC.decode(buf).clouds());
        NeutronCloudsPayload.STREAM_CODEC.encode(buf, new NeutronCloudsPayload(Collections.nCopies(NeutronCloudsPayload.MOST + 1, one)));
        assertThrows(RuntimeException.class, () -> NeutronCloudsPayload.STREAM_CODEC.decode(buf));
    }
}
